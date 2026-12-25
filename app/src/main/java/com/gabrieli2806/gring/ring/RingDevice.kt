package com.gabrieli2806.gring.ring

import com.gabrieli2806.gring.data.EventLog
import com.gabrieli2806.gring.data.RingStore
import com.gabrieli2806.gring.shared.Feature
import com.gabrieli2806.gring.shared.LiveReading
import com.gabrieli2806.gring.shared.RingKind
import com.gabrieli2806.gring.shared.TouchMode
import com.gabrieli2806.gring.shared.Vital
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext

enum class RingOp { SYNC, MEASURE, LIVE, OXYGEN, VITAL, MOTION, TOUCH, FIND, PAIR, RESET }

/** What came of asking for oxygen by hand. [percent] is empty when the ring gave no new reading. */
data class OxygenAnswer(val percent: Int?, val refused: Boolean, val code: String, val at: Long)

/** What came of measuring one thing now. [value] is empty when the ring gave no reading. */
data class VitalReading(val value: Double?, val at: Long)

/** What a ring can measure by itself. The ids are an Oura ring's; under 0, only a QRing has it. The names are stored. */
enum class Measure(val id: Int) { PULSE(0x02), STEPS(0x0b), EXERCISE(0x03), OXYGEN(0x04), RESTING(0x08), WAVE(0x0d), STRESS(-1), HRV(-2), TEMPERATURE(-3) }

data class RingState(
    val kind: RingKind = RingKind.OURA,
    /** What to call it on the pages. */
    val name: String = "",
    /** What this ring can do. The pages follow it. */
    val features: Set<Feature> = emptySet(),
    /** GRing is set up to use it: it has the key, or the address of a ring without one. */
    val known: Boolean = false,
    /** The ring has accepted the key at least once. */
    val verified: Boolean = false,
    val serial: String? = null,
    val firmware: String? = null,
    val battery: Int? = null,
    /** Unix seconds; 0 when it has never synced. */
    val lastSync: Long = 0,
    val measuring: Map<Measure, Boolean> = emptyMap(),
    /** Changes that the ring has not taken yet. */
    val pending: Map<Measure, Boolean> = emptyMap(),
    /** A reset was sent, so the next step is to pair. */
    val wasReset: Boolean = false,
    /** The person has a copy of the key outside this phone. */
    val keySaved: Boolean = false,
    val op: RingOp? = null,
    /** Connected and talking, not only looking for it. */
    val linked: Boolean = false,
    /** From 0 to 1 while history comes down, when the ring says how much there is. */
    val progress: Float? = null,
    val events: Int = 0,
    val liveBpm: Int? = null,
    val liveOxygen: Int? = null,
    /** Of the last measuring by hand, and when it ended (ms). Kept only while the app runs. */
    val reading: Pair<LiveReading, Long>? = null,
    val oxygen: OxygenAnswer? = null,
    /** What this ring measured by hand, for rings that measure one thing at a time. */
    val readings: Map<Vital, VitalReading> = emptyMap(),
    /** The one that is being measured. */
    val vital: Vital? = null,
    /** Minutes between two readings of the pulse, when the ring lets one choose. */
    val every: Int? = null,
    /** What a finger on the ring controls now, and what it could. */
    val touch: TouchMode? = null,
    val touches: Set<TouchMode> = emptySet(),
    /** Just paired: the person has not seen yet what it can do. */
    val fresh: Boolean = false,
    val problem: RingProblem? = null,
    val detail: String = "",
    /** The person is measuring from the Heart page, and it ends when they leave it. */
    val byHand: Boolean = false,
    /** The last sync, when it failed: Unix seconds and why. Empty again after one that works. */
    val failedAt: Long = 0,
    val failedWhy: RingProblem? = null,
)

/**
 * A ring, whatever its maker: one thing at a time, with the same tries, the same log and the same [state]. A new kind
 * of ring is a class like [OuraRing] or [QRingDevice], a name in [RingKind], and its line in [Rings].
 */
abstract class RingDevice(val kind: RingKind, protected val scope: CoroutineScope, protected val log: EventLog) {
    @Suppress("PropertyName") protected val _state = MutableStateFlow(RingState(kind))
    val state: StateFlow<RingState> = _state.asStateFlow()
    /** What the ring has sent, on the phone. */
    abstract val store: RingStore

    /** When the last live beat came (phone clock, ms) and its pulse. */
    @Volatile var lastBeat: Pair<Long, Int>? = null; protected set

    private val busy = Mutex()
    @Volatile protected var cancelled = false; private set
    @Volatile private var current: Job? = null

    /** Changes the state and keeps on the phone what must outlive the app. */
    protected abstract fun save(change: (RingState) -> RingState)
    /** Asks the ring to end what it is doing. Only while there is a link. */
    protected abstract fun stopWork()

    abstract suspend fun sync(attempts: Int): Boolean
    /** The pulse as it beats, for [seconds] or until [cancel]. [keep] also leaves the result on the page. */
    abstract suspend fun live(seconds: Int, keep: Boolean = false): Boolean
    /** The accelerometer as it moves, for [seconds] or until [cancel]. */
    open suspend fun motion(seconds: Int, onStart: () -> Unit, onMotion: (Int, Int, Int) -> Unit): Boolean = false
    abstract fun measure(m: Measure, on: Boolean)
    /** Stops using it on this phone. What it sent stays. */
    abstract fun forget()

    fun dismiss() = _state.update { it.copy(problem = null, detail = "") }

    /** Stops what is going on and lets go of the ring. */
    fun cancel() { cancelled = true; if (_state.value.linked) stopWork() else current?.cancel() }

    /** Leaving the Heart page ends what was started there, and not the pulse that goes to the PC. */
    fun stopByHand() { if (_state.value.byHand) cancel() }

    protected fun swap(f: (RingState) -> RingState): RingState { while (true) { val a = _state.value; val b = f(a); if (_state.compareAndSet(a, b)) return b } }

    protected fun decode(text: String?) = text.orEmpty().split(',').mapNotNull { p -> Measure.entries.firstOrNull { it.name == p.drop(1) }?.let { it to p.startsWith('+') } }.toMap()
    protected fun encode(m: Map<Measure, Boolean>) = m.entries.joinToString(",") { (k, on) -> (if (on) "+" else "-") + k.name }

    /** Runs [once] up to [attempts] times. Null when it failed, was stopped, or something else was using the ring. */
    protected suspend fun <R : Any> attempt(op: RingOp, attempts: Int, byHand: Boolean = false, vital: Vital? = null, prepare: suspend () -> Unit = {}, once: suspend () -> R): R? {
        if (!busy.tryLock()) return null
        cancelled = false
        _state.update { it.copy(op = op, vital = vital, byHand = byHand, linked = false, progress = null, events = 0, problem = null, detail = "") }
        var failure = RingFailure(RingProblem.LOST)
        val began = System.currentTimeMillis(); val failures = ArrayList<String>(); var tried = 0
        // What stays when nothing below says otherwise: the worker or the service that asked was cancelled.
        var end = "cut short"
        log.add("$op started" + if (kind == RingKind.OURA) "" else " (${kind.label})")
        try {
            prepare()
            for (i in 1..attempts) {
                tried = i
                val job = scope.async(Dispatchers.IO) { runCatching { once() } }
                current = job
                val result = try { job.await() } catch (e: CancellationException) {
                    // The next operation must not start until this one has let go of the ring.
                    withContext(NonCancellable) { job.cancelAndJoin() }
                    if (!cancelled) throw e
                    break
                }
                result.onSuccess { end = "done"; return it }.onFailure { failure = it as? RingFailure ?: explain(it) }
                if (!cancelled) failures += failure.logged()
                if (cancelled || failure.problem in FINAL) break
                _state.update { it.copy(linked = false) }
                if (i < attempts) delay(3000L * i)
                if (cancelled) break
            }
            throw failure
        } catch (e: RingFailure) {
            end = if (cancelled) "stopped" else "failed"
            if (!cancelled) {
                if (failures.isEmpty()) failures += e.logged()
                if (op == RingOp.SYNC) save { it.copy(failedAt = System.currentTimeMillis() / 1000, failedWhy = e.problem) }
                // A rejected key stays: it may be the person's only copy. The message offers to use another one.
                _state.update { it.copy(problem = e.problem, detail = e.detail) }
            }
            return null
        } finally {
            log.add("$op $end after ${(System.currentTimeMillis() - began) / 1000} s, attempt $tried of $attempts" + if (failures.isEmpty()) "" else failures.joinToString(prefix = ": "))
            _state.update { it.copy(op = null, vital = null, byHand = false, linked = false, progress = null) }
            busy.unlock()
        }
    }

    protected open fun explain(e: Throwable): RingFailure = if (e is SecurityException) RingFailure(RingProblem.PERMISSION) else RingFailure(RingProblem.OTHER, e.javaClass.simpleName)

    private companion object {
        /** Trying again would give the same answer. */
        val FINAL = setOf(RingProblem.PERMISSION, RingProblem.BLUETOOTH_OFF, RingProblem.KEY, RingProblem.NO_KEY, RingProblem.HAS_KEY, RingProblem.WRONG_RING, RingProblem.BOND, RingProblem.STORAGE, RingProblem.NO_READING)
    }
}
