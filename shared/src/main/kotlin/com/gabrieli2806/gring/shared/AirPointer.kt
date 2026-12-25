package com.gabrieli2806.gring.shared

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

internal class V(val x: Double, val y: Double, val z: Double) {
    operator fun plus(o: V) = V(x + o.x, y + o.y, z + o.z)
    operator fun minus(o: V) = V(x - o.x, y - o.y, z - o.z)
    operator fun times(k: Double) = V(x * k, y * k, z * k)
    infix fun dot(o: V) = x * o.x + y * o.y + z * o.z
    infix fun cross(o: V) = V(y * o.z - z * o.y, z * o.x - x * o.z, x * o.y - y * o.x)
    val size get() = sqrt(this dot this)
    val unit get() = this * (1 / size.coerceAtLeast(1e-9))
    /** What is left of this after taking out its part along [axis], which is a unit. */
    fun off(axis: V) = this - axis * (this dot axis)
}

/**
 * Turns the ring's accelerometer into a pointer, and knocks into clicks. The pointer can go where the hand
 * points ([take]) or be pushed by the tilt, like a joystick ([push]).
 * The ring turns on the finger, so the person first shows what flat, right and down are.
 */
class AirPointer {
    enum class Step { REST, RIGHT, DOWN, READY }

    @Volatile var step = Step.REST; private set
    /** The push, from -1 to 1 each way. Right and down are positive. */
    @Volatile var push = 0f to 0f; private set
    /** Tilt to the right and down, in degrees. It holds still during a knock. */
    @Volatile var aim = 0.0 to 0.0; private set
    /** The directions are known from before, so only the resting place is missing. */
    @Volatile var known = false; private set
    /** Readings per second. */
    @Volatile var rate = 0; private set

    private val times = ArrayDeque<Long>()
    private val recent = ArrayDeque<V>()
    /** Seconds since the start, counted in readings: they come in bunches. */
    private var clock = 0.0
    private var one = 0.0
    private var slow: V? = null
    private lateinit var rest: V
    private lateinit var right: V
    private lateinit var down: V
    /** False until the hand comes back to rest after the setup. */
    private var armed = false
    private var hitAt = -1.0
    private var lastTap = -9.0
    private var busyUntil = 0.0
    /** The last tap can still become a double one. */
    private var again = false
    private val across = Steady()
    private val along = Steady()
    private var travel = 0.0 to 0.0
    private val last = ArrayDeque<Triple<Double, Double, Double>>()
    private var held = false

    /** Takes a reading. Returns how many taps have come together: 0 for none, 1, or 2 for the second of a double tap. */
    @Synchronized fun add(x: Int, y: Int, z: Int, ms: Long): Int {
        val v = V(x.toDouble(), y.toDouble(), z.toDouble())
        times += ms
        while (times.size > 120 || ms - times.first() > 2000) times.removeFirst()
        val span = (times.last() - times.first()) / 1000.0
        val dt = if (times.size >= 20 && span > .1) (span / (times.size - 1)).coerceIn(.005, .1) else .02
        if (times.size >= 20) rate = (1 / dt).roundToInt()
        clock += dt
        val before = slow ?: v
        if (one == 0.0) one = v.size
        // A knock must not drag the pointer, so one reading can only pull so much.
        val jump = v - before
        val hard = jump.size / one.coerceAtLeast(1.0)
        slow = before + jump * (dt / (SMOOTH + dt) * if (hard > .3) .3 / hard else 1.0)
        recent += slow!!
        while (recent.size > (.4 / dt).toInt().coerceAtLeast(4)) recent.removeFirst()
        val still = recent.size >= (.35 / dt).toInt().coerceAtLeast(4) && recent.all { (it - recent.last()).size < one * .05 }
        val up = slow!!.unit
        when (step) {
            Step.REST -> if (still && clock > .8) {
                one = slow!!.size; rest = up
                // The ring may have turned on the finger since. Then the old directions are of no use.
                if (known && abs(right dot rest) < .5 && abs(down dot rest) < .5) { step = Step.READY; centre() } else { known = false; step = Step.RIGHT }
            }
            Step.RIGHT -> { val t = up.off(rest); if (still && t.size > SHOW) { right = t.unit; step = Step.DOWN } }
            Step.DOWN -> { val t = up.off(rest).off(right); if (still && t.size > SHOW) { down = t.unit; armed = false; known = true; settle(); step = Step.READY } }
            Step.READY -> return move(up, hard, dt)
        }
        return 0
    }

    private fun move(up: V, hard: Double, dt: Double): Int {
        var taps = 0
        if (hitAt >= 0) {
            // A knock is over at once; a swing of the hand is not.
            if (hard < KNOCK * .4) {
                if (clock - hitAt < .12) { taps = if (again && clock - lastTap < .5) 2 else 1; giveBack(); lastTap = clock; again = taps == 1; busyUntil = clock + .12 }
                hitAt = -1.0
            }
        } else if (hard > KNOCK && clock > busyUntil && hypot(across.speed, along.speed) < SWING) hitAt = clock
        fun angle(axis: V) = asin((up dot axis).coerceIn(-1.0, 1.0)) * 180 / PI
        val knocking = hitAt >= 0 || clock - lastTap < .2
        val rawX = angle(right); val rawY = angle(down)
        if (!armed && hypot(rawX, rawY) < DEAD * 1.5) { armed = true; settle() }
        if (armed && !knocking) {
            // The hand is somewhere else after a knock. That is not a movement of the pointer.
            if (held) { across.reset(); along.reset() }
            val (ax, ay) = aim
            aim = across.next(rawX, dt) to along.next(rawY, dt)
            if (!held) go(aim.first - ax, aim.second - ay, dt)
        }
        held = knocking
        val (x, y) = aim; val far = hypot(x, y)
        val k = if (!armed || knocking || far < DEAD) 0.0 else ((far - DEAD) / (FULL - DEAD)).coerceAtMost(1.0).pow(1.5) / far
        push = (x * k).toFloat() to (y * k).toFloat()
        return taps
    }

    /** The hand as it is now becomes the resting place. */
    @Synchronized fun centre() {
        if (step != Step.READY) return
        rest = slow!!.unit
        right = right.off(rest).unit
        down = down.off(rest).off(right).unit
        armed = true; settle()
    }

    private fun settle() { across.reset(); along.reset(); aim = 0.0 to 0.0; travel = 0.0 to 0.0; last.clear(); held = false; push = 0f to 0f }

    /** For a new connection: keeps the directions and asks only for the resting place. */
    @Synchronized fun resume() { times.clear(); recent.clear(); clock = 0.0; slow = null; hitAt = -1.0; lastTap = -9.0; busyUntil = 0.0; rate = 0; step = Step.REST; settle() }

    /** Asks for everything again. */
    @Synchronized fun forget() { known = false; resume() }

    /** How far the pointer should go since the last call, in degrees of hand. */
    @Synchronized fun take(): Pair<Double, Double> = travel.also { travel = 0.0 to 0.0 }

    /**
     * Slow movements count for less, to aim well. Far from rest the pointer also goes on by itself, so the hand
     * never has to turn more than is comfortable.
     */
    private fun go(dx: Double, dy: Double, dt: Double) {
        val gain = .3 + .7 * ((hypot(across.speed, along.speed) - 4) / 36).coerceIn(0.0, 1.0)
        val (x, y) = aim; val far = hypot(x, y)
        val on = if (far > REACH) ((far - REACH) / 14).coerceAtMost(1.0) * 45 * dt / far else 0.0
        val mx = dx * gain + x * on; val my = dy * gain + y * on
        travel = travel.first + mx to travel.second + my
        last += Triple(clock, mx, my)
        while (clock - last.first().first > .5) last.removeFirst()
    }

    /** Lifting a finger to knock already moves the hand. Gives back that last bit, so the click lands where the person aimed. */
    private fun giveBack() {
        val bit = last.filter { it.first > hitAt - .12 }
        val x = bit.sumOf { it.second }; val y = bit.sumOf { it.third }
        if (hypot(x, y) < 4) travel = travel.first - x to travel.second - y
        last.clear()
    }

    /** Smooths a lot when the hand rests, to hide its tremble, and hardly at all when it moves, to add no delay. */
    private class Steady {
        private var value = 0.0; var speed = 0.0; private set
        private var fresh = true
        private fun part(hz: Double, dt: Double) = dt / (dt + 1 / (2 * PI * hz))
        fun reset() { fresh = true; speed = 0.0 }
        fun next(v: Double, dt: Double): Double {
            if (fresh) { fresh = false; value = v; return v }
            speed += part(4.0, dt) * ((v - value) / dt - speed)
            value += part(1.2 + .12 * abs(speed), dt) * (v - value)
            return value
        }
    }

    private companion object {
        const val SMOOTH = .03
        /** Sine of the tilt that counts as showing a direction: 17 degrees. */
        const val SHOW = .29
        /** Degrees from rest where it starts to go on by itself. */
        const val REACH = 20.0
        const val DEAD = 4.0
        const val FULL = 24.0
        /** In g. */
        const val KNOCK = .55
        /** Degrees per second. A hand that moves faster is not knocking. */
        const val SWING = 120.0
    }
}
