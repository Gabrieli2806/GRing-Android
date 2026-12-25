package com.gabrieli2806.gring.shared

import com.gabrieli2806.gring.shared.QRing.Sleep
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

class QRingTest {
    private val zone = ZoneId.of("America/Chicago")
    private val day = LocalDate.of(2026, 12, 25)
    private fun at(d: LocalDate, h: Int, m: Int = 0) = d.atTime(h, m).atZone(zone).toEpochSecond()
    private val now = at(day, 12)
    private fun hex(s: String) = s.split(' ').map { it.toInt(16).toByte() }.toByteArray()

    /** Frames that public notes give for real rings. */
    @Test fun framesAreTheOnesRingsAnswerTo() {
        assertArrayEquals(hex("03 00 00 00 00 00 00 00 00 00 00 00 00 00 00 03"), QRing.frame(QRing.BATTERY))
        assertArrayEquals(hex("69 03 25 00 00 00 00 00 00 00 00 00 00 00 00 91"), QRing.measure(Vital.OXYGEN))
        assertArrayEquals(hex("69 01 00 00 00 00 00 00 00 00 00 00 00 00 00 6A"), QRing.measure(Vital.PULSE))
        assertArrayEquals(hex("6A 0B 00 00 00 00 00 00 00 00 00 00 00 00 00 75"), QRing.endMeasure(Vital.TEMPERATURE, 170))
        assertArrayEquals(hex("BC 75 02 00 00 20 01 00"), QRing.block(0x75, 1, 0))
        val f = QRing.time(LocalDateTime.of(2026, 12, 25, 9, 7, 58))
        assertArrayEquals(hex("01 26 12 25 09 07 58 01"), f.copyOf(8)); assertTrue(QRing.ok(f))
        assertFalse(QRing.ok(f.also { it[3] = 0 })); assertFalse(QRing.ok(ByteArray(5)))
        // Bytes over 127 also count in the sum.
        assertTrue(QRing.ok(QRing.frame(0x50, 0x55, 0xAA, 0xff, 0xff)))
    }

    @Test fun onlyRingsOfTheFamilyAreFoundByName() {
        for (n in listOf("R08_12AB", "R02_AB12", "COLMI R10_00FF", "R09_e000", "R02A_1234")) assertTrue(n, QRing.named(n))
        for (n in listOf(null, "", "Oura Ring 5", "R08", "Router_1234", "R2D2_0001", "Galaxy Ring")) assertFalse("$n", QRing.named(n))
    }

    @Test fun aRingSaysWhatItCanDo() {
        // The answers of an R08.
        val time = hex("01 01 00 00 02 00 00 00 00 01 00 20 00 00 30 55"); val more = QRing.frame(QRing.ABILITIES, 0, 0x2F, 0xAF, 0x2E)
        assertTrue(QRing.ok(time))
        val all = QRing.abilities(time, more, blocks = true)
        assertTrue(all.features.containsAll(listOf(Feature.SLEEP, Feature.OXYGEN, Feature.TEMPERATURE, Feature.HRV, Feature.STRESS, Feature.STRESS_NOW, Feature.TOUCH, Feature.PHOTOS, Feature.FIND)))
        for (f in listOf(Feature.MOUSE, Feature.SCROLL, Feature.BREATHING, Feature.PRESSURE)) assertFalse("$f", f in all.features)
        assertEquals(setOf(TouchMode.MUSIC, TouchMode.VIDEO, TouchMode.CAMERA, TouchMode.BOOK), all.touch)
        // Without the long channel, what comes in it is not promised, but it can still be measured by hand.
        val short = QRing.abilities(time, more, blocks = false).features
        assertFalse(Feature.SLEEP in short); assertFalse(Feature.OXYGEN in short); assertTrue(Feature.OXYGEN_NOW in short)
        // A ring that says nothing gets only what the whole family has.
        val none = QRing.abilities(null, null, blocks = false)
        assertEquals(setOf(Feature.PULSE, Feature.STEPS, Feature.LIVE, Feature.FIND, Feature.PHOTOS), none.features); assertTrue(none.touch.isEmpty())
    }

    @Test fun settingsKeepWhatTheyDoNotChange() {
        val was = QRing.pulseAuto(hex("16 01 02 3C 05 07 08 09 00 00 00 00 00 00 00 72"))
        assertFalse(was.on); assertEquals(60, was.every)
        assertArrayEquals(QRing.frame(0x16, 2, 1, 10, 5, 7, 8, 9), QRing.setPulseAuto(was, true, 10))
        val temp = QRing.tempAuto(QRing.frame(0x3A, 3, 1, 1, 30, 2, 3, 4, 5))
        assertTrue(temp.on); assertArrayEquals(QRing.frame(0x3A, 3, 2, 0, 30, 2, 3, 4, 5), QRing.setTempAuto(temp, false))
        assertEquals(TouchMode.VIDEO, QRing.touch(QRing.frame(QRing.TOUCH, 1, 0, 2, 5))); assertNull(QRing.touch(QRing.frame(QRing.TOUCH, 1, 0, 77)))
    }

    @Test fun aReadingIsNeverMadeUp() {
        val searching = QRing.reading(QRing.frame(0x69, 11, 0, 0)); assertFalse(searching.over); assertNull(QRing.value(Vital.TEMPERATURE, searching.raw))
        assertEquals(37.0, QRing.value(Vital.TEMPERATURE, QRing.reading(QRing.frame(0x69, 11, 0, 170)).raw)!!, 1e-9)
        assertEquals(96.0, QRing.value(Vital.OXYGEN, QRing.reading(hex("6A 03 60 00 00 00 00 00 00 00 00 00 00 00 00 CD")).raw)!!, 0.0)
        val loose = QRing.reading(QRing.frame(0x69, 1, 2, 80)); assertTrue(loose.over); assertNull(QRing.value(Vital.PULSE, loose.raw))
        assertNull(QRing.value(Vital.OXYGEN, 255)); assertNull(QRing.value(Vital.PULSE, 255))
    }

    @Test fun aDayOfPulseLandsAtItsTime() {
        val request = QRing.pulseDay(day); val stamp = (1..4).map { request[it].toInt() and 0xff }
        val d = QRing.Day(QRing.PULSE_DAY, day)
        assertFalse(d.add(QRing.frame(0x15, 0, 3, 60)))
        assertFalse(d.add(QRing.frame(0x15, 1, *stamp.toIntArray(), 61, 0, 62, 0, 0, 0, 0, 0, 70)))
        assertTrue(d.add(QRing.frame(0x15, 2, 255, 0, 71, 72, 99)))
        // Noon is now: what comes after it is not real, and neither is 255.
        assertEquals(listOf(at(day, 0) to 61.0, at(day, 2) to 62.0, at(day, 8) to 70.0, at(day, 11) to 71.0, at(day, 12) to 72.0), d.rows(zone, now, 30..240).map { it.at to it[0] })
        assertTrue(QRing.Day(QRing.PULSE_DAY, day.minusDays(1)).also { it.add(QRing.frame(0x15, 0, 2, 60)); it.add(QRing.frame(0x15, 1, *stamp.toIntArray(), 61)) }.rows(zone, now, 30..240).isEmpty())
        assertTrue(QRing.Day(QRing.PULSE_DAY, day).also { assertTrue(it.add(QRing.frame(0x15, 0xff))) }.rows(zone, now, 30..240).isEmpty())
    }

    @Test fun stressAndHrvComeInHalfHours() {
        val d = QRing.Day(QRing.HRV_DAY, day)
        d.add(QRing.frame(0x39, 0, 5, 30)); d.add(QRing.frame(0x39, 1, 0, *IntArray(12) { 40 + it })); assertFalse(d.add(QRing.frame(0x39, 2, *IntArray(13) { 60 + it })))
        val rows = d.rows(zone, now, 1..250)
        assertEquals(at(day, 0), rows[0].at); assertEquals(at(day, 6) to 60.0, rows[12].at to rows[12][0]); assertEquals(at(day, 12), rows.last().at)
        // A lost piece would move the rest of the day.
        assertTrue(d.add(QRing.frame(0x39, 4, 1))); assertTrue(d.rows(zone, now, 1..250).isEmpty())
    }

    @Test fun stepsAreCountedByQuarters() {
        fun quarter(index: Int, i: Int, of: Int, steps: Int) = QRing.frame(0x43, 0x26, 0x12, 0x25, index, i, of, 0, 0, steps and 255, steps shr 8, 0, 0)
        val s = QRing.Steps()
        assertFalse(s.add(QRing.frame(0x43, 0xf0, 2, 1))); assertFalse(s.add(quarter(32, 0, 2, 1200))); assertTrue(s.add(quarter(40, 1, 2, 300)))
        val rows = s.rows(zone, now)
        assertEquals(listOf(at(day, 8) to 1200.0, at(day, 10) to 300.0), rows.map { it.at to it[0] })
        assertEquals(12_345, QRing.stepsNow(QRing.frame(0x48, 0x00, 0x30, 0x39)))
        // The quarter that is still running.
        val r = QRing.running(rows, 1600, zone, now + 300)!!; assertEquals(at(day, 12) to 100.0, r.at to r[0])
        assertNull(QRing.running(rows, 1500, zone, now))
        // Asked again, that quarter is not added to itself.
        assertEquals(120.0, QRing.running(rows + r, 1620, zone, now + 400)!![0], 0.0)
    }

    @Test fun brokenBlocksDoNotStopTheRest() {
        val a = QRing.block(0x25, 0, 30, 166); val b = QRing.block(0x27, 0); val bad = a.copyOf().also { it[7] = 9 }
        val all = byteArrayOf(7, 8) + bad + a + b; val blocks = QRing.Blocks()
        val got = all.toList().chunked(5).flatMap { blocks.add(it.toByteArray()) }
        assertEquals(listOf(0x25, 0x27), got.map { it.first })
        assertEquals(listOf(at(day, 0) to 36.6), QRing.temperatures(got[0].second, day, zone, now).map { it.at to it[0] })
    }

    @Test fun aNightBeginsTheDayBefore() {
        // From 23:00 to 07:00, and a day before with a length that does not fit.
        val body = byteArrayOf(2, 0, 12, (1380 and 255).toByte(), (1380 shr 8).toByte(), (420 and 255).toByte(), (420 shr 8).toByte(), 2, 200.toByte(), 3, 100, 4, 120, 5, 60, 1, 40, 0)
        val night = QRing.sleeps(QRing.SLEEP, body, day, zone).single()
        assertEquals(at(day.minusDays(1), 23) to at(day, 7), night.start to night.end)
        assertEquals("L".repeat(400) + "D".repeat(200) + "R".repeat(240) + "A".repeat(120), night.stages)
        val nap = byteArrayOf(1, 0, 8, (840 and 255).toByte(), (840 shr 8).toByte(), (870 and 255).toByte(), (870 shr 8).toByte(), 2, 20, 0, 10)
        assertEquals(at(day, 14), QRing.sleeps(QRing.NAP, nap, day, zone).single().start)
        assertTrue(QRing.sleeps(QRing.SLEEP, byteArrayOf(0), day, zone).isEmpty())
    }

    @Test fun oxygenIsTheMiddleOfEachHour() {
        val body = ByteArray(98); body[1] = 95; body[2] = 99; body[3] = 0; body[4] = 98; body[1 + 46] = 97; body[49] = 1; body[50 + 46] = 96
        assertEquals(listOf(at(day.minusDays(1), 23) to 96.0, at(day, 0) to 97.0, at(day, 1) to 98.0), QRing.oxygen(body, day, zone, now).map { it.at to it[0] })
    }

    /** From what the ring says to what the pages show. */
    @Test fun aDayWithACountingRing() {
        val sleep = Sleep(at(day.minusDays(1), 23), at(day, 7), "L".repeat(480) + "D".repeat(240) + "R".repeat(240))
        fun rows(vararg v: Pair<Long, Double>) = v.map { Row(it.first, doubleArrayOf(it.second, it.second)) }
        val s = Signals(
            events = 1, counted = true, beds = listOf(sleep.start..sleep.end), stages = listOf(sleep.start to sleep.stages),
            hr = (0..8).map { Row(at(day, 0) + it * 3600L, doubleArrayOf(50.0 + it, 50.0 + it)) }, spo2 = rows(at(day, 1) to 96.0, at(day, 3) to 98.0), hrv = rows(at(day, 2) to 44.0),
            steps = rows(at(day, 9) to 1500.0, at(day, 9, 15) to 1000.0, at(day, 11) to 80.0), stress = rows(at(day.minusDays(1), 20) to 60.0, at(day, 10) to 35.0),
        )
        val snap = Analysis.snapshot(s, Profile(), Instant.ofEpochSecond(now), zone)
        assertEquals(2580, snap.day.steps); assertTrue(snap.counted); assertEquals(25, snap.day.activeMin); assertEquals(60, snap.day.activeKcal)
        assertEquals(listOf(540 to 30), snap.day.workouts.map { it.startMinute to it.minutes }); assertEquals(1f, snap.day.movement[36]); assertTrue(snap.day.movement.all { it in 0f..1f })
        assertEquals(listOf(HrSample(600, 35)), snap.stress)
        val n = snap.lastNight!!
        assertEquals(StageSource.RING, n.source); assertEquals(480, n.asleepMin); assertEquals(120, n.minutesOf(Stage.DEEP)); assertEquals(97, n.spo2); assertEquals(44, n.hrvMs); assertEquals(51, n.restingHr); assertNull(n.breathsPerMin)
        assertEquals(listOf(at(day, 9)..at(day, 9, 30)), Analysis.efforts(s)); assertEquals(at(day, 11), ExportPlan.newest(s, now))
    }
}
