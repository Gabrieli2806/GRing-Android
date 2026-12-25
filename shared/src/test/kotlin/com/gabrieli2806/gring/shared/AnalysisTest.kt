package com.gabrieli2806.gring.shared

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

class AnalysisTest {
    private val zone = ZoneId.of("America/New_York")
    private val today = LocalDate.of(2026, 12, 20)
    private val now = today.atTime(15, 0).atZone(zone).toInstant()
    private fun at(d: LocalDate, h: Int, m: Int = 0) = d.atTime(h, m).atZone(zone).toEpochSecond()
    private fun row(t: Long, vararg v: Double) = Row(t, v)

    /** Fourteen nights from 23:00 to 07:00: quiet at first, uneven at the end, awake for the last twenty minutes. */
    private fun signals(shape: (Int) -> Double = { .3 }): Signals {
        val hr = mutableListOf<Row>(); val hrv = mutableListOf<Row>(); val sleep = mutableListOf<Row>(); val temp = mutableListOf<Row>(); val ratio = mutableListOf<Row>()
        val pulse = mutableListOf<Row>(); val beds = mutableListOf<LongRange>()
        for (ago in 39 downTo 0) {
            val a = at(today.minusDays(ago + 1L), 23); val b = a + 8 * 3600
            beds += a..b
            for (i in 0 until 96) {
                val t = a + i * 300; val bpm = 48.0 + i / 12
                hr += row(t, bpm, bpm + 4); hrv += row(t, 50.0); ratio += row(t, if (ago == 0) .60 else .50)
                sleep += row(t, bpm, 14.0, i / 100.0, if (i > 91) 9.0 else 0.0, if (i > 91) 0.0 else 1.0)
                temp += row(t, if (ago == 0) 35.1 else 34.6)
            }
            repeat(4) { pulse += row(a + 3600L * (it + 1), 150.0 + ago % 3, 280.0 + ago % 4, .4 + ago % 2 * .01, shape(ago), 52.0) }
        }
        val met = (0 until 20).map { row(at(today, 10, it), 4.0) } + (0 until 5).map { row(at(today, 12, it), 2.2) }
        return Signals(1, null, hr, hrv, temp, emptyList(), ratio, sleep, met, beds, pulse = pulse)
    }

    @Test fun `a night gets its figures and an estimate of its stages`() {
        val snap = Analysis.snapshot(signals(), Profile(), now, zone)
        val n = snap.lastNight!!
        assertEquals(40, snap.nights.size)
        assertEquals(480, n.inBedMin)
        assertEquals(48, n.restingHr)
        assertEquals(50, n.hrvMs)
        assertEquals(.5, n.tempDeltaC!!, 1e-6)
        assertEquals(35.1, snap.lastTempC!!, 1e-6)
        val t = now.epochSecond
        fun last(vararg rows: Row) = Analysis.snapshot(Signals(temp = rows.toList()), Profile(), now, zone).lastTempC
        assertEquals("a ring on a table does not count", 33.0, last(Row(t - 900, doubleArrayOf(33.0)), Row(t - 300, doubleArrayOf(23.0)))!!, 1e-6)
        assertNull("too old", last(Row(t - 90_000, doubleArrayOf(34.0))))
        assertEquals(OxygenShift.LOWER, n.oxygenShift)
        assertNull("only the ring's own percentage counts", n.spo2)
        assertEquals(StageSource.ESTIMATE, n.source)
        assertEquals(20, n.minutesOf(Stage.AWAKE))
        assertEquals(Stage.DEEP, n.stageAt(30))
        assertEquals(Stage.REM, n.stageAt(440))
        assertNotNull(Scores.recovery(snap.nights))
        assertNull("the first night has no baseline", snap.nights.first().tempDeltaC)
    }

    @Test fun `the ring's own stages win`() {
        val s = signals(); val bed = s.beds.last()
        val own = Signals(1, beds = listOf(bed), sleep = s.sleep, stages = listOf(bed.first to "L".repeat(400) + "D".repeat(560)))
        val (spans, source) = Analysis.stages(own, bed)
        assertEquals(StageSource.RING, source)
        assertEquals(listOf(StageSpan(Stage.LIGHT, 200), StageSpan(Stage.DEEP, 280)), spans)
        assertEquals(StageSource.NONE, Analysis.stages(Signals(1), bed).second)
    }

    @Test fun `movement becomes steps, minutes and a workout`() {
        val d = Analysis.snapshot(signals(), Profile(weightKg = 60), now, zone).day
        assertEquals(20 * 110 + 100, d.steps)
        assertEquals(20, d.activeMin)
        assertEquals(66, d.activeKcal)
        assertEquals(1, d.workouts.size)
        assertEquals(600, d.workouts[0].startMinute)
        assertEquals(20, d.workouts[0].minutes)
        assertNull("no pulse was measured then", d.workouts[0].avgHr)
        assertEquals(900, d.nowMinute)
        assertEquals(-60, d.heart.first().minute)
    }

    @Test fun `no data is not a crash`() {
        val snap = Analysis.snapshot(Signals(), Profile(), now, zone)
        assertFalse(snap.hasData)
        assertNull(snap.lastNight); assertNull(snap.lastBpm); assertNull(Scores.recovery(snap.nights)); assertNull(Scores.heart(snap.nights))
        assertEquals(1, snap.days.size)
    }

    @Test fun `the pattern needs thirty nights and several that agree`() {
        fun state(shape: (Int) -> Double, drop: Int = 0): Pattern = signals(shape).let { s ->
            Analysis.snapshot(Signals(1, beds = s.beds.drop(drop), pulse = s.pulse), Profile(), now, zone).pattern
        }
        assertEquals(Pattern.State.STEADY, state({ .3 + it % 3 * .01 }).state)
        assertEquals("one odd night is not a pattern", Pattern.State.STEADY, state({ if (it == 0) .9 else .3 }).state)
        assertEquals(Pattern.State.CHANGED, state({ if (it < 5) .6 else .3 }).state)
        assertEquals("the other direction does not alert", Pattern.State.STEADY, state({ if (it < 5) .1 else .3 }).state)
        val few = state({ if (it < 5) .6 else .3 }, drop = 20)
        assertEquals(Pattern.State.LEARNING, few.state); assertEquals(20, few.nights)
    }

    @Test fun `it reads what the core writes`() {
        val s = Signals.parse("""{"events":7,"undated":0,"battery":[1700000000,81],"hr":[[10,50.0,55.0]],"met":[[60,3.5]],"beds":[[1,2]],"stages":[[5,"DLR"]],"pulse":[]}""")
        assertEquals(7, s.events); assertEquals(81, s.battery!!.second); assertEquals(55.0, s.hr[0][1], 0.0); assertEquals("DLR", s.stages[0].second); assertEquals(2L, s.beds[0].last)
        assertNull(Signals.parse("""{"events":0,"battery":null}""").battery)
    }

    @Test fun `vo2 max needs an age`() {
        val nights = Analysis.snapshot(signals(), Profile(), now, zone).nights
        assertNull(Analysis.vo2max(nights, Profile(), 2026))
        assertTrue(Analysis.vo2max(nights, Profile(birthYear = 1990), 2026)!! in 50.0..65.0)
    }
}
