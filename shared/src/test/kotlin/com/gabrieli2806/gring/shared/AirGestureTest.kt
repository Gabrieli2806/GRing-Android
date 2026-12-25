package com.gabrieli2806.gring.shared

import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random

class AirGestureTest {
    /** Counts the gestures in [seconds] of a hand whose extra pull at a time is [pull], in g. */
    private fun count(shake: Boolean, seconds: Double, pull: (Double) -> Double): Int {
        val g = AirGesture(shake); val r = Random(5)
        return (0 until (seconds * 50).toInt()).count { i -> g.add((pull(i / 50.0) * 1000).toInt() + r.nextInt(-15, 16), r.nextInt(-15, 16), 1000 + r.nextInt(-15, 16), (i / 2) * 40L) }
    }
    private fun wave(hz: Double, size: Double, from: Double, to: Double): (Double) -> Double = { t -> if (t in from..to) size * sin(2 * PI * hz * t) else 0.0 }
    private fun knocks(vararg at: Double): (Double) -> Double = { t -> if (at.any { t >= it && t < it + .02 }) 1.5 else 0.0 }

    @Test fun aShakeIsOneGesture() {
        assertEquals(1, count(true, 6.0, wave(4.0, 1.5, 2.0, 3.2)))
        assertEquals("walking", 0, count(true, 20.0, wave(1.8, .5, 1.0, 19.0)))
        assertEquals("one jerk", 0, count(true, 6.0, wave(3.0, 1.5, 2.0, 2.33)))
        assertEquals("knocks", 0, count(true, 6.0, knocks(2.0, 2.3)))
    }

    @Test fun twoKnocksAreOneGesture() {
        assertEquals(1, count(false, 6.0, knocks(2.0, 2.3)))
        assertEquals("only one", 0, count(false, 6.0, knocks(2.0)))
        assertEquals("too far apart", 0, count(false, 6.0, knocks(2.0, 3.5)))
        assertEquals("walking", 0, count(false, 20.0, wave(1.8, .5, 1.0, 19.0)))
        assertEquals("a shake", 0, count(false, 6.0, wave(3.0, 1.5, 2.0, 3.2)))
    }
}
