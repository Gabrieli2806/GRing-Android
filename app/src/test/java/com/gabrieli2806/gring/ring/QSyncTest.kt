package com.gabrieli2806.gring.ring

import com.gabrieli2806.gring.shared.Feature
import com.gabrieli2806.gring.shared.QRing
import com.gabrieli2806.gring.shared.Row
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset

/** A ring made of answers, to try the conversation without Bluetooth. */
private class FakeRing(val blocks: Boolean = true) {
    val zone: ZoneId = ZoneId.of("America/Chicago"); val day: LocalDate = LocalDate.of(2026, 12, 25)
    val now: Instant = day.atTime(12, 5).atZone(zone).toInstant()
    var pulse = intArrayOf(2, 60, 5, 7, 8, 9); var stress = 0; var deaf = false; var quietDays = false; val heard = ArrayList<Int>()
    /** Settings it says yes to and does not keep. */
    var stubborn = false
    val talk: QTalk = QTalk({ blocks }) { data, block -> if (block) long(data) else short(data); true }
    val sync = QSync(talk, zone) { now }

    private fun say(op: Int, vararg b: Int) = talk.onFrame(QRing.frame(op, *b))
    private fun refuse(op: Int) = talk.onFrame(QRing.frame(op or 0x80, 0xEE))

    private fun short(f: ByteArray) {
        if (deaf) return
        val op = QRing.op(f); val a = f.map { it.toInt() and 0xff }; heard += op
        // It pushes news whenever it wants.
        say(0x73, 0x0C, 80, 0)
        when (op) {
            QRing.TIME -> say(op, 1, 0, 0, 2, 0, 0, 0, 0, 1, 0, 0x20, 0, 0, 0x30)
            QRing.ABILITIES -> say(op, 0, 0x2F, 0xAF, 0x2E)
            QRing.BATTERY -> say(op, 81, 0)
            QRing.PULSE_AUTO -> { if (a[1] == 2 && !stubborn) pulse = a.subList(2, 8).toIntArray(); say(op, a[1], *pulse) }
            QRing.STRESS_AUTO -> { if (a[1] == 2) stress = a[2]; say(op, a[1], stress) }
            QRing.HRV_AUTO -> refuse(op)
            QRing.OXYGEN_AUTO -> say(op, a[1], 1)
            QRing.TEMP_AUTO -> say(op, 3, a[2], 1, 30)
            QRing.PULSE_DAY -> {
                val asked = Instant.ofEpochSecond((0..3).sumOf { a[1 + it].toLong() shl it * 8 }).atZone(ZoneOffset.UTC).toLocalDate()
                if (asked != day) say(op, 0xff) else { say(op, 0, 2, 60); say(op, 1, a[1], a[2], a[3], a[4], 60, 61, 62) }
            }
            QRing.HRV_DAY -> refuse(op)
            QRing.STRESS_DAY -> if (a[1] == 0) { say(op, 0, 2, 30); say(op, 1, 0, 33) } else say(op, 0xff)
            QRing.STEPS_DAY -> if (a[1] == 1) say(op, 0x26, 0x12, 0x24, 40, 0, 1, 0, 0, 0xF4, 1) else if (a[1] == 0) say(op, 0x26, 0x12, 0x25, 36, 0, 1, 0, 0, 100, 0) else if (!quietDays) say(op, 0xff)
            QRing.STEPS_NOW -> say(op, 0, 0, 130)
            else -> refuse(op)
        }
    }

    private fun long(d: ByteArray) {
        val out = when (d[1].toInt()) {
            QRing.SLEEP -> QRing.block(QRing.SLEEP, 1, 0, 8, 1380 and 255, 1380 shr 8, 420 and 255, 420 shr 8, 2, 240, 3, 240) + QRing.block(QRing.NAP, 0)
            QRing.OXYGEN -> QRing.block(QRing.OXYGEN, *IntArray(49).also { it[1] = 95; it[2] = 97 })
            else -> (d[6].toInt() downTo 0).map { QRing.block(QRing.TEMP, it, 30, 165) }.reduce(ByteArray::plus)
        }
        out.toList().chunked(20).forEach { talk.onBlock(it.toByteArray()) }
    }
}

private class Kept : QKeeper {
    val rows = HashMap<Series, java.util.TreeMap<Long, Double>>(); val sleeps = ArrayList<QRing.Sleep>()
    override fun rows(series: Series, rows: List<Row>) { val m = this.rows.getOrPut(series) { java.util.TreeMap() }; rows.forEach { m[it.at] = it[0] } }
    override fun sleeps(list: List<QRing.Sleep>) { sleeps += list }
    override fun steps(from: Long, to: Long) = rows[Series.STEPS].orEmpty().filterKeys { it in from until to }.map { Row(it.key, doubleArrayOf(it.value)) }
    fun total(s: Series) = rows[s].orEmpty().values.sum()
}

class QSyncTest {
    @Test fun aWholeSync() = runBlocking {
        val r = FakeRing(); val k = Kept(); var part = 0f; var count = 0
        val (can, battery) = r.sync.hello()
        assertEquals(81, battery); assertTrue(Feature.SLEEP in can.features && Feature.TOUCH in can.features)
        r.sync.history(can.features, 6, k) { p, n -> part = p; count = n }
        assertEquals(1f, part); assertTrue(count > 0)
        assertEquals(listOf(60.0, 61.0, 62.0), k.rows[Series.PULSE]!!.values.toList())
        assertEquals(33.0, k.total(Series.STRESS), 0.0); assertNull(k.rows[Series.HRV])
        assertEquals("yesterday, today and the quarter that runs", 500.0 + 130, k.total(Series.STEPS), 0.0)
        assertEquals(480 * 2, k.sleeps.single().stages.length); assertEquals(96.0, k.total(Series.OXYGEN), 0.0)
        assertEquals("seven days, without the future", 6 * 1 + 1, k.rows[Series.TEMPERATURE]!!.size)
        r.sync.history(can.features, 1, k) { _, _ -> }
        assertEquals("the same day twice is still one day", 630.0, k.total(Series.STEPS), 0.0)
        // GRing never sends what could restart, erase or change the ring's software.
        assertTrue(r.heard.none { it in setOf(0x08, 0x0F, 0x2E, 0x7F) })
    }

    @Test fun aRingWithoutTheLongChannel() = runBlocking {
        val r = FakeRing(blocks = false); val k = Kept()
        val can = r.sync.hello().first; assertFalse(Feature.SLEEP in can.features)
        r.sync.history(can.features, 1, k) { _, _ -> }
        assertTrue(k.sleeps.isEmpty()); assertEquals(630.0, k.total(Series.STEPS), 0.0)
    }

    @Test fun settingsAreWhatTheRingKept() = runBlocking {
        val r = FakeRing()
        var s = r.sync.settings(emptyMap(), null)
        assertEquals(mapOf(Measure.PULSE to false, Measure.OXYGEN to true, Measure.STRESS to false, Measure.TEMPERATURE to true), s.on); assertEquals(60, s.every)
        s = r.sync.settings(mapOf(Measure.PULSE to true, Measure.STRESS to true, Measure.HRV to true), 10)
        assertEquals(true, s.on[Measure.PULSE]); assertEquals(true, s.on[Measure.STRESS]); assertEquals(10, s.every); assertFalse(Measure.HRV in s.on)
        assertEquals("the rest of its setting stays", listOf(1, 10, 5, 7, 8, 9), r.pulse.toList())
        r.stubborn = true
        assertEquals("its yes is not enough", true, r.sync.settings(mapOf(Measure.PULSE to false), null).on[Measure.PULSE])
    }

    @Test fun aRingThatSaysNothingIsNotAdopted() = runBlocking {
        val r = FakeRing().also { it.deaf = true }
        val e = async { runCatching { r.sync.hello() }.exceptionOrNull() }
        delay(200); r.talk.halt()
        assertEquals(RingProblem.NO_ANSWER, (e.await() as RingFailure).problem)
    }

    @Test fun aBrokenLinkIsNotAnEmptyDay() = runBlocking {
        val r = FakeRing().also { it.quietDays = true }; val k = Kept(); val can = r.sync.hello().first
        val e = async { runCatching { r.sync.history(can.features, 6, k) { _, _ -> } }.exceptionOrNull() }
        delay(500); r.talk.lost()
        assertEquals(RingProblem.LOST, (e.await() as RingFailure).problem)
    }

    @Test fun eachRingIsKnownByItsOwnLink() {
        val oura = java.util.UUID.fromString("98ed0001-a541-11e4-b6a0-0002a5d5c51b"); val box = java.util.UUID.fromString("8bc5888f-c577-4f5d-857f-377354093f13")
        assertTrue(OURA_LINK.owns("Oura Ring 5", emptyList())); assertTrue(OURA_LINK.owns(null, listOf(oura))); assertFalse(OURA_LINK.owns("Oura Charging Case", emptyList())); assertFalse(OURA_LINK.owns("Oura", listOf(box)))
        assertTrue(QRING_LINK.owns("R08_12AB", emptyList())); assertFalse(QRING_LINK.owns("Oura Ring 5", listOf(oura))); assertFalse(OURA_LINK.owns("R08_12AB", emptyList()))
        assertTrue(isHistory(byteArrayOf(0x41, 1, 9, 0x2f, 1, 0x43))); assertFalse(isHistory(byteArrayOf(0x2f, 1, 2)))
    }
}
