package com.gabrieli2806.gring.shared

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class SharedTest {
    private val snap = SampleData.snapshot(LocalDate.of(2026, 12, 22))

    @Test fun lastNightAddsUp() {
        val n = snap.lastNight!!
        assertEquals(462, n.inBedMin)
        assertEquals(430, n.asleepMin)
        assertEquals(78, n.minutesOf(Stage.DEEP))
        assertEquals(108, n.minutesOf(Stage.REM))
        assertEquals("07:06", n.end.toLocalTime().toString())
    }

    @Test fun stageAtCoversTheNightAndNothingElse() {
        val n = snap.lastNight!!
        assertEquals(Stage.AWAKE, n.stageAt(0))
        assertEquals(Stage.LIGHT, n.stageAt(10))
        assertEquals(Stage.DEEP, n.stageAt(38))
        assertNull(n.stageAt(-1))
        assertNull(n.stageAt(462))
    }

    @Test fun sampleIsStable() = assertEquals(snap, SampleData.snapshot(LocalDate.of(2026, 12, 22)))

    @Test fun workoutAverageMatchesItsPulse() {
        val w = snap.day.workouts.single()
        val avg = snap.day.heart.filter { it.minute in w.startMinute..w.endMinute }.map { it.bpm }.average()
        assertEquals(w.avgHr!!.toDouble(), avg, 6.0)
        assertEquals(666, w.paceSec)
    }

    @Test fun scoresStayInRangeForEveryNight() {
        for (n in snap.nights) assertTrue(Scores.sleep(n) in 0..100)
        for (i in 6..snap.nights.size) assertTrue(Scores.recovery(snap.nights.take(i))!! in 0..100)
        assertTrue(Scores.activity(snap.day, 9000) in 0..100)
    }

    @Test fun noBaselineMeansNoScore() {
        assertNull(Scores.heart(snap.nights.take(5)))
        assertNull(Scores.recovery(snap.nights.take(3)))
        assertNull(Scores.usualRange(listOf(1.0, 2.0)))
    }

    @Test fun moreSleepNeverScoresLower() {
        val n = snap.lastNight!!
        val shorter = n.copy(spans = n.spans.dropLast(6))
        assertTrue(Scores.sleep(shorter) < Scores.sleep(n))
    }

    @Test fun cuffAdvice() {
        fun r(t: Long, s: Int, d: Int) = CuffReading(t, s, d)
        assertEquals(CuffAdvice.NONE, Cuff.advice(emptyList()))
        assertEquals(CuffAdvice.NONE, Cuff.advice(listOf(r(1, 150, 95), r(2, 150, 95))))
        assertEquals(CuffAdvice.HIGH_AVERAGE, Cuff.advice(listOf(r(1, 134, 78), r(2, 131, 77), r(3, 129, 76))))
        assertEquals(CuffAdvice.VERY_HIGH, Cuff.advice(listOf(r(1, 118, 75), r(9, 182, 90))))
        assertEquals(CuffAdvice.NONE, Cuff.advice(listOf(r(9, 118, 75), r(1, 182, 90))))
        assertFalse(Cuff.isPlausible(80, 90))
        val list = listOf(r(29_000_000, 124, 79), r(5, 121, 78))
        assertEquals(list, Cuff.decode(Cuff.encode(list)))
        assertEquals(emptyList<CuffReading>(), Cuff.decode("x;1,2"))
    }

    @Test fun anyAccentIsReadable() {
        for (bg in listOf(0xFF0E0D0B.toInt(), 0xFFFBF7EE.toInt())) for (hue in 0 until 360 step 5) {
            val c = ColorMath.legible(ColorMath.hsl(hue.toFloat()), bg)
            assertTrue("hue $hue", ColorMath.contrast(c, bg) >= 4.5)
            assertTrue("on $hue", ColorMath.contrast(ColorMath.onColor(c), c) >= 4.5)
        }
    }
}
