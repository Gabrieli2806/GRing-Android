package com.gabrieli2806.gring.shared

import kotlin.math.sqrt

/**
 * Finds one gesture in the ring's accelerometer, to take photos from far away: a quick shake of the hand, or two
 * knocks of a finger. It needs no setup, and walking or waving slowly is neither.
 */
class AirGesture(private val shake: Boolean) {
    private val times = ArrayDeque<Long>()
    private var clock = 0.0
    private var base: DoubleArray? = null
    private var way: DoubleArray? = null
    private var turns = 0
    private var turnedAt = -9.0
    private var hitAt = -1.0
    private var knockAt = -9.0
    private var noisy = false
    private var restUntil = .5

    /** True when the gesture is complete. After one it rests for two seconds. */
    fun add(x: Int, y: Int, z: Int, ms: Long): Boolean {
        times += ms
        while (times.size > 120 || ms - times.first() > 2000) times.removeFirst()
        val span = (times.last() - times.first()) / 1000.0
        val dt = if (times.size >= 20 && span > .1) (span / (times.size - 1)).coerceIn(.005, .1) else .02
        clock += dt
        val v = doubleArrayOf(x.toDouble(), y.toDouble(), z.toDouble())
        val b = base ?: v.copyOf().also { base = it }
        val one = size(b).coerceAtLeast(1.0)
        val d = DoubleArray(3) { (v[it] - b[it]) / one }
        for (i in 0..2) b[i] += (v[i] - b[i]) * (dt / (.4 + dt))
        val g = size(d)
        if (clock < restUntil) { way = null; turns = 0; hitAt = -1.0; knockAt = -9.0; return false }
        val done = if (shake) shaken(d, g) else knocked(g)
        if (done) restUntil = clock + 2
        return done
    }

    private fun shaken(d: DoubleArray, g: Double): Boolean {
        if (clock - turnedAt > .3) { way = null; turns = 0 }
        if (g < .7) return false
        val w = way
        if (w == null || (0..2).sumOf { w[it] * d[it] } < -.35 * g * size(w)) { way = d; turns++; turnedAt = clock }
        return turns >= 5
    }

    private fun knocked(g: Double): Boolean {
        if (hitAt >= 0) {
            if (g > .3) { if (clock - hitAt > .1) { noisy = true } ; return false }
            val short = !noisy; hitAt = -1.0; noisy = false
            if (!short) { knockAt = -9.0; return false }
            val gap = clock - knockAt; knockAt = clock
            return gap in .12.. .6
        }
        if (g > .55) hitAt = clock
        return false
    }

    private fun size(a: DoubleArray) = sqrt(a[0] * a[0] + a[1] * a[1] + a[2] * a[2])
}
