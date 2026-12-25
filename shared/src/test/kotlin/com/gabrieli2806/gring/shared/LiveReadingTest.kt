package com.gabrieli2806.gring.shared

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random

class LiveReadingTest {
    /** Two minutes at 60 bpm that sway with the breath; [drop] leaves out one beat of every so many. */
    private fun beats(breaths: Double, sway: Double, noise: Int = 6, drop: Int = 0, seconds: Int = 120): List<Beat> {
        val r = Random(7); var t = 0.0; val out = ArrayList<Beat>(); var n = 0
        while (t < seconds) {
            val ibi = 1000 + sway * sin(2 * PI * breaths / 60 * t) + r.nextInt(-noise, noise + 1)
            t += ibi / 1000
            if (drop == 0 || ++n % drop != 0) out += Beat((t * 1000).toLong() + r.nextInt(40), ibi.toInt())
        }
        return out
    }

    @Test fun findsPulseHrvAndBreathing() {
        for (rate in listOf(10.0, 15.0, 20.0)) {
            val l = LiveReading.of(beats(rate, 40.0))!!
            assertEquals(60.0, l.bpm.toDouble(), 1.0)
            assertEquals(rate, l.breathsPerMin!!, 1.0)
        }
        // A sway of 40 ms at 15 a minute changes from beat to beat by 40 * 2 sin(pi/4) / sqrt 2 = 40 ms.
        assertEquals(40.0, LiveReading.of(beats(15.0, 40.0))!!.hrvMs!!.toDouble(), 4.0)
    }

    @Test fun missingBeatsDoNotCountAsJumps() {
        val l = LiveReading.of(beats(15.0, 40.0, drop = 9))!!
        assertEquals(40.0, l.hrvMs!!.toDouble(), 5.0)
        assertEquals(15.0, l.breathsPerMin!!, 1.0)
    }

    @Test fun saysNothingWhenItCannotKnow() {
        assertNull(LiveReading.of(beats(15.0, 40.0, seconds = 6)))
        val short = LiveReading.of(beats(15.0, 40.0, seconds = 25))!!
        assertNull(short.hrvMs); assertNull(short.breathsPerMin)
        assertNull("only noise", LiveReading.of(beats(15.0, 0.0, noise = 40))!!.breathsPerMin)
        assertNull("too slow to tell", LiveReading.of(beats(6.0, 40.0))!!.breathsPerMin)
    }
}
