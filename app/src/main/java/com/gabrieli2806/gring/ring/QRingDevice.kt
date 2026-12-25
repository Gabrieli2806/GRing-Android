package com.gabrieli2806.gring.ring

import android.content.Context
import android.os.SystemClock
import androidx.core.content.edit
import com.gabrieli2806.gring.data.EventLog
import com.gabrieli2806.gring.shared.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.util.UUID

/** A ring of the QRing app: Colmi R02 to R12, and the same ones under other brands. It has no key: whoever is near can read it. */
class QRingDevice(private val context: Context, scope: CoroutineScope, log: EventLog) : RingDevice(RingKind.QRING, scope, log) {
    private val prefs = context.getSharedPreferences("qring_state", Context.MODE_PRIVATE)
    private val keep = QStore(File(context.filesDir, "qring.db"))
    override val store get() = keep.store
    @Volatile private var talk: QTalk? = null
    /** Minutes between readings that the ring has not taken yet. */
    private var wantEvery: Int? = prefs.getInt("want_every", 0).takeIf { it > 0 }

    init { _state.value = load() }

    private inline fun <reified E : Enum<E>> names(key: String): Set<E> = prefs.getStringSet(key, emptySet()).orEmpty().mapNotNull { n -> enumValues<E>().firstOrNull { it.name == n } }.toSet()

    private fun load() = RingState(
        kind, name = prefs.getString("name", null) ?: kind.label, features = names<Feature>("features"), touches = names<TouchMode>("touches"), touch = TouchMode.entries.firstOrNull { it.name == prefs.getString("touch", null) },
        known = prefs.contains("address"), verified = prefs.contains("address"), keySaved = true, firmware = prefs.getString("firmware", null), battery = prefs.getInt("battery", -1).takeIf { it >= 0 },
        lastSync = prefs.getLong("last_sync", 0), measuring = decode(prefs.getString("measuring", null)), pending = decode(prefs.getString("pending", null)), every = prefs.getInt("every", 0).takeIf { it > 0 },
        failedAt = prefs.getLong("failed_at", 0), failedWhy = RingProblem.entries.firstOrNull { it.name == prefs.getString("failed_why", null) },
    )

    override fun save(change: (RingState) -> RingState) {
        val s = swap(change)
        prefs.edit {
            putString("name", s.name); putStringSet("features", s.features.map { it.name }.toSet()); putStringSet("touches", s.touches.map { it.name }.toSet()); putString("touch", s.touch?.name)
            putString("firmware", s.firmware); putInt("battery", s.battery ?: -1); putLong("last_sync", s.lastSync); putString("measuring", encode(s.measuring)); putString("pending", encode(s.pending)); putInt("every", s.every ?: 0)
            putLong("failed_at", s.failedAt); putString("failed_why", s.failedWhy?.name)
        }
    }

    /** Starts using the ring at [address], once it has answered. */
    suspend fun adopt(address: String, name: String): Boolean {
        val before = prefs.getString("address", null)
        val done = link(RingOp.PAIR, 2, address = address) { t, link ->
            val info = link.read(ABOUT, FIRMWARE)
            val (can, battery) = QSync(t).hello(); val set = QSync(t).settings(emptyMap(), null)
            val touch = if (Feature.TOUCH in can.features) t.ask(QRing.readTouch())?.let(QRing::touch) else null
            prefs.edit { putString("address", address) }
            save {
                (if (before == address) it else RingState(kind)).copy(
                    name = name.substringBeforeLast('_').ifBlank { kind.label }, known = true, verified = true, keySaved = true, fresh = true, firmware = info, battery = battery ?: it.battery,
                    features = can.features, touches = can.touch, touch = touch, measuring = set.on, every = set.every, pending = emptyMap(), failedAt = 0, failedWhy = null, op = it.op, linked = it.linked,
                )
            }
        }
        return done != null
    }

    fun seen() = _state.update { it.copy(fresh = false) }

    override fun forget() { prefs.edit { remove("address"); remove("want_every") }; wantEvery = null; save { RingState(kind, name = kind.label) } }

    override fun stopWork() { talk?.halt() }

    override suspend fun sync(attempts: Int): Boolean = link(RingOp.SYNC, attempts) { t, _ ->
        val q = QSync(t)
        val (can, battery) = q.hello()
        save { it.copy(features = can.features, touches = can.touch, battery = battery ?: it.battery) }
        change(q)
        val last = _state.value.lastSync; val today = LocalDate.now()
        // The last day that was read may have been half done.
        val back = if (last == 0L) MOST_DAYS else (ChronoUnit.DAYS.between(Instant.ofEpochSecond(last).atZone(ZoneId.systemDefault()).toLocalDate(), today) + 1).toInt().coerceIn(1, MOST_DAYS)
        q.history(can.features, back, keep) { part, count -> _state.update { it.copy(progress = part, events = count) } }
        // The person may have chosen something while it came down.
        if (_state.value.pending.isNotEmpty() || wantEvery != null) change(q)
        save { it.copy(lastSync = System.currentTimeMillis() / 1000, failedAt = 0, failedWhy = null) }
    } != null

    private suspend fun change(q: QSync) {
        val want = _state.value.pending; val every = wantEvery
        val now = q.settings(want, every)
        if (wantEvery == every) { wantEvery = null; prefs.edit { remove("want_every") } }
        save { it.copy(measuring = it.measuring + now.on, every = if (wantEvery == null) now.every ?: it.every else it.every, pending = stillPending(it.pending, want, now.on.keys)) }
    }

    override fun measure(m: Measure, on: Boolean) = ask { it.copy(pending = it.pending + (m to on)) }

    /** Everything it can measure by itself, with a pulse every ten minutes. */
    fun measureAll() { every(10, now = false); ask { s -> s.copy(pending = s.pending + s.measuring.filterValues { !it }.keys.plus(Measure.PULSE).associateWith { true }) } }

    fun every(minutes: Int, now: Boolean = true) { wantEvery = minutes; prefs.edit { putInt("want_every", minutes) }; if (now) ask { it.copy(every = minutes) } else save { it.copy(every = minutes) } }

    /** Makes a change now. If the ring is not there, the next sync makes it. */
    private fun ask(f: (RingState) -> RingState) {
        save(f)
        if (_state.value.known) scope.launch { if (_state.value.op == null) link(RingOp.MEASURE, 2) { t, _ -> change(QSync(t)) } }
    }

    override suspend fun live(seconds: Int, keep: Boolean): Boolean {
        val beats = ArrayList<Int>()
        val done = link(RingOp.LIVE, 2, byHand = keep, vital = Vital.PULSE.takeIf { keep }) { t, _ ->
            beats.clear()
            val start = SystemClock.elapsedRealtime(); val end = start + seconds * 1000L
            var last = 0; var silent = 0
            // Each round lasts what the ring wants, so it is asked again until the time is up.
            while (SystemClock.elapsedRealtime() < end && !t.halted && silent < 3) {
                val had = beats.size
                t.say(QRing.measure(Vital.PULSE))
                while (SystemClock.elapsedRealtime() < end) {
                    val f = t.hear(8_000) { QRing.op(it) == QRing.MEASURE && (QRing.refused(it) || QRing.isOf(Vital.PULSE, it)) } ?: break
                    val r = QRing.reading(f)
                    if (QRing.refused(f) || r.over) break
                    last = QRing.value(Vital.PULSE, r.raw)?.toInt() ?: continue
                    beats += last; lastBeat = System.currentTimeMillis() to last
                    _state.update { it.copy(liveBpm = last, progress = if (keep) ((SystemClock.elapsedRealtime() - start) / 1000f / seconds).coerceAtMost(1f) else null) }
                }
                silent = if (beats.size == had) silent + 1 else 0
                if (!t.halted) delay(400)
            }
            t.say(QRing.endMeasure(Vital.PULSE, last))
            if (beats.isEmpty() && !t.halted) throw RingFailure(RingProblem.NO_READING)
        }
        if (keep) beats.sorted().getOrNull(beats.size / 2)?.let { v -> _state.update { it.copy(readings = it.readings + (Vital.PULSE to VitalReading(v.toDouble(), System.currentTimeMillis()))) } }
        delay(200)
        _state.update { it.copy(liveBpm = null) }
        return done != null
    }

    /** Measures one thing now. The result stays on the page and goes nowhere else. */
    suspend fun vital(v: Vital) {
        if (_state.value.op != null) return
        if (v == Vital.PULSE) { live(60, keep = true); return }
        _state.update { it.copy(readings = it.readings - v) }
        val r = link(RingOp.VITAL, 2, byHand = true, vital = v) { t, _ ->
            val start = SystemClock.elapsedRealtime(); val most = if (v == Vital.HRV) 90_000L else 45_000L
            var last = 0; var got: Double? = null
            t.say(QRing.measure(v))
            while (got == null) {
                val left = most - (SystemClock.elapsedRealtime() - start); if (left <= 0 || t.halted) break
                // Woken often, so that the bar moves while the ring says nothing.
                val f = t.hear(minOf(left, 1_000)) { QRing.op(it) == QRing.MEASURE && (QRing.refused(it) || QRing.isOf(v, it)) }
                _state.update { it.copy(progress = ((SystemClock.elapsedRealtime() - start).toFloat() / most).coerceAtMost(1f)) }
                if (f == null) continue
                val a = QRing.reading(f); if (QRing.refused(f) || a.over) break
                if (a.raw > 0) last = a.raw
                got = QRing.value(v, a.raw)
            }
            t.say(QRing.endMeasure(v, last))
            // Some firmware gives the result only when it is told to end.
            if (got == null && !t.halted) got = t.hear(3_000) { QRing.op(it) == QRing.MEASURE_END && QRing.isOf(v, it) }?.takeUnless(QRing::refused)?.let { QRing.value(v, QRing.reading(it).raw) }
            VitalReading(got, System.currentTimeMillis())
        }
        if (r != null && !cancelled) _state.update { it.copy(readings = it.readings + (v to r)) }
    }

    /** Chooses what a finger on the ring controls. The ring then does it by itself, as a remote control that Android knows. */
    suspend fun touch(mode: TouchMode) {
        link(RingOp.TOUCH, 2) { t, link ->
            t.ask(QRing.setTouch(mode)) ?: throw RingFailure(RingProblem.NO_ANSWER)
            val now = t.ask(QRing.readTouch())?.let(QRing::touch)
            save { it.copy(touch = now ?: mode) }
            if (mode != TouchMode.OFF && !link.bond()) throw RingFailure(RingProblem.BOND)
        }
    }

    /** Lights it up, to find it. */
    suspend fun find() { link(RingOp.FIND, 2) { t, _ -> repeat(3) { if (!t.halted) { t.say(QRing.find()); t.hear(3_000) { false } } } } }

    /** Tells of each shake of the hand. The ring notices them by itself, so it costs much less than its movement. */
    suspend fun shakes(seconds: Int, onStart: () -> Unit, onShake: () -> Unit): Boolean = link(RingOp.MOTION, 2) { t, _ ->
        val end = SystemClock.elapsedRealtime() + seconds * 1000L
        t.say(QRing.frame(QRing.CAMERA, 4)); onStart()
        while (!t.halted && SystemClock.elapsedRealtime() < end) {
            val f = t.hear(20_000) { QRing.op(it) == QRing.CAMERA }
            if (f != null) { if (!QRing.refused(f) && f[1].toInt() == 2) onShake() } else if (!t.halted) t.say(QRing.frame(QRing.CAMERA, 5))
        }
        t.say(QRing.frame(QRing.CAMERA, 6))
    } != null

    private suspend fun <R : Any> link(op: RingOp, attempts: Int, address: String? = null, byHand: Boolean = false, vital: Vital? = null, work: suspend (QTalk, BleLink) -> R): R? {
        val to = address ?: prefs.getString("address", null) ?: return null
        return attempt(op, attempts, byHand, vital) {
            lateinit var t: QTalk
            val link = BleLink(context, QRING_LINK, onFrame = { t.onFrame(it) }, onBlock = { t.onBlock(it) }, onLost = { t.lost() })
            t = QTalk({ link.hasBlocks }) { data, block -> if (block) link.writeBlock(data) else link.write(data) }
            talk = t
            hangingUp({ withTimeoutOrNull(500) { delay(250) } }, { talk = null; link.close() }) {
                link.open(to)
                if (cancelled) throw RingFailure(RingProblem.LOST)
                _state.update { it.copy(linked = true) }
                // It wants to be asked who it is before anything else.
                link.read(ABOUT, HARDWARE); delay(300)
                work(t, link)
            }
        }
    }

    private companion object {
        const val MOST_DAYS = 6
        val ABOUT: UUID = UUID.fromString("0000180a-0000-1000-8000-00805f9b34fb")
        val HARDWARE: UUID = UUID.fromString("00002a27-0000-1000-8000-00805f9b34fb")
        val FIRMWARE: UUID = UUID.fromString("00002a26-0000-1000-8000-00805f9b34fb")
    }
}
