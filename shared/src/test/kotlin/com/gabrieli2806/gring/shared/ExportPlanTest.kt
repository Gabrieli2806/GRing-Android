package com.gabrieli2806.gring.shared

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ExportPlanTest {
    private val day = 86_400L
    private val ten = 1_798_000_000L / 3600 * 3600
    /** A pulse every five minutes. */
    private fun pulse(from: Long, to: Long) = (from until to step 300).map { Row(it, doubleArrayOf(60.0)) }

    @Test fun theFirstHourOfASecondSendingIsWhole() {
        val rows = pulse(ten - 5 * day, ten + 2 * day)
        // Sent up to 10:40 two days later, so the window starts at 10:40.
        val h = ExportPlan.hours(rows, ExportPlan.from(ten + 2 * day + 2400, false), ten + 3 * day, 0)
        assertEquals(12, h.getValue(ten).size)
        assertEquals(ten, h.keys.min())
    }

    @Test fun theHourWhereTheReadingStartsStaysOut() {
        val start = ten + 2400
        val h = ExportPlan.hours(pulse(start, ten + day), 0, ten + day, start)
        assertEquals(ten + 3600, h.keys.min())
        assertTrue(h.values.all { it.size == 12 })
    }

    @Test fun sendingWithoutNewDataDoesNotSkipDays() {
        val last = Signals(hr = pulse(ten - day, ten))
        // Five days without a sync, and then a cuff reading goes out.
        val covered = ExportPlan.newest(last, ten + 5 * day)!!
        assertEquals(ten - 300, covered)
        // The next sync brings those five days, and all of them must go.
        val h = ExportPlan.hours(pulse(ten - day, ten + 5 * day), ExportPlan.from(covered, false), ten + 5 * day, 0)
        assertTrue((0 until 5 * 24).all { ten + it * 3600L in h })
    }

    @Test fun aNightThatMovesReplacesItself() {
        val before = ten - 8 * 3600; val night = ten + 600
        // Written before with another start, earlier or later, it falls in what is deleted. The sleep before it does not.
        val from = ExportPlan.clearFrom(night, listOf(before, night + 8 * 3600))
        for (old in listOf(night - 1200, night, night + 1200)) assertTrue("$old", old >= from)
        assertTrue(before < from)
        assertEquals("nothing known before it", night, ExportPlan.clearFrom(night, listOf(night + 8 * 3600)))
    }

    @Test fun aNightCutByTheReadingStaysOut() {
        assertEquals(false, ExportPlan.whole(ten + 60, ten)); assertEquals(true, ExportPlan.whole(ten + 3600, ten))
    }

    @Test fun theFirstTimeEverythingGoes() { assertEquals(0L, ExportPlan.from(0, false)); assertEquals(0L, ExportPlan.from(ten, true)) }
}
