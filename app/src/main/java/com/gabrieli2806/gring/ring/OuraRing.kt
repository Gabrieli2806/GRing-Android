package com.gabrieli2806.gring.ring

import android.content.Context
import androidx.core.content.edit
import com.gabrieli2806.gring.core.BeatListener
import com.gabrieli2806.gring.core.FrameWriter
import com.gabrieli2806.gring.core.MotionListener
import com.gabrieli2806.gring.core.OxygenListener
import com.gabrieli2806.gring.core.RingException
import com.gabrieli2806.gring.core.RingInfo
import com.gabrieli2806.gring.core.RingSession
import com.gabrieli2806.gring.core.SyncListener
import com.gabrieli2806.gring.core.exportDatabase
import com.gabrieli2806.gring.core.signalsJson
import com.gabrieli2806.gring.data.EventLog
import com.gabrieli2806.gring.data.HealthSource
import com.gabrieli2806.gring.data.RingStore
import com.gabrieli2806.gring.shared.Beat
import com.gabrieli2806.gring.shared.Feature
import com.gabrieli2806.gring.shared.LiveReading
import com.gabrieli2806.gring.shared.RingKind
import com.gabrieli2806.gring.shared.Signals
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File

/** An Oura ring. It has a key, and the Rust core speaks for it. */
class OuraRing(private val context: Context, scope: CoroutineScope, log: EventLog) : RingDevice(RingKind.OURA, scope, log) {
    val vault = KeyVault(context)
    private val database = File(context.filesDir, "ring.db")
    override val store = RingStore(database, { Signals.parse(signalsJson(database.path, HealthSource.DAYS.toUInt())) }) { exportDatabase(database.path, it.path) }
    private val prefs = context.getSharedPreferences("ring_state", Context.MODE_PRIVATE)
    @Volatile private var session: RingSession? = null
    @Volatile private var wire: BleLink? = null

    init { _state.value = load() }

    private fun load() = RingState(
        kind, name = kind.label, features = Feature.OURA, known = vault.hasKey, verified = prefs.getBoolean("verified", false), serial = prefs.getString("serial", null), firmware = prefs.getString("firmware", null),
        battery = prefs.getInt("battery", -1).takeIf { it >= 0 }, lastSync = prefs.getLong("last_sync", 0), wasReset = prefs.getBoolean("was_reset", false),
        keySaved = prefs.getBoolean("key_saved", false), measuring = decode(prefs.getString("measuring", null)), pending = decode(prefs.getString("pending", null)),
        failedAt = prefs.getLong("failed_at", 0), failedWhy = RingProblem.entries.firstOrNull { it.name == prefs.getString("failed_why", null) },
    )

    override fun save(change: (RingState) -> RingState) {
        val s = swap(change)
        prefs.edit {
            putBoolean("verified", s.verified); putString("serial", s.serial); putString("firmware", s.firmware); putInt("battery", s.battery ?: -1)
            putLong("last_sync", s.lastSync); putBoolean("was_reset", s.wasReset); putBoolean("key_saved", s.keySaved); putString("measuring", encode(s.measuring)); putString("pending", encode(s.pending))
            putLong("failed_at", s.failedAt); putString("failed_why", s.failedWhy?.name)
        }
    }

    /** Keeps a key that the person already has. The first sync tells whether the ring accepts it. */
    fun useKey(hex: String) { vault.save(hex); save { it.copy(known = true, verified = false, wasReset = false, problem = null, failedAt = 0, failedWhy = null) } }

    /** Forgets the key on this phone. The ring keeps it. */
    override fun forget() { vault.clear(); save { it.copy(known = false, verified = false, problem = null, measuring = emptyMap(), pending = emptyMap(), failedAt = 0, failedWhy = null) } }

    fun keySaved(done: Boolean) = save { it.copy(keySaved = done) }

    override fun stopWork() { runCatching { session?.stop() } }

    override suspend fun sync(attempts: Int): Boolean = run(RingOp.SYNC, attempts) { s, key ->
        applyPending(s, key, force = false)
        var total = 0L
        val r = s.sync(database.path, key, object : SyncListener {
            override fun onProgress(stage: String, bytesLeft: ULong, events: UInt) {
                val left = bytesLeft.toLong()
                if (left > total) total = left
                _state.update { it.copy(progress = if (total > 0 && stage == "sync") 1f - left.toFloat() / total else null, events = events.toInt()) }
            }
        })
        save { it.copy(verified = true, wasReset = false, serial = r.serial, firmware = r.firmware.ifEmpty { it.firmware }, battery = r.battery?.toInt() ?: it.battery, lastSync = System.currentTimeMillis() / 1000, failedAt = 0, failedWhy = null) }
        if (_state.value.measuring.isEmpty()) runCatching { applyPending(s, key, force = true) }
    } != null

    /** Asks for a change and tries it now. If the ring is not there, the next sync makes it. */
    override fun measure(m: Measure, on: Boolean) {
        save { it.copy(pending = it.pending + (m to on)) }
        if (vault.hasKey) scope.launch { if (_state.value.op == null) run(RingOp.MEASURE, 2) { s, key -> applyPending(s, key, force = true) } }
    }

    private suspend fun applyPending(s: RingSession, key: String, force: Boolean) {
        val want = _state.value.pending
        if (want.isEmpty() && !force) return
        fun ids(on: Boolean) = want.filterValues { it == on }.keys.map { it.id.toByte() }.toByteArray()
        // What the ring did not answer about is not here.
        val now = s.measurements(key, ids(true), ids(false)).mapNotNull { r -> Measure.entries.firstOrNull { it.id == r.id.toInt() }?.let { m -> r.on?.let { m to it } } }.toMap()
        save { it.copy(measuring = it.measuring + now, pending = stillPending(it.pending, want, now.keys)) }
    }

    /** The pulse as it beats, for [seconds] or until [cancel]. [keep] also works out HRV and breathing at the end. */
    override suspend fun live(seconds: Int, keep: Boolean): Boolean {
        val beats = java.util.Collections.synchronizedList(ArrayList<Beat>())
        if (keep && _state.value.op == null) _state.update { it.copy(reading = null) }
        val done = run(RingOp.LIVE, 2, byHand = keep) { s, key ->
            beats.clear()
            val start = System.currentTimeMillis()
            s.livePulse(key, seconds.toUInt(), object : BeatListener {
                override fun onBeat(bpm: UShort, ibiMs: UShort) {
                    val now = System.currentTimeMillis()
                    lastBeat = now to bpm.toInt()
                    if (keep) beats += Beat(now, ibiMs.toInt())
                    _state.update { it.copy(liveBpm = bpm.toInt(), progress = if (keep) ((now - start) / 1000f / seconds).coerceAtMost(1f) else null) }
                }
            })
        }
        val reading = if (keep) LiveReading.of(beats.toList()) else null
        if (reading != null) _state.update { it.copy(reading = reading to System.currentTimeMillis()) }
        delay(200)
        _state.update { it.copy(liveBpm = null) }
        return done != null
    }

    /** Experimental: asks for an oxygen reading now. The core puts the ring back as it was. */
    suspend fun oxygen(seconds: Int = 90) {
        if (_state.value.op != null) return
        _state.update { it.copy(oxygen = null, liveOxygen = null) }
        // If the link breaks half way, the next sync puts it back.
        val was = _state.value.measuring[Measure.OXYGEN]?.takeIf { Measure.OXYGEN !in _state.value.pending }
        val r = run(RingOp.OXYGEN, 2, byHand = true) { s, key ->
            // A change that the person asked for while it connected comes first.
            if (was != null) save { it.copy(pending = mapOf(Measure.OXYGEN to was) + it.pending) }
            s.measureOxygen(key, seconds.toUInt(), object : OxygenListener {
                override fun onOxygen(seconds: UInt, percent: UByte?) { _state.update { it.copy(liveOxygen = percent?.toInt(), progress = (seconds.toFloat() / 90).coerceAtMost(1f)) } }
            })
        }
        if (r != null && r.restored && was != null) save { it.copy(pending = stillPending(it.pending, mapOf(Measure.OXYGEN to was), setOf(Measure.OXYGEN))) }
        _state.update { it.copy(liveOxygen = null, oxygen = r?.let { a -> OxygenAnswer(a.percent?.toInt(), a.refused, a.code, System.currentTimeMillis()) }) }
    }

    /** The accelerometer as it moves, for [seconds] or until [cancel]. */
    override suspend fun motion(seconds: Int, onStart: () -> Unit, onMotion: (Int, Int, Int) -> Unit): Boolean = run(RingOp.MOTION, 2) { s, key ->
        onStart()
        wire?.hurry()
        s.liveMotion(key, seconds.toUInt(), object : MotionListener { override fun onMotion(x: Short, y: Short, z: Short) = onMotion(x.toInt(), y.toInt(), z.toInt()) })
    } != null

    /** Gives a ring that has no key a new one. The key is on the phone before the ring hears it. */
    suspend fun pair(): Boolean {
        // The ring may already have the pending key. If it cannot be read now, a new one in its place would lock the ring.
        val key = try { withContext(Dispatchers.IO) { vault.pending ?: vault.mint() } } catch (_: KeyUnreadable) {
            log.add("PAIR not started: ${RingProblem.KEY_UNREADABLE}")
            _state.update { it.copy(problem = RingProblem.KEY_UNREADABLE, detail = "") }
            return false
        }
        val info: RingInfo? = run(RingOp.PAIR, 3, key) { s, _ ->
            try { s.installKey(key) } catch (e: RingException.KeyRejected) {
                // The link may have broken after the ring took it. Then it already works.
                try { s.checkKey(key) } catch (_: RingException.KeyRejected) { throw RingFailure(RingProblem.HAS_KEY) }
            }
        }
        if (info == null) return false
        withContext(Dispatchers.IO) { vault.promote() }
        save { it.copy(known = true, verified = true, wasReset = false, serial = info.serial, firmware = info.firmware.ifEmpty { it.firmware }, measuring = emptyMap(), problem = null) }
        return true
    }

    /** Erases the ring. Only called after the person has typed the end of its serial number. */
    suspend fun reset(serial: String): Boolean = run(RingOp.RESET, 1) { s, key ->
        s.factoryReset(key, serial)
        save { it.copy(wasReset = true, verified = false, measuring = emptyMap(), pending = emptyMap(), battery = null) }
    } != null

    private suspend fun <R : Any> run(op: RingOp, attempts: Int, with: String? = null, byHand: Boolean = false, work: suspend (RingSession, String) -> R): R? {
        var key = ""
        return attempt(op, attempts, byHand, prepare = { key = with ?: try { vault.key } catch (_: KeyUnreadable) { throw RingFailure(RingProblem.KEY_UNREADABLE) } ?: throw RingFailure(RingProblem.KEY) }) { once(key, work) }
    }

    private suspend fun <R> once(key: String, work: suspend (RingSession, String) -> R): R = coroutineScope {
        var lost = false
        val out = Channel<ByteArray>(Channel.UNLIMITED)
        val s = RingSession(object : FrameWriter { override fun write(data: ByteArray) { out.trySend(data) } })
        val link = BleLink(context, OURA_LINK, onFrame = { runCatching { s.pushFrame(it) } }, onLost = { lost = true; runCatching { s.stop() } })
        session = s; wire = link
        val sender = launch { for (d in out) if (!link.write(d)) { lost = true; s.stop(); break } }
        // The last requests go out before hanging up.
        hangingUp({ out.close(); withTimeoutOrNull(2000) { sender.join() }; sender.cancel() }, { session = null; wire = null; try { link.close() } finally { s.close() } }) {
            val address = link.open(prefs.getString("address", null))
            if (cancelled) throw RingFailure(RingProblem.LOST)
            prefs.edit { putString("address", address) }
            _state.update { it.copy(linked = true) }
            try { work(s, key) } catch (e: RingException) { throw if (lost) RingFailure(RingProblem.LOST) else e }
        }
    }

    override fun explain(e: Throwable): RingFailure = when (e) {
        is RingException.BadKey, is RingException.KeyRejected -> RingFailure(RingProblem.KEY)
        is RingException.NoKey -> RingFailure(RingProblem.NO_KEY)
        is RingException.WrongRing -> RingFailure(RingProblem.WRONG_RING, e.serial)
        is RingException.Storage -> RingFailure(RingProblem.STORAGE, e.detail)
        is RingException.Stopped -> RingFailure(RingProblem.LOST)
        // The core's own words can quote frames, so they never reach the screen or the log.
        is RingException.Link -> RingFailure(RingProblem.LOST)
        else -> super.explain(e)
    }
}
