package com.gabrieli2806.gring.shared

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.sign

/**
 * Turns a tilt of the hand up or down into one step of a feed. The hand comes back after each tilt, and that is not a
 * step the other way. The ring turns on the finger, so the person first shows which way is up. After that the resting
 * place follows the hand, so it works sitting or lying down.
 */
class AirScroll {
    enum class Step { REST, UP, READY }

    @Volatile var step = Step.REST; private set
    /** Keeps giving steps while the hand stays tilted. */
    @Volatile var steady = false

    private val times = ArrayDeque<Long>()
    private val recent = ArrayDeque<V>()
    private var clock = 0.0
    private var slow: V? = null
    private var base = V(0.0, 0.0, 1.0)
    /** The hand turns around this when it goes up. */
    private var axis: V? = null
    /** The way of the tilt that has not come back yet, or 0. */
    private var out = 0
    private var since = 0.0
    private var given = 0.0
    /** This tilt is not a step: the person is showing the way, or [returning] from a long hold. */
    private var silent = false
    private var returning = false
    private var over = 0.0
    private var cameBack = -9.0
    private var cameFrom = 0
    /** After a long hold the hand rests there. Coming back from it, this way, is not a step. */
    private var home = 0
    private var homeUntil = 0.0

    /** Takes a reading. Returns 1 for a tilt up, -1 for one down and 0 for none. */
    @Synchronized fun add(x: Int, y: Int, z: Int, ms: Long): Int {
        val v = V(x.toDouble(), y.toDouble(), z.toDouble())
        times += ms
        while (times.size > 120 || ms - times.first() > 2000) times.removeFirst()
        val span = (times.last() - times.first()) / 1000.0
        val dt = if (times.size >= 20 && span > .1) (span / (times.size - 1)).coerceIn(.005, .1) else .02
        clock += dt
        val s = (slow ?: v).let { it + (v - it) * (dt / (SMOOTH + dt)) }
        slow = s
        val up = s.unit
        recent += up
        while (recent.size > (.4 / dt).toInt().coerceAtLeast(4)) recent.removeFirst()
        val still = recent.size >= (.35 / dt).toInt().coerceAtLeast(4) && recent.all { (it - up).size < .06 }
        when (step) {
            Step.REST -> if (still && clock > .8) { base = up; settle(); step = if (axis == null) Step.UP else Step.READY }
            Step.UP -> if (still && up.off(base).size > SHOW) { axis = (base cross up).unit; settle(); out = 1; silent = true; step = Step.READY }
            Step.READY -> return look(up, still, dt)
        }
        return 0
    }

    private fun look(up: V, still: Boolean, dt: Double): Int {
        val a = axis ?: return 0
        val now = up.off(a); val from = base.off(a)
        // Gravity along the axis says nothing about up and down: the hand is on its side.
        if (now.size < .35 || from.size < .35) { over = 0.0; if (still) { base = up; out = 0 }; return 0 }
        val angle = atan2((from cross now) dot a, from dot now) * 180 / PI
        if (out != 0) {
            if (angle * out < TILT * .45) { cameFrom = out; cameBack = clock; out = 0; silent = false; returning = false; over = 0.0; return 0 }
            // Back home from a long hold: this is the resting place again.
            if (silent && returning) { if (still && clock - since > .3) { base = up; out = 0; silent = false; returning = false }; return 0 }
            if (steady && !silent && clock - since < 10) { if (clock - given > AGAIN) { given = clock; return out }; return 0 }
            if (still && clock - since > 2.5) { home = -out; homeUntil = clock + 10; base = up; out = 0; silent = false }
            return 0
        }
        val side = abs(asin((up dot a).coerceIn(-1.0, 1.0)) - asin((base dot a).coerceIn(-1.0, 1.0))) * 180 / PI
        val way = angle.sign.toInt()
        // A quick return goes a little past the resting place.
        val rebound = way == -cameFrom && clock - cameBack < .5
        if (abs(angle) > TILT && side < abs(angle) * .8 && !rebound) {
            over += dt
            if (over < .05) return 0
            over = 0.0; out = way; since = clock; given = clock
            silent = way == home && clock < homeUntil; returning = silent
            home = 0
            return if (silent) 0 else way
        }
        over = 0.0
        if (still) base = up else if (abs(angle) < TILT * .6) base = (base + (up - base) * (dt / (3 + dt))).unit
        return 0
    }

    private fun settle() { out = 0; silent = false; returning = false; over = 0.0; home = 0; cameFrom = 0; since = clock }

    /** For a new connection: keeps which way is up and asks only for a hand at rest. */
    @Synchronized fun resume() { times.clear(); recent.clear(); clock = 0.0; slow = null; cameBack = -9.0; settle(); step = Step.REST }

    /** Asks for everything again. */
    @Synchronized fun forget() { axis = null; resume() }

    private companion object {
        const val SMOOTH = .04
        /** Sine of the tilt that counts as showing the way: 17 degrees. */
        const val SHOW = .29
        /** Degrees that count as a step. */
        const val TILT = 18.0
        /** Seconds between steps while the hand stays tilted. */
        const val AGAIN = .7
    }
}
