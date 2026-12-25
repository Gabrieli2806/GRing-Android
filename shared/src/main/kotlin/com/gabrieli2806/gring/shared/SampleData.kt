package com.gabrieli2806.gring.shared

import java.time.LocalDate
import java.time.LocalTime
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

/** Invented data, the same on every run for a given date. It is only shown together with a "sample data" label. */
object SampleData {
    private const val NOW = 18 * 60 + 40
    private val LAST_NIGHT = "A10 L28 D34 L30 R16 A4 L38 D26 L34 R26 A6 L42 D18 L30 R32 A5 L26 R34 L16 A7"

    fun snapshot(today: LocalDate, days: Int = 30): Snapshot {
        val rnd = Random(2806)
        val nights = (days - 1 downTo 0).map { ago -> if (ago == 0) lastNight(today) else night(today.minusDays(ago.toLong()), rnd) }
        val day = day(today, nights.last())
        val totals = List(days - 1) { i -> val s = 5200 + rnd.nextInt(6400); DayTotal(today.minusDays(days - 1L - i), s, s / 19, s / 150) } + DayTotal(today, day.steps, day.activeKcal, day.activeMin)
        return Snapshot(day, nights, emptyList(), totals, lastBpm = 62, pattern = Pattern.NONE, sample = true, lastTempC = 34.6)
    }

    private fun parse(text: String) = text.split(' ').map { s ->
        val stage = when (s[0]) { 'D' -> Stage.DEEP; 'L' -> Stage.LIGHT; 'R' -> Stage.REM; else -> Stage.AWAKE }
        StageSpan(stage, s.drop(1).toInt())
    }

    private fun lastNight(today: LocalDate) = Night(
        date = today, start = today.minusDays(1).atTime(23, 24), spans = parse(LAST_NIGHT),
        restingHr = 47, hrvMs = 58, spo2 = 97, breathsPerMin = 14.2, tempDeltaC = 0.1,
    )

    private fun night(date: LocalDate, rnd: Random): Night {
        val spans = buildList {
            add(StageSpan(Stage.AWAKE, 5 + rnd.nextInt(12)))
            repeat(4) { cycle ->
                add(StageSpan(Stage.LIGHT, 22 + rnd.nextInt(20)))
                add(StageSpan(Stage.DEEP, max(6, 34 - cycle * 9 + rnd.nextInt(10))))
                add(StageSpan(Stage.LIGHT, 18 + rnd.nextInt(18)))
                add(StageSpan(Stage.REM, 12 + cycle * 6 + rnd.nextInt(10)))
                add(StageSpan(Stage.AWAKE, 2 + rnd.nextInt(6)))
            }
        }
        return Night(
            date = date, start = date.minusDays(1).atTime(LocalTime.of(22, 50)).plusMinutes(rnd.nextLong(80)), spans = spans,
            restingHr = 47 + rnd.nextInt(5), hrvMs = 46 + rnd.nextInt(12), spo2 = 95 + rnd.nextInt(4),
            breathsPerMin = 13.8 + rnd.nextInt(8) / 10.0, tempDeltaC = (rnd.nextInt(7) - 3) / 10.0,
        )
    }

    private fun max(a: Int, b: Int) = if (a > b) a else b

    private fun day(today: LocalDate, night: Night): Day {
        val walk = Workout(startMinute = 17 * 60 + 27, minutes = 40, km = 3.6, avgHr = 124)
        val nightStart = -36
        val nightEnd = nightStart + night.inBedMin
        val heart = (nightStart..NOW step 4).map { m -> HrSample(m, bpm(m, nightEnd, walk)) }
        val movement = List(96) { q ->
            val m = q * 15; val h = m / 60.0
            when {
                m < nightEnd || m > NOW -> 0f
                m + 15 > walk.startMinute && m < walk.endMinute -> 1f
                m in 775 until 820 -> 0.65f
                else -> (0.1 + 0.42 * abs(sin(h * 2.3) * sin(h * 0.9))).toFloat()
            }
        }
        return Day(today, NOW, heart, movement, steps = 7842, activeKcal = 412, activeMin = 52, workouts = listOf(walk))
    }

    private fun bpm(minute: Int, nightEnd: Int, walk: Workout): Int {
        val h = minute / 60.0
        val noise = sin(h * 9.1) * 2.2 + sin(h * 23.7) * 1.6
        val v = when {
            minute < nightEnd -> 48 + ((h - 4) / 4.6).pow(2) * 9 + noise * 0.5
            minute in walk.startMinute..walk.endMinute -> 84 + 48 * sin((minute - walk.startMinute).toDouble() / walk.minutes * PI).pow(0.35) + noise
            else -> 69 + noise * 1.8 + 5 * sin((h - 7) / 3)
        }
        return v.roundToInt()
    }
}
