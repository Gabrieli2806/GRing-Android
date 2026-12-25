package com.gabrieli2806.gring.ring

import com.gabrieli2806.gring.shared.Feature
import com.gabrieli2806.gring.shared.QRing
import com.gabrieli2806.gring.shared.Row
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/** The series that a QRing sends. The numbers are stored: never change them. */
enum class Series(val id: Int) { PULSE(1), HRV(2), STRESS(3), OXYGEN(4), TEMPERATURE(5), STEPS(6) }

/** Where what comes down is kept. */
interface QKeeper {
    fun rows(series: Series, rows: List<Row>)
    fun sleeps(list: List<QRing.Sleep>)
    fun steps(from: Long, to: Long): List<Row>
}

/** What a QRing says when it is asked, over a [QTalk]. No Bluetooth here, so it can be tried without a ring. */
internal class QSync(private val t: QTalk, private val zone: ZoneId = ZoneId.systemDefault(), private val clock: () -> Instant = Instant::now) {
    private fun today(): LocalDate = clock().atZone(zone).toLocalDate()

    /** Says hello, sets its clock and learns what it can do. */
    suspend fun hello(): Pair<QRing.Abilities, Int?> {
        val time = t.ask(QRing.time(LocalDateTime.ofInstant(clock(), zone).plusSeconds(1))); val more = t.ask(QRing.frame(QRing.ABILITIES))
        val battery = t.ask(QRing.frame(QRing.BATTERY))
        // Every ring of the family knows its battery. One that says nothing at all is asleep, or is something else.
        if (time == null && more == null && battery == null) throw RingFailure(RingProblem.NO_ANSWER)
        return QRing.abilities(time, more, t.hasBlocks()) to battery?.let(QRing::battery)
    }

    class Settings(val on: Map<Measure, Boolean>, val every: Int?)

    /** Makes the changes in [want] and in [every], and reads back what the ring kept: its yes is not enough. */
    suspend fun settings(want: Map<Measure, Boolean>, every: Int?): Settings {
        val on = LinkedHashMap<Measure, Boolean>()
        var minutes: Int? = null
        t.ask(QRing.frame(QRing.PULSE_AUTO, 1))?.let { f ->
            var now = QRing.pulseAuto(f); val wish = want[Measure.PULSE]
            if (wish != null && wish != now.on || every != null && every != now.every) {
                t.ask(QRing.setPulseAuto(now, wish ?: now.on, every ?: now.every.takeIf { it > 0 } ?: 30))
                t.ask(QRing.frame(QRing.PULSE_AUTO, 1))?.let { now = QRing.pulseAuto(it) }
            }
            on[Measure.PULSE] = now.on; minutes = now.every
        }
        for ((m, op) in listOf(Measure.OXYGEN to QRing.OXYGEN_AUTO, Measure.HRV to QRing.HRV_AUTO, Measure.STRESS to QRing.STRESS_AUTO)) {
            var now = (t.ask(QRing.frame(op, 1)) ?: continue)[2].toInt() == 1; val wish = want[m]
            if (wish != null && wish != now) { t.ask(QRing.frame(op, 2, if (wish) 1 else 0)); t.ask(QRing.frame(op, 1))?.let { now = it[2].toInt() == 1 } }
            on[m] = now
        }
        t.ask(QRing.frame(QRing.TEMP_AUTO, 3, 1))?.let { f ->
            var now = QRing.tempAuto(f); val wish = want[Measure.TEMPERATURE]
            if (wish != null && wish != now.on) { t.ask(QRing.setTempAuto(now, wish)); t.ask(QRing.frame(QRing.TEMP_AUTO, 3, 1))?.let { now = QRing.tempAuto(it) } }
            on[Measure.TEMPERATURE] = now.on
        }
        return Settings(on, minutes)
    }

    /** Brings the last [back] days and today. The ring keeps about a week. */
    suspend fun history(features: Set<Feature>, back: Int, keep: QKeeper, progress: (Float, Int) -> Unit) {
        val today = today(); var count = 0
        val days = (back downTo 0).toList()
        val jobs = ArrayList<suspend () -> Boolean>()
        fun now() = clock().epochSecond
        fun series(s: Series, rows: List<Row>) { if (rows.isNotEmpty()) { keep.rows(s, rows); count += rows.size } }
        fun byDay(s: Series, op: Int, range: IntRange, request: (Int) -> ByteArray) = days.mapTo(jobs) { ago ->
            { val d = QRing.Day(op, today.minusDays(ago.toLong())); t.askMany(request(ago), d::add).also { whole -> if (whole) series(s, d.rows(zone, now(), range)) } }
        }
        byDay(Series.PULSE, QRing.PULSE_DAY, 30..240) { QRing.pulseDay(today.minusDays(it.toLong())) }
        if (Feature.HRV in features) byDay(Series.HRV, QRing.HRV_DAY, 1..250) { QRing.frame(QRing.HRV_DAY, it) }
        if (Feature.STRESS in features) byDay(Series.STRESS, QRing.STRESS_DAY, 1..100) { QRing.frame(QRing.STRESS_DAY, it) }
        days.mapTo(jobs) { ago -> { val s = QRing.Steps(); t.askMany(QRing.stepsDay(ago), s::add).also { if (it) series(Series.STEPS, s.rows(zone, now())) } } }
        jobs += {
            t.ask(QRing.frame(QRing.STEPS_NOW))?.let { f ->
                val start = today.atStartOfDay(zone).toEpochSecond()
                QRing.running(keep.steps(start, now() + 1), QRing.stepsNow(f), zone, now())?.let { series(Series.STEPS, listOf(it)) }
            }
            true
        }
        if (t.hasBlocks()) {
            jobs += { t.askBlocks(QRing.block(QRing.SLEEP, 0xff, 1), 6_000) { action, body -> if (action == QRing.SLEEP || action == QRing.NAP) { val l = QRing.sleeps(action, body, today, zone); if (l.isNotEmpty()) { keep.sleeps(l); count += l.size } }; action == QRing.NAP }; true }
            if (Feature.OXYGEN in features) jobs += { t.askBlocks(QRing.block(QRing.OXYGEN, 0xff), 6_000) { action, body -> if (action == QRing.OXYGEN) series(Series.OXYGEN, QRing.oxygen(body, today, zone, now())); action == QRing.OXYGEN }; true }
            // It answers with every day from that one until today, one block each.
            if (Feature.TEMPERATURE in features) jobs += { t.askBlocks(QRing.block(QRing.TEMP, back), 6_000) { action, body -> if (action == QRing.TEMP) series(Series.TEMPERATURE, QRing.temperatures(body, today, zone, now())); action == QRing.TEMP && (body.isEmpty() || body[0].toInt() == 0) }; true }
        }
        jobs.forEachIndexed { i, job -> if (t.halted) throw RingFailure(RingProblem.LOST); job(); progress((i + 1f) / jobs.size, count) }
    }
}
