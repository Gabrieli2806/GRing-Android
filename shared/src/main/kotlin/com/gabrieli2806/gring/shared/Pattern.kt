package com.gabrieli2806.gring.shared

import java.time.LocalDate
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Experimental: whether the shape of the pulse at night has moved away from the person's own baseline.
 * It is not a blood pressure and has not been validated; a change only means "measure with a cuff".
 */
data class Pattern(
    val state: State,
    /** Nights with usable recordings, up to [NEEDED]. */
    val nights: Int,
    /** How far each of the last nights is from the baseline, in robust standard deviations. */
    val recent: List<Pair<LocalDate, Double>> = emptyList(),
) {
    enum class State { LEARNING, STEADY, CHANGED }

    companion object {
        const val NEEDED = 30
        private const val RECENT = 5
        private const val LIMIT = 2.0
        private const val AGREEING = 4
        val NONE = Pattern(State.LEARNING, 0)

        fun of(pulse: List<Row>, nights: List<Pair<LocalDate, LongRange>>): Pattern {
            val features = nights.mapNotNull { (date, bed) -> night(pulse.between(bed.first, bed.last))?.let { date to it } }
            if (features.size < NEEDED) return Pattern(State.LEARNING, features.size)
            val base = features.dropLast(RECENT)
            val scores = features.takeLast(RECENT).map { (date, f) ->
                date to f.indices.map { k ->
                    val values = base.map { it.second[k] }
                    val mid = values.median()!!
                    // The floor keeps a very even baseline from turning a tiny change into a large one.
                    val spread = max(1.4826 * values.map { abs(it - mid) }.median()!!, abs(mid) * 0.03)
                    if (spread == 0.0) 0.0 else (f[k] - mid) / spread
                }.average()
            }
            return Pattern(if (scores.count { it.second > LIMIT } >= AGREEING) State.CHANGED else State.STEADY, NEEDED, scores)
        }

        /** Rise time, width, area and late wave of one night. Times are put on the same footing for every pulse rate. */
        private fun night(rows: List<Row>): DoubleArray? {
            if (rows.size < 3) return null
            fun mid(f: (Row) -> Double) = rows.map(f).median()!!
            fun beat(r: Row) = sqrt(60 / r[4])
            return doubleArrayOf(mid { it[0] / beat(it) }, mid { it[1] / beat(it) }, mid { it[2] }, mid { it[3] })
        }
    }
}
