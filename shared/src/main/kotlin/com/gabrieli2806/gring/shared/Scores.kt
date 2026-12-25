package com.gabrieli2806.gring.shared

import kotlin.math.abs
import kotlin.math.roundToInt

/** GRing's own, open formulas. They are not Oura's scores and do not try to match them. */
object Scores {
    const val SLEEP_NEED_MIN = 480
    const val ACTIVE_GOAL_MIN = 30
    private const val MIN_BASELINE = 5

    /** 45 % time asleep, 20 % efficiency, 20 % deep and 15 % REM. */
    fun sleep(n: Night, needMin: Int = SLEEP_NEED_MIN): Int {
        if (n.asleepMin == 0) return 0
        val time = n.asleepMin.toDouble() / needMin
        val efficiency = (n.efficiency - 0.6) / 0.32
        val deep = n.minutesOf(Stage.DEEP) / 90.0
        val rem = n.minutesOf(Stage.REM) / 105.0
        // Without stages only time and efficiency count.
        if (n.source == StageSource.NONE) return percent((0.45 * unit(time) + 0.20 * unit(efficiency)) / 0.65)
        return percent(0.45 * unit(time) + 0.20 * unit(efficiency) + 0.20 * unit(deep) + 0.15 * unit(rem))
    }

    /** Resting pulse and HRV against the person's own earlier nights. Null until there are enough of them. */
    fun heart(nights: List<Night>): Int? {
        val n = nights.lastOrNull() ?: return null
        val prior = nights.dropLast(1)
        val hrvs = prior.mapNotNull { it.hrvMs }; val rests = prior.mapNotNull { it.restingHr }
        if (n.hrvMs == null || n.restingHr == null || hrvs.size < MIN_BASELINE || rests.size < MIN_BASELINE) return null
        val hrv = 0.7 + (n.hrvMs / hrvs.average() - 1) * 1.6
        val rest = 0.7 - (n.restingHr / rests.average() - 1) * 3.0
        return percent(0.55 * unit(hrv) + 0.45 * unit(rest))
    }

    /** 50 % heart, 35 % sleep and 15 % how close skin temperature is to its baseline. Without a temperature the other two share its part. */
    fun recovery(nights: List<Night>): Int? {
        val heart = heart(nights) ?: return null
        val base = 0.50 * heart / 100 + 0.35 * sleep(nights.last()) / 100
        val delta = nights.last().tempDeltaC ?: return percent(base / 0.85)
        return percent(base + 0.15 * unit(1 - abs(delta)))
    }

    /** 60 % steps and 40 % active minutes. */
    fun activity(day: Day, stepGoal: Int): Int =
        percent(0.6 * unit(day.steps.toDouble() / stepGoal) + 0.4 * unit(day.activeMin.toDouble() / ACTIVE_GOAL_MIN))

    /** The middle of the person's own values: mean plus or minus one standard deviation. */
    fun usualRange(values: List<Double>): ClosedFloatingPointRange<Double>? {
        if (values.size < MIN_BASELINE) return null
        val mean = values.average()
        val sd = kotlin.math.sqrt(values.sumOf { (it - mean) * (it - mean) } / values.size)
        return (mean - sd)..(mean + sd)
    }

    private fun unit(x: Double) = x.coerceIn(0.0, 1.0)
    private fun percent(x: Double) = (unit(x) * 100).roundToInt()
}

/** What to say about cuff readings. It never says that a pressure is fine. */
enum class CuffAdvice { NONE, HIGH_AVERAGE, VERY_HIGH }

object Cuff {
    val SYSTOLIC = 70..250
    val DIASTOLIC = 40..150

    fun isPlausible(systolic: Int, diastolic: Int): Boolean =
        systolic in SYSTOLIC && diastolic in DIASTOLIC && systolic > diastolic

    /** Very high looks at the newest reading; high needs the average of the last three. */
    fun advice(readings: List<CuffReading>): CuffAdvice {
        val sorted = readings.sortedByDescending { it.epochMinute }
        val last = sorted.firstOrNull() ?: return CuffAdvice.NONE
        if (last.systolic >= 180 || last.diastolic >= 120) return CuffAdvice.VERY_HIGH
        val recent = sorted.take(3)
        if (recent.size == 3 && (recent.map { it.systolic }.average() >= 130 || recent.map { it.diastolic }.average() >= 80)) {
            return CuffAdvice.HIGH_AVERAGE
        }
        return CuffAdvice.NONE
    }

    fun encode(readings: List<CuffReading>): String =
        readings.joinToString(";") { "${it.epochMinute},${it.systolic},${it.diastolic}" }

    fun decode(text: String): List<CuffReading> = text.split(';').mapNotNull { row ->
        val p = row.split(',')
        if (p.size != 3) return@mapNotNull null
        CuffReading(p[0].toLongOrNull() ?: return@mapNotNull null, p[1].toIntOrNull() ?: return@mapNotNull null, p[2].toIntOrNull() ?: return@mapNotNull null)
    }
}
