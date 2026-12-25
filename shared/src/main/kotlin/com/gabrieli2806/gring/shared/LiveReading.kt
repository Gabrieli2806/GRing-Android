package com.gabrieli2806.gring.shared

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/** A live beat: when it reached the phone and the time since the beat before. */
data class Beat(val atMs: Long, val ibiMs: Int)

/** What a minute or two of sitting still says. HRV and breathing are empty when the beats are too few or too uneven. */
data class LiveReading(val bpm: Int, val hrvMs: Int?, val breathsPerMin: Double?) {
    companion object {
        private const val MIN_PAIRS = 40
        private const val RATE = 4.0

        fun of(beats: List<Beat>): LiveReading? {
            val b = beats.filter { it.ibiMs in 300..2000 }
            if (b.size < 10) return null
            val typical = b.map { it.ibiMs }.sorted()[b.size / 2]
            // The ring leaves out the beats it is not sure of, so neighbours in the list may not be neighbours in time.
            fun next(i: Int) = b[i].atMs - b[i - 1].atMs < b[i].ibiMs * 1.6 + 200
            fun sound(i: Int) = abs(b[i].ibiMs - typical) < typical * .3
            val steps = (1 until b.size).filter { next(it) && sound(it) && sound(it - 1) }.map { (b[it].ibiMs - b[it - 1].ibiMs).toDouble() }.filter { abs(it) < typical * .2 }
            val hrv = if (steps.size >= MIN_PAIRS && steps.size >= (b.size - 1) * .6) sqrt(steps.sumOf { it * it } / steps.size).roundToInt() else null
            var t = 0.0
            val line = ArrayList<Pair<Double, Double>>()
            for (i in b.indices) {
                if (i > 0) t += if (next(i)) b[i].ibiMs / 1000.0 else (b[i].atMs - b[i - 1].atMs) / 1000.0
                if (sound(i)) line += t to b[i].ibiMs.toDouble()
            }
            return LiveReading((60_000.0 / typical).roundToInt(), hrv, breathing(line))
        }

        /** The pulse quickens on breathing in and slows on breathing out. Null unless one rhythm clearly leads. */
        private fun breathing(line: List<Pair<Double, Double>>): Double? {
            if (line.size < 45) return null
            val span = line.last().first - line.first().first
            if (span < 60 || line.zipWithNext().any { (a, b) -> b.first - a.first > 8 }) return null
            var k = 0
            val x = DoubleArray((span * RATE).toInt()) { i ->
                val at = line.first().first + i / RATE
                while (k < line.size - 2 && line[k + 1].first < at) k++
                val (a, b) = line[k] to line[k + 1]
                a.second + (b.second - a.second) * ((at - a.first) / (b.first - a.first)).coerceIn(0.0, 1.0)
            }
            val half = (6 * RATE).toInt()
            val flat = DoubleArray(x.size) { i -> val from = (i - half).coerceAtLeast(0); val to = (i + half).coerceAtMost(x.size - 1); var s = 0.0; for (j in from..to) s += x[j]; (x[i] - s / (to - from + 1)) * (.5 - .5 * cos(2 * PI * i / (x.size - 1))) }
            val step = .005
            val freqs = generateSequence(.08) { it + step }.takeWhile { it <= .5 }.toList()
            val power = freqs.map { f -> var re = 0.0; var im = 0.0; for (i in flat.indices) { val w = 2 * PI * f * i / RATE; re += flat[i] * cos(w); im += flat[i] * sin(w) }; re * re + im * im }
            val total = power.sum()
            val top = power.indices.maxByOrNull { power[it] } ?: return null
            // Slower than 8 a minute it cannot be told from the slow waves of blood pressure.
            if (total <= 0 || freqs[top] < .13 || freqs[top] > .48) return null
            val near = power.indices.filter { abs(freqs[it] - freqs[top]) <= .03 }.sumOf { power[it] }
            return if (near / total >= .45) freqs[top] * 60 else null
        }
    }
}
