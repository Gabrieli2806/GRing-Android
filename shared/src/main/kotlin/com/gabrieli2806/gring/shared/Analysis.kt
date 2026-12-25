package com.gabrieli2806.gring.shared

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** What GRing needs to know about the person to estimate calories, distance and VO₂ max. */
data class Profile(val weightKg: Int = 70, val heightCm: Int = 170, val birthYear: Int? = null) {
    /** About 0.41 of the height for each step. */
    val kmPerStep: Double get() = heightCm * 0.414 / 100_000

    /** What the body burns at rest in [minutes], at 1 kcal per kilo and hour. */
    fun restingKcal(minutes: Int): Int = weightKg * minutes / 60

    companion object {
        val WEIGHT = 30..250
        val HEIGHT = 120..220
    }
}

/** GRing's own analysis: from the ring's signals to nights, days and scores. Nothing here comes from Oura's software. */
object Analysis {
    private const val SLOT = 300L
    private const val MIN_BASELINE = 5
    private const val BRISK = 3.0

    fun snapshot(s: Signals, profile: Profile, now: Instant, zone: ZoneId): Snapshot {
        val today = now.atZone(zone).toLocalDate()
        fun local(t: Long): LocalDateTime = Instant.ofEpochSecond(t).atZone(zone).toLocalDateTime()
        // The longest sleep that ends on a day is its night; the others are naps.
        val byDay = s.beds.groupBy { local(it.last).toLocalDate() }.toSortedMap()
        val main = byDay.map { (d, beds) -> d to beds.maxBy { it.last - it.first } }.filter { (_, b) -> b.last - b.first >= 3 * 3600 }
        val mainBeds = main.map { it.second }.toSet()
        val nights = mutableListOf<Night>()
        val temps = mutableListOf<Double>(); val ratios = mutableListOf<Double>()
        for ((date, bed) in main) {
            val temp = s.temp.between(bed.first + 1800, bed.last).map { it[0] }.median()
            val ratio = s.ratio.between(bed.first, bed.last).map { it[0] }.median()
            nights += night(s, bed, date, local(bed.first)).copy(
                tempC = temp,
                tempDeltaC = temp?.let { t -> temps.takeLast(28).takeIf { it.size >= MIN_BASELINE }?.median()?.let { t - it } },
                oxygenShift = ratio?.let { shift(it, ratios.takeLast(28)) },
            )
            temp?.let { temps += it }; ratio?.let { ratios += it }
        }
        val naps = s.beds.filter { it !in mainBeds }.map { night(s, it, local(it.last).toLocalDate(), local(it.first)) }
        val perDay = (if (s.counted) s.steps else s.met).groupBy { local(it.at).toLocalDate() }
        val firstDay = listOfNotNull(perDay.keys.minOrNull(), nights.firstOrNull()?.date).minOrNull() ?: today
        val days = generateSequence(firstDay) { it.plusDays(1) }.takeWhile { it <= today }.map { d -> total(d, perDay[d].orEmpty(), profile, s.counted) }.toList()
        return Snapshot(
            day = day(s, today, now, zone, perDay[today].orEmpty(), nights.lastOrNull()?.takeIf { it.date == today }, profile),
            nights = nights, naps = naps, days = days,
            lastBpm = s.hr.lastOrNull()?.get(0)?.roundToInt(),
            pattern = Pattern.of(s.pulse, main), sample = false,
            // Under 28 °C the ring is on a table, not on a finger.
            lastTempC = s.temp.lastOrNull { it[0] >= 28 }?.takeIf { now.epochSecond - it.at < 86_400 }?.get(0),
            counted = s.counted,
            stress = today.atStartOfDay(zone).toEpochSecond().let { m -> s.stress.between(m, m + 86_400).map { HrSample(((it.at - m) / 60).toInt(), it[0].roundToInt()) } },
        )
    }

    private fun night(s: Signals, bed: LongRange, date: LocalDate, start: LocalDateTime): Night {
        val from = bed.first; val to = bed.last
        val rows = s.sleep.between(from, to)
        val hr = s.hr.between(from, to).map { it.at to it[0] }.ifEmpty { rows.filter { it[0] > 30 }.map { it.at to it[0] } }
        val (spans, source) = stages(s, bed)
        return Night(
            date = date, start = start, spans = spans, source = source,
            // The quietest half hour. With few readings, the lowest quarter of them.
            restingHr = (hr.windowed(6).filter { it.last().first - it.first().first <= 6 * SLOT }.minOfOrNull { w -> w.map { it.second }.average() }
                ?: hr.map { it.second }.sorted().takeIf { it.size >= 4 }?.let { it.take(max(2, it.size / 4)).average() })?.roundToInt(),
            hrvMs = s.hrv.between(from, to).map { it[0] }.ifEmpty { null }?.average()?.roundToInt(),
            spo2 = s.spo2.between(from, to).map { it[0] }.median()?.roundToInt(),
            breathsPerMin = rows.map { it[1] }.filter { it in 5.0..40.0 }.ifEmpty { null }?.average(),
            tempDeltaC = null,
        )
    }

    /** The ring's optical ratio goes up when oxygen goes down. */
    private fun shift(ratio: Double, before: List<Double>): OxygenShift? {
        if (before.size < MIN_BASELINE) return null
        val mid = before.median()!!
        val spread = max(1.4826 * before.map { abs(it - mid) }.median()!!, mid * 0.01)
        return when { ratio > mid + 2 * spread -> OxygenShift.LOWER; ratio < mid - 2 * spread -> OxygenShift.HIGHER; else -> OxygenShift.USUAL }
    }

    fun stages(s: Signals, bed: LongRange): Pair<List<StageSpan>, StageSource> {
        val minutes = ((bed.last - bed.first) / 60).toInt()
        // The ring's own stages, when it sends them for most of this sleep.
        s.stages.firstOrNull { (at, text) -> min(bed.last, at + text.length * 30L) - max(bed.first, at) > (bed.last - bed.first) * 6 / 10 }?.let { (at, text) ->
            return spans(minutes) { m ->
                when (text.getOrNull(((bed.first + m * 60 - at) / 30).toInt())) { 'D' -> Stage.DEEP; 'R' -> Stage.REM; 'L' -> Stage.LIGHT; else -> Stage.AWAKE }
            } to StageSource.RING
        }
        val rows = s.sleep.between(bed.first - SLOT + 1, bed.last)
        val slots = minutes / 5
        if (slots == 0 || rows.size < slots * 0.4) return listOf(StageSpan(Stage.LIGHT, minutes)) to StageSource.NONE
        return estimate(bed, minutes, rows) to StageSource.ESTIMATE
    }

    /**
     * GRing's own rough estimate, five minutes at a time. Deep sleep has a slow pulse, even breathing and no
     * movement, mostly early; REM has a quicker pulse and uneven breathing without movement, mostly late.
     */
    private fun estimate(bed: LongRange, minutes: Int, rows: List<Row>): List<StageSpan> {
        val asleep = rows.filter { it[4] >= 0.5 }
        fun rank(k: Int): (Double) -> Double { val sorted = asleep.map { it[k] }.sorted(); return { v -> if (sorted.isEmpty()) .5 else (sorted.count { it < v } + sorted.count { it <= v }) / 2.0 / sorted.size } }
        val pulse = rank(0); val uneven = rank(2); val motion = rank(3)
        val onset = asleep.firstOrNull()?.at ?: bed.first
        val raw = rows.map { r ->
            val part = ((r.at - onset).toDouble() / max(1, bed.last - onset)).coerceIn(0.0, 1.0)
            val still = motion(r[3]) < 0.8
            val deep = (1 - pulse(r[0])) * 0.45 + (1 - uneven(r[2])) * 0.35 + (1 - part) * 0.2
            val rem = pulse(r[0]) * 0.3 + uneven(r[2]) * 0.4 + part * 0.3
            r.at to when {
                r[4] < 0.5 -> Stage.AWAKE
                still && deep > 0.66 -> Stage.DEEP
                still && rem > 0.62 && r.at - onset > 3600 -> Stage.REM
                else -> Stage.LIGHT
            }
        }
        // One odd slot between two equal ones is noise.
        val smooth = raw.mapIndexed { i, (t, st) ->
            val a = raw.getOrNull(i - 1)?.second; val b = raw.getOrNull(i + 1)?.second
            t to if (a != null && a == b && st != Stage.AWAKE) a else st
        }
        var i = 0
        return spans(minutes) { m ->
            val t = bed.first + m * 60
            while (i + 1 < smooth.size && smooth[i + 1].first <= t) i++
            smooth[i].second
        }
    }

    private fun spans(minutes: Int, at: (Int) -> Stage): List<StageSpan> = buildList {
        for (m in 0 until minutes) { val st = at(m); val last = lastOrNull(); if (last?.stage == st) set(lastIndex, last.copy(minutes = last.minutes + 1)) else add(StageSpan(st, 1)) }
    }

    /** Steps in a minute at a given effort, from published walking and running cadences. An estimate, not a count. */
    fun stepsPerMinute(met: Double): Double = when {
        met < 2.0 -> 0.0
        met < 3 -> (met - 2) * 100
        met < 6 -> 100 + (met - 3) * 10
        else -> min(180.0, 130 + (met - 6) * 10)
    }

    fun steps(rows: List<Row>): Int = rows.sumOf { stepsPerMinute(it[0]) }.roundToInt()

    /** Energy above rest: one kilocalorie per kilogram, hour and MET. */
    fun kcal(rows: List<Row>, p: Profile): Double = rows.sumOf { max(0.0, it[0] - 1) } * p.weightKg / 60

    // From here on, rings that count steps by quarters of an hour. An easy walk is 100 steps a minute, at about 3 MET.

    fun stepsKcal(rows: List<Row>, p: Profile): Double = rows.sumOf { it[0] } * p.weightKg / 3000
    private fun activeMinutes(steps: Double) = if (steps >= 300) min(15, (steps / 100).roundToInt()) else 0

    /** Quarters in a row with an average of 60 steps a minute or more. */
    fun walks(steps: List<Row>): List<List<Row>> {
        val out = mutableListOf<MutableList<Row>>()
        for (r in steps) if (r[0] >= 900) { val last = out.lastOrNull(); if (last != null && r.at - last.last().at <= QRing.QUARTER) last += r else out += mutableListOf(r) }
        return out
    }

    /** Every stretch of effort, in Unix seconds. */
    fun efforts(s: Signals): List<LongRange> = if (s.counted) walks(s.steps).map { it.first().at..it.last().at + QRing.QUARTER } else workouts(s.met).map { it.first().at..it.last().at + 60 }

    private fun total(d: LocalDate, rows: List<Row>, p: Profile, counted: Boolean) = if (counted) DayTotal(d, rows.sumOf { it[0] }.roundToInt(), stepsKcal(rows, p).roundToInt(), rows.sumOf { activeMinutes(it[0]) }) else DayTotal(d, steps(rows), kcal(rows, p).roundToInt(), rows.count { it[0] >= BRISK })

    private fun day(s: Signals, today: LocalDate, now: Instant, zone: ZoneId, met: List<Row>, night: Night?, p: Profile): Day {
        val midnight = today.atStartOfDay(zone).toEpochSecond()
        fun minute(t: Long) = Math.floorDiv(t - midnight, 60L).toInt()
        val from = night?.start?.atZone(zone)?.toEpochSecond()?.let { min(it, midnight) } ?: midnight
        val movement = FloatArray(96)
        for (r in met) { val q = minute(r.at) / 15; if (q in 0..95) movement[q] += if (s.counted) (r[0] / 1500).coerceIn(0.0, 1.0).toFloat() else ((r[0] - 1) / 3).coerceIn(0.0, 1.0).toFloat() / 15 }
        val sum = total(today, met, p, s.counted)
        return Day(
            date = today, nowMinute = minute(now.epochSecond).coerceIn(0, 1439),
            heart = s.hr.between(from, midnight + 86_400).map { HrSample(minute(it.at), it[0].roundToInt()) },
            movement = movement.toList(), steps = sum.steps, activeKcal = sum.activeKcal, activeMin = sum.activeMin,
            workouts = if (s.counted) walks(met).map { w ->
                val hr = s.hr.between(w.first().at, w.last().at + QRing.QUARTER).map { it[0] }
                Workout(minute(w.first().at), w.size * 15, w.sumOf { it[0] } * p.kmPerStep, hr.ifEmpty { null }?.average()?.roundToInt())
            } else workouts(met).map { w ->
                val hr = s.hr.between(w.first().at, w.last().at + 60).map { it[1] }
                Workout(minute(w.first().at), ((w.last().at - w.first().at) / 60 + 1).toInt(), steps(w) * p.kmPerStep, hr.ifEmpty { null }?.average()?.roundToInt())
            },
        )
    }

    /** At least ten minutes of effort, with pauses of up to three minutes. */
    fun workouts(met: List<Row>): List<List<Row>> {
        val out = mutableListOf<MutableList<Row>>()
        for (r in met) if (r[0] >= 3.5) { val last = out.lastOrNull(); if (last != null && r.at - last.last().at <= 240) last += r else out += mutableListOf(r) }
        return out.filter { it.size >= 10 }
    }

    /** Uth and others: 15.3 times highest over resting pulse, with the highest from age (Tanaka). A rough estimate. */
    fun vo2max(nights: List<Night>, p: Profile, year: Int): Double? {
        val age = year - (p.birthYear ?: return null)
        val rest = nights.takeLast(7).mapNotNull { it.restingHr }.takeIf { it.size >= 3 }?.average() ?: return null
        return if (age in 14..100) 15.3 * (208 - 0.7 * age) / rest else null
    }
}
