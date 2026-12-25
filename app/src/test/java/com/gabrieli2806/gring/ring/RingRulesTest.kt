package com.gabrieli2806.gring.ring

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RingRulesTest {
    @Test fun cancellingWhileItConnectsStillHangsUp() = runBlocking {
        val started = CompletableDeferred<Unit>(); val steps = ArrayList<String>()
        val job = launch { hangingUp({ delay(10); steps += "finish" }, { steps += "close" }) { started.complete(Unit); awaitCancellation() } }
        started.await(); job.cancelAndJoin()
        assertEquals(listOf("finish", "close"), steps)
    }

    @Test fun itHangsUpEvenIfTheLastRequestsFail() = runBlocking {
        var closed = 0
        runCatching { hangingUp({ error("no link") }, { closed++ }) { } }
        assertEquals(1, closed)
    }

    @Test fun aChangeWaitsUntilTheRingAnswers() {
        val asked = mapOf("oxygen" to true, "steps" to false)
        assertEquals("answered", emptyMap<String, Boolean>(), stillPending(asked, asked, setOf("oxygen", "steps")))
        assertEquals("one without an answer", mapOf("oxygen" to true), stillPending(asked, asked, setOf("steps")))
        assertEquals("changed meanwhile", mapOf("steps" to true), stillPending(asked + ("steps" to true), asked, setOf("oxygen", "steps")))
        assertEquals("asked for meanwhile", mapOf("pulse" to true), stillPending(asked + ("pulse" to true), asked, setOf("oxygen", "steps", "pulse")))
    }

    @Test fun puttingOxygenBackKeepsWhatThePersonAskedForMeanwhile() {
        val was = mapOf("oxygen" to true)
        assertEquals("put back", emptyMap<String, Boolean>(), stillPending(was, was, setOf("oxygen")))
        assertEquals("turned off meanwhile", mapOf("oxygen" to false), stillPending(mapOf("oxygen" to false), was, setOf("oxygen")))
    }

    @Test fun aRingThatIsAwayIsLookedForLessAndLess() {
        val p = Patience(); var clock = 0L; var tries = 0
        while (clock < 600_000) { tries++; clock += p.after(false) }
        assertTrue("$tries", tries <= 6)
        assertEquals(0, p.after(true)); assertEquals(20_000, p.after(false))
    }

    @Test fun aKeyThatCannotBeOpenedIsNotAMissingKey() {
        assertEquals("none", null, openSealed(null) { error("not asked") })
        assertEquals("abc", openSealed("sealed") { "abc" })
        assertTrue(runCatching { openSealed("sealed") { error("Keystore is busy") } }.exceptionOrNull() is KeyUnreadable)
    }

    @Test fun onlyWhatMayChangeIsTriedAgain() {
        for (p in listOf(RingProblem.NOT_FOUND, RingProblem.NO_ANSWER, RingProblem.LOST, RingProblem.BLUETOOTH_OFF, RingProblem.KEY_UNREADABLE)) assertTrue("$p", worthRetrying(p, 0))
        for (p in listOf(null, RingProblem.KEY, RingProblem.NO_KEY, RingProblem.PERMISSION, RingProblem.BOND, RingProblem.STORAGE)) assertTrue("$p", !worthRetrying(p, 0))
        assertEquals("not for ever", listOf(true, true, true, false), (0..3).map { worthRetrying(RingProblem.LOST, it) })
    }

    @Test fun aLowBatteryIsToldOncePerDischarge() {
        var told = false; val notices = ArrayList<Int>()
        for (p in listOf(40, 16, 15, 12, 17, 14, 3, null, 90, 60, 15, 14)) when (batteryStep(p, told)) {
            BatteryStep.TELL -> { told = true; notices += p!! }
            BatteryStep.FORGET -> told = false
            BatteryStep.NOTHING -> {}
        }
        assertEquals(listOf(15, 15), notices)
    }

    @Test fun theLogDoesNotNameTheRing() {
        assertEquals("NO_ANSWER (subscribe)", RingFailure(RingProblem.NO_ANSWER, "subscribe").logged())
        assertEquals("WRONG_RING", RingFailure(RingProblem.WRONG_RING, "SERIAL1").logged())
        assertEquals("STORAGE", RingFailure(RingProblem.STORAGE, "C:/somewhere").logged())
    }
}
