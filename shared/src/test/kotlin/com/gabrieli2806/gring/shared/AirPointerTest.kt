package com.gabrieli2806.gring.shared

import com.gabrieli2806.gring.shared.AirPointer.Step
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

class AirPointerTest {
    /** A hand with the ring turned [turn] radians on the finger. 1 g is 1000; readings come in pairs, 50 a second. */
    private class Hand(val turn: Double, val sign: Int = 1) {
        val p = AirPointer(); var n = 0; val r = Random(3); var taps = ArrayList<Int>()
        fun put(rightDeg: Double, downDeg: Double, extra: Double = 0.0) {
            val a = Math.toRadians(rightDeg); val b = Math.toRadians(downDeg)
            // Gravity seen from the hand, then from the ring.
            val hx = -sin(a); val hy = sin(b) * cos(a); val hz = cos(a) * cos(b) + extra
            val x = hx * cos(turn) + hz * sin(turn); val z = -hx * sin(turn) + hz * cos(turn)
            fun q(v: Double) = sign * (v * 1000).toInt() + r.nextInt(-12, 13)
            p.add(q(x), q(hy), q(z), (n / 2) * 40L).also { if (it > 0) taps += it }
            n++
        }
        fun hold(right: Double, down: Double, seconds: Double) = repeat((seconds * 50).toInt()) { put(right, down) }
        /** A quick swing, a fifth of a second long, and then a hold. */
        fun swing(a: Pair<Double, Double>, b: Pair<Double, Double>) { for (i in 1..10) put(a.first + (b.first - a.first) * i / 10, a.second + (b.second - a.second) * i / 10); hold(b.first, b.second, .5) }
        fun setUp() { hold(0.0, 0.0, 1.5); assertEquals(Step.RIGHT, p.step); hold(30.0, 0.0, 1.0); assertEquals(Step.DOWN, p.step); hold(0.0, 30.0, 1.5); assertEquals(Step.READY, p.step); hold(0.0, 0.0, 1.0) }
    }

    @Test fun pointsTheSameWayHoweverTheRingSits() {
        for (turn in listOf(0.0, 1.0, 2.5, 4.0)) for (sign in listOf(1, -1)) Hand(turn, sign).run {
            setUp()
            assertEquals(50.0, p.rate.toDouble(), 3.0)
            assertTrue("${p.push}", p.push.first == 0f && p.push.second == 0f)
            swing(0.0 to 0.0, 25.0 to 0.0); assertTrue("$turn right ${p.push}", p.push.first > .3f && kotlin.math.abs(p.push.second) < .15f)
            swing(25.0 to 0.0, -25.0 to 0.0); assertTrue("$turn left ${p.push}", p.push.first < -.3f)
            swing(-25.0 to 0.0, 0.0 to 25.0); assertTrue("$turn down ${p.push}", p.push.second > .3f && kotlin.math.abs(p.push.first) < .15f)
            swing(0.0 to 25.0, 0.0 to -25.0); assertTrue("$turn up ${p.push}", p.push.second < -.3f)
            assertTrue("no taps from moving: $taps", taps.isEmpty())
        }
    }

    @Test fun knocksClickAndSwingsDoNot() = Hand(1.0).run {
        setUp()
        put(0.0, 0.0, 1.8); hold(0.0, 0.0, 1.0)
        assertEquals(listOf(1), taps); assertTrue("${p.push}", p.push.first == 0f && p.push.second == 0f)
        put(0.0, 0.0, 1.8); put(0.0, 0.0, -.9); hold(0.0, 0.0, .24); put(0.0, 0.0, 1.8); hold(0.0, 0.0, 1.0)
        assertEquals(listOf(1, 1, 2), taps)
        repeat(20) { put(0.0, 0.0, 1.0) }; hold(0.0, 0.0, 1.0)
        assertEquals("a long swing is not a knock", 3, taps.size)
    }

    @Test fun followsTheHandAtOnceAndRestsWithIt() = Hand(1.0).run {
        setUp(); p.take()
        // 12 degrees in a fifth of a second. A tenth later it must be nearly there.
        for (i in 1..10) put(i * 1.2, 0.0)
        hold(12.0, 0.0, .1)
        assertTrue("${p.aim}", p.aim.first > 9.5)
        hold(12.0, 0.0, 1.0)
        val quick = p.take(); assertTrue("$quick", quick.first in 9.0..13.0 && kotlin.math.abs(quick.second) < 1)
        hold(12.0, 0.0, 2.0)
        val rest = p.take(); assertTrue("trembles $rest", kotlin.math.hypot(rest.first, rest.second) < .3)
        // The same way back but slowly, to aim: it goes about a third.
        for (i in 1..150) put(12 - i * .08, 0.0)
        val slow = p.take(); assertTrue("$slow", slow.first in -7.0..-3.0)
    }

    @Test fun farFromRestItGoesOnByItself() = Hand(1.0).run {
        setUp(); swing(0.0 to 0.0, 30.0 to 0.0); p.take()
        hold(30.0, 0.0, 1.0); assertTrue(p.take().first > 20)
        swing(30.0 to 0.0, 0.0 to 0.0); p.take(); hold(0.0, 0.0, 1.0); assertTrue(kotlin.math.abs(p.take().first) < .3)
    }

    @Test fun aKnockGivesBackWhatTheFingerMoved() = Hand(1.0).run {
        setUp(); hold(0.0, 5.0, 1.0); p.take()
        for (i in 1..5) put(0.0, 5 - i * .6)
        put(0.0, 2.0, 1.8); put(0.0, 4.0, -.8); hold(0.0, 7.0, 1.0)
        assertEquals(listOf(1), taps)
        val t = p.take(); assertTrue("$t", kotlin.math.hypot(t.first, t.second) < .8)
    }

    @Test fun aKnockDoesNotMoveIt() = Hand(1.0).run {
        setUp(); hold(10.0, 5.0, 1.0)
        val a = p.aim; put(10.0, 5.0, 2.0); put(10.0, 5.0, -.8); hold(10.0, 5.0, .4)
        assertEquals(listOf(1), taps)
        assertEquals(a.first, p.aim.first, 1.0); assertEquals(a.second, p.aim.second, 1.0)
    }

    @Test fun theNextTimeItOnlyNeedsRest() = Hand(1.0).run {
        setUp(); p.resume(); hold(5.0, 0.0, 1.5)
        assertEquals(Step.READY, p.step)
        hold(25.0, 0.0, .6); assertTrue(p.push.first > .3f)
        p.forget(); hold(0.0, 0.0, 1.5); assertEquals(Step.RIGHT, p.step)
    }

    @Test fun centreMakesThisTheRest() = Hand(.5).run {
        setUp()
        hold(15.0, 10.0, 1.0); assertTrue(p.push.first > .05f)
        p.centre(); hold(15.0, 10.0, .5); assertTrue("${p.push}", p.push.first == 0f && p.push.second == 0f)
        hold(40.0, 10.0, .6); assertTrue(p.push.first > .3f)
    }
}
