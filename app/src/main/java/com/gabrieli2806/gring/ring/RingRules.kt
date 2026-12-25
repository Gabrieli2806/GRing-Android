package com.gabrieli2806.gring.ring

import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/**
 * Runs [work] and always hangs up. A cancelled coroutine cannot wait for anything, so without [NonCancellable] the
 * first wait in the cleaning would skip the rest, and the ring, which has a single link, would stay taken.
 */
internal suspend fun <T> hangingUp(finish: suspend () -> Unit, close: () -> Unit, work: suspend () -> T): T =
    try { work() } finally { withContext(NonCancellable) { try { finish() } finally { close() } } }

/**
 * The changes that still wait for the ring: those it did not answer about in [read], and those that the person
 * changed again after they were [asked]. One that the ring answered and refused does not come back.
 */
internal fun <K> stillPending(now: Map<K, Boolean>, asked: Map<K, Boolean>, read: Set<K>): Map<K, Boolean> = now.filter { (k, on) -> k !in read || asked[k] != on }

/** The log's words for a failure. The details of some come from outside GRing or name the ring, so they stay out. */
internal fun RingFailure.logged(): String = if (detail.isEmpty() || problem == RingProblem.WRONG_RING || problem == RingProblem.STORAGE) problem.name else "$problem ($detail)"

/**
 * Whether a sync in the background should be tried again soon, after [tries] in a row. Not when the answer would be the
 * same, and not for ever: the ring keeps its data, and the next period comes anyway. No [problem] means that the person
 * stopped it or that something else was using the ring.
 */
internal fun worthRetrying(problem: RingProblem?, tries: Int): Boolean = tries < 3 && problem in setOf(RingProblem.NOT_FOUND, RingProblem.NO_ANSWER, RingProblem.LOST, RingProblem.BLUETOOTH_OFF, RingProblem.KEY_UNREADABLE, RingProblem.OTHER)

internal enum class BatteryStep { NOTHING, TELL, FORGET }

/** One notice each time the battery runs low. Only a real charge makes way for the next one, not a reading that moves up a little. */
internal fun batteryStep(percent: Int?, told: Boolean): BatteryStep = when {
    percent == null -> BatteryStep.NOTHING
    told && percent >= 30 -> BatteryStep.FORGET
    !told && percent <= 15 -> BatteryStep.TELL
    else -> BatteryStep.NOTHING
}

/** Looking for a ring that is not there costs battery, so each failure in a row waits longer. */
internal class Patience {
    private var failures = 0
    /** How long to wait after a try, in milliseconds. */
    fun after(worked: Boolean): Long = if (worked) { failures = 0; 0 } else WAITS[failures++.coerceAtMost(WAITS.lastIndex)]
    private companion object { val WAITS = longArrayOf(20_000, 60_000, 120_000, 300_000) }
}
