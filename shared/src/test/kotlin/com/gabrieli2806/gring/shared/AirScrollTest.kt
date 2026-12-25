package com.gabrieli2806.gring.shared

import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

class AirScrollTest {
    private class Hand(steady: Boolean = false, /** How much the ring is turned on the finger. */ private val turned: Double = 0.0) {
        val s = AirScroll().also { it.steady = steady }
        private val r = Random(3); private var i = 0; private var up = 0.0; private var side = 0.0
        val got = ArrayList<Int>()
        /** Moves to an angle in [sec], and records the steps. */
        fun go(up: Double, sec: Double, side: Double = 0.0) = apply {
            val n = (sec * 50).toInt().coerceAtLeast(1); val a = this.up; val b = this.side
            for (k in 1..n) {
                val p = (a + (up - a) * k / n) * PI / 180; val q = (b + (side - b) * k / n) * PI / 180
                val x = sin(p) * cos(q); val y = sin(q); val z = cos(p) * cos(q); val t = turned * PI / 180
                fun g(v: Double) = (v * 1000).toInt() + r.nextInt(-12, 13)
                val w = s.add(g(x * cos(t) - y * sin(t)), g(x * sin(t) + y * cos(t)), g(z), (i++ / 2) * 40L)
                if (w != 0) got += w
            }
            this.up = up; this.side = side
        }
        fun ready() = apply { go(0.0, 1.5).go(35.0, .4).go(35.0, 1.0).go(0.0, .4).go(0.0, 1.0); assertEquals(AirScroll.Step.READY, s.step); assertEquals("setup", emptyList<Int>(), got) }
        fun flick(to: Double, back: Double = 0.0) = go(to, .15).go(back, .2).go(back, .6)
    }

    @Test fun eachTiltIsOneStep() {
        for (turned in listOf(0.0, 70.0, 200.0)) {
            val h = Hand(turned = turned).ready().flick(35.0).flick(30.0).flick(-35.0)
            assertEquals("$turned", listOf(1, 1, -1), h.got)
        }
    }

    @Test fun comingBackPastTheRestIsNotAStep() = assertEquals(listOf(1), Hand().ready().go(40.0, .15).go(-24.0, .2).go(0.0, .15).go(0.0, 1.0).got)

    @Test fun aLongHoldIsOneStepAlsoWhenItComesBack() = assertEquals(listOf(1, 1), Hand().ready().go(35.0, .2).go(35.0, 4.0).go(0.0, .3).go(0.0, 1.5).flick(35.0).got)

    @Test fun showingTheWayForLongIsNotAStep() = assertEquals(listOf(1), Hand().go(0.0, 1.5).go(35.0, .4).go(35.0, 6.0).go(0.0, .4).go(0.0, 1.0).flick(35.0).got)

    @Test fun holdingGoesOnWhenAsked() {
        val h = Hand(steady = true).ready().go(35.0, .2).go(35.0, 3.0).go(0.0, .3).go(0.0, 1.0)
        assertEquals(List(h.got.size) { 1 }, h.got); assertEquals(5, h.got.size)
    }

    @Test fun otherMovementsAreNotSteps() {
        assertEquals("turning the wrist", emptyList<Int>(), Hand().ready().go(0.0, .2, side = 45.0).go(0.0, .3).go(0.0, 1.0).got)
        assertEquals("tremble", emptyList<Int>(), Hand().ready().apply { repeat(20) { go(8.0, .15).go(-8.0, .15) } }.got)
        assertEquals("settling slowly", emptyList<Int>(), Hand().ready().go(12.0, 1.5).go(12.0, 1.0).go(24.0, 1.5).go(24.0, 1.0).got)
    }

    @Test fun itFollowsTheHandToAnotherPosture() = assertEquals(listOf(1, -1), Hand().ready().go(-14.0, 1.0).go(-14.0, 1.0).go(-28.0, 1.0).go(-28.0, 1.0).flick(8.0, -28.0).flick(-60.0, -28.0).got)

    @Test fun aNewConnectionOnlyNeedsAHandAtRest() { val h = Hand().ready(); h.s.resume(); assertEquals(listOf(-1), h.go(0.0, 1.5).flick(-35.0).got) }
}
