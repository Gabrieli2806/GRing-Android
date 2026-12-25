package com.gabrieli2806.gring.shared

import java.time.LocalDate
import java.time.LocalDateTime

enum class Stage { DEEP, LIGHT, REM, AWAKE }

data class StageSpan(val stage: Stage, val minutes: Int)

/** Where the stages come from: the ring, GRing's own estimate, or nowhere because there is too little data. */
enum class StageSource { RING, ESTIMATE, NONE }

/** Oxygen against the person's own usual, for rings that send no percentage. */
enum class OxygenShift { LOWER, USUAL, HIGHER }

/** One sleep. [date] is the day the person woke up. What the ring did not measure is null. */
data class Night(
    val date: LocalDate,
    val start: LocalDateTime,
    val spans: List<StageSpan>,
    val restingHr: Int?,
    val hrvMs: Int?,
    val spo2: Int?,
    val breathsPerMin: Double?,
    /** Skin temperature against the person's own baseline; null until there is one. */
    val tempDeltaC: Double?,
    val tempC: Double? = null,
    val oxygenShift: OxygenShift? = null,
    val source: StageSource = StageSource.ESTIMATE,
) {
    val inBedMin: Int = spans.sumOf { it.minutes }
    val end: LocalDateTime = start.plusMinutes(inBedMin.toLong())
    val asleepMin: Int = inBedMin - minutesOf(Stage.AWAKE)
    val efficiency: Double = if (inBedMin == 0) 0.0 else asleepMin.toDouble() / inBedMin

    fun minutesOf(stage: Stage): Int = spans.filter { it.stage == stage }.sumOf { it.minutes }

    /** The stage at [minute] minutes after [start], or null outside the night. */
    fun stageAt(minute: Int): Stage? {
        if (minute < 0) return null
        var t = 0
        for (s in spans) {
            t += s.minutes
            if (minute < t) return s.stage
        }
        return null
    }
}

/** A heart-rate reading. [minute] counts from midnight of the day shown; last night's readings are negative. */
data class HrSample(val minute: Int, val bpm: Int)

data class Workout(val startMinute: Int, val minutes: Int, val km: Double, val avgHr: Int?) {
    val endMinute: Int get() = startMinute + minutes

    /** Seconds per kilometre, or null without a distance. */
    val paceSec: Int? get() = if (km > 0) (minutes * 60 / km).toInt() else null
}

data class Day(
    val date: LocalDate,
    /** How far into the day the data goes. */
    val nowMinute: Int,
    val heart: List<HrSample>,
    /** Movement from 0 to 1 per quarter of an hour, 96 values. */
    val movement: List<Float>,
    val steps: Int,
    val activeKcal: Int,
    val activeMin: Int,
    val workouts: List<Workout>,
) {
    fun heartAt(minute: Int): HrSample? = heart.minByOrNull { kotlin.math.abs(it.minute - minute) }
        ?.takeIf { kotlin.math.abs(it.minute - minute) <= 15 }
}

data class DayTotal(val date: LocalDate, val steps: Int, val activeKcal: Int, val activeMin: Int)

data class Snapshot(
    val day: Day,
    /** Main sleeps, oldest first. */
    val nights: List<Night>,
    val naps: List<Night>,
    /** Oldest first; the last one is today. */
    val days: List<DayTotal>,
    /** The newest pulse the ring has sent. */
    val lastBpm: Int?,
    val pattern: Pattern,
    val sample: Boolean,
    /** The newest skin temperature of the last day, in °C. */
    val lastTempC: Double? = null,
    /** The ring counted the steps. */
    val counted: Boolean = false,
    /** The stress of the day shown, from 1 to 100 as the ring gives it. */
    val stress: List<HrSample> = emptyList(),
) {
    /** The sleep that ended today, if it has been synced. */
    val lastNight: Night? get() = nights.lastOrNull()?.takeIf { it.date == day.date }
    val hasData: Boolean get() = nights.isNotEmpty() || day.heart.isNotEmpty() || days.any { it.steps > 0 }
}

/** A blood-pressure reading typed in from an arm cuff. */
data class CuffReading(val epochMinute: Long, val systolic: Int, val diastolic: Int)
