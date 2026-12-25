package com.gabrieli2806.gring.shared

/** Which data go to Health Connect. A record is written again whole or not at all, because the new one replaces the old. */
object ExportPlan {
    private const val HOUR = 3600L

    /**
     * Where to start. [covered] is the time of the newest data already sent, not of the sending: with nothing new
     * from the ring it stays, so that the days that come later still go out. Two days back, because a later sync
     * can complete a night. 0 is everything.
     */
    fun from(covered: Long, everything: Boolean): Long = if (everything || covered == 0L) 0 else covered - 2 * 86_400

    /** The newest data there is, never later than [now]. Null when there is none. */
    fun newest(x: Signals, now: Long): Long? = listOf(x.hr, x.hrv, x.temp, x.spo2, x.sleep, x.met, x.steps).mapNotNull { it.lastOrNull()?.at }.maxOrNull()?.coerceAtMost(now)

    /** Rows by whole hours: the one of [from] comes complete. The one where the reading of the database starts, at [readFrom], does not, so it stays out. */
    fun hours(rows: List<Row>, from: Long, to: Long, readFrom: Long): Map<Long, List<Row>> =
        rows.between(maxOf(from / HOUR * HOUR, (readFrom + HOUR - 1) / HOUR * HOUR), to).groupBy { it.at / HOUR * HOUR }

    /** Whether a sleep or a workout is complete. One that starts where the reading of the database does is only its end. */
    fun whole(start: Long, readFrom: Long): Boolean = start >= readFrom + HOUR

    /**
     * From where to delete GRing's own sleeps before writing the one of [start]: the end of the sleep before it, among
     * [ends]. The start can move both ways, when the ring finishes looking at the night or its clock is set again.
     */
    fun clearFrom(start: Long, ends: List<Long>): Long = ends.filter { it < start }.maxOrNull()?.plus(1) ?: start
}
