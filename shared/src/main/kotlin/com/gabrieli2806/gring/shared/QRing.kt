package com.gabrieli2806.gring.shared

import java.io.ByteArrayOutputStream
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset

/**
 * What the rings of the QRing app say (Colmi R02 to R12 and their many brands). GRing's own code, from public notes on
 * the protocol: see THIRD-PARTY-NOTICES.md. Two channels: short frames of 16 bytes, and long blocks that not every
 * firmware has. Nothing here asks for a firmware update, a restart or a reset, and nothing may.
 */
object QRing {
    const val SIZE = 16
    const val TIME = 0x01; const val CAMERA = 0x02; const val BATTERY = 0x03; const val PULSE_DAY = 0x15; const val PULSE_AUTO = 0x16
    const val OXYGEN_AUTO = 0x2C; const val STRESS_AUTO = 0x36; const val STRESS_DAY = 0x37; const val HRV_AUTO = 0x38; const val HRV_DAY = 0x39
    const val TEMP_AUTO = 0x3A; const val TOUCH = 0x3B; const val ABILITIES = 0x3C; const val STEPS_DAY = 0x43; const val STEPS_NOW = 0x48
    const val FIND = 0x50; const val MEASURE = 0x69; const val MEASURE_END = 0x6A
    const val SLEEP = 0x27; const val NAP = 0x3E; const val OXYGEN = 0x2A; const val TEMP = 0x25

    /** The names these rings announce. The service they answer with has the last word. */
    private val NAMES = Regex("^((COLMI )?R\\d{2}[A-Z]?_[0-9A-F]{4}|(VK-5098|MERLIN|Hello Ring|RING1|boAtring|QRing).*)$", RegexOption.IGNORE_CASE)
    fun named(name: String?) = name != null && NAMES.matches(name.trim())

    private fun ByteArray.u(i: Int) = if (i in indices) this[i].toInt() and 0xff else 0
    private fun ByteArray.le16(i: Int) = u(i) or (u(i + 1) shl 8)
    private fun ByteArray.be24(i: Int) = (u(i) shl 16) or (u(i + 1) shl 8) or u(i + 2)

    // Short frames

    fun frame(op: Int, vararg body: Int): ByteArray {
        require(body.size <= SIZE - 2) { "Too long" }
        val f = ByteArray(SIZE); f[0] = op.toByte()
        body.forEachIndexed { i, b -> f[i + 1] = b.toByte() }
        f[SIZE - 1] = f.sum().toByte()
        return f
    }

    fun ok(f: ByteArray) = f.size == SIZE && f.dropLast(1).sum().toByte() == f.last()
    fun op(f: ByteArray) = f.u(0) and 0x7f
    /** The ring does not know what it was asked. */
    fun refused(f: ByteArray) = f.u(0) and 0x80 != 0

    private fun bcd(n: Int) = n / 10 shl 4 or n % 10
    private fun plain(b: Int): Int? = (b shr 4) * 10 + (b and 15).takeIf { it < 10 && b shr 4 < 10 }.let { it ?: return null }

    /** The ring keeps the clock on the wall, not a time zone. */
    fun time(t: LocalDateTime) = frame(TIME, bcd(t.year % 100), bcd(t.monthValue), bcd(t.dayOfMonth), bcd(t.hour), bcd(t.minute), bcd(t.second), 1)
    fun battery(f: ByteArray): Int? = f.u(1).takeIf { it in 0..100 }
    fun find() = frame(FIND, 0x55, 0xAA)

    class Abilities(val features: Set<Feature>, val touch: Set<TouchMode>)

    /** What the ring says of itself in two answers. [blocks] is whether it has the long channel, where sleep, oxygen and temperature come. */
    fun abilities(time: ByteArray?, more: ByteArray?, blocks: Boolean): Abilities {
        val t = time ?: ByteArray(SIZE); val m = more ?: ByteArray(SIZE)
        val out = linkedSetOf(Feature.PULSE, Feature.STEPS, Feature.LIVE, Feature.FIND)
        fun has(yes: Boolean, vararg f: Feature) { if (yes) out += f }
        val oxygen = t.u(4) and 0x02 != 0 || t.u(11) and 0x40 != 0 || m.u(8) and 0x04 != 0
        val warmth = t.u(1) == 1 || m.u(4) and 0x01 != 0
        has(blocks, Feature.SLEEP); has(oxygen, Feature.OXYGEN_NOW); has(oxygen && blocks, Feature.OXYGEN)
        has(warmth, Feature.TEMPERATURE_NOW); has(warmth && blocks, Feature.TEMPERATURE)
        has(t.u(14) and 0x10 != 0, Feature.STRESS, Feature.STRESS_NOW); has(t.u(14) and 0x20 != 0, Feature.HRV, Feature.HRV_NOW)
        has(m.u(7) and 0x04 == 0, Feature.PHOTOS)
        val bits = m.u(6).takeIf { it and 0x0f != 0 } ?: m.u(3)
        val touch = if (m.u(2) and 0x01 == 0) emptySet() else listOf(0x01 to TouchMode.MUSIC, 0x02 to TouchMode.VIDEO, 0x08 to TouchMode.CAMERA, 0x04 to TouchMode.BOOK).filter { bits and it.first != 0 }.map { it.second }.toSet()
        has(touch.isNotEmpty(), Feature.TOUCH)
        return Abilities(out, touch)
    }

    // Settings: 1 reads and 2 writes

    /** The bytes after the pulse's switch: minutes between readings, and four more that GRing gives back as they were. */
    class PulseAuto(val on: Boolean, val rest: List<Int>) { val every get() = rest[0] }
    fun pulseAuto(f: ByteArray) = PulseAuto(f.u(2) == 1, (3..7).map { f.u(it) })
    fun setPulseAuto(was: PulseAuto, on: Boolean, every: Int) = frame(PULSE_AUTO, 2, if (on) 1 else 2, every, *was.rest.drop(1).toIntArray())
    val EVERY = listOf(5, 10, 30, 60)

    class TempAuto(val on: Boolean, val rest: List<Int>)
    fun tempAuto(f: ByteArray) = TempAuto(f.u(3) == 1, (4..8).map { f.u(it) })
    fun setTempAuto(was: TempAuto, on: Boolean) = frame(TEMP_AUTO, 3, 2, if (on) 1 else 0, *was.rest.toIntArray())

    fun readTouch() = frame(TOUCH, 1, 0)
    /** With no finger for [sleep] minutes the touch rests. Two taps wake it. */
    fun setTouch(mode: TouchMode, sleep: Int = 5) = frame(TOUCH, 2, 0, mode.code, sleep)
    fun touch(f: ByteArray): TouchMode? = TouchMode.entries.firstOrNull { it.code == f.u(3) }

    // Measuring now

    private fun type(v: Vital) = when (v) { Vital.PULSE -> 1; Vital.OXYGEN -> 3; Vital.STRESS -> 8; Vital.HRV -> 10; Vital.TEMPERATURE -> 11 }
    fun measure(v: Vital) = frame(MEASURE, type(v), if (v == Vital.PULSE) 0 else 0x25)
    fun endMeasure(v: Vital, last: Int) = frame(MEASURE_END, type(v), if (v == Vital.TEMPERATURE) 0 else last)
    fun isOf(v: Vital, f: ByteArray) = f.u(1) == type(v)

    /** [raw] is 0 while the ring looks for it. [over] when it gave up or finished. */
    class Reading(val raw: Int, val over: Boolean)
    fun reading(f: ByteArray) = if (op(f) == MEASURE_END) Reading(if (f.u(3) == 0) f.u(2) else 0, true) else Reading(if (f.u(2) == 0) f.u(3) else 0, f.u(2) != 0)

    /** A number that makes sense for a person, or null. */
    fun value(v: Vital, raw: Int): Double? = when (v) {
        Vital.PULSE -> raw.takeIf { it in 30..240 }?.toDouble()
        Vital.OXYGEN -> raw.takeIf { it in 60..100 }?.toDouble()
        Vital.STRESS -> raw.takeIf { it in 1..100 }?.toDouble()
        Vital.HRV -> raw.takeIf { it in 1..250 }?.toDouble()
        Vital.TEMPERATURE -> raw.takeIf { it > 0 }?.let { 20 + it / 10.0 }
    }

    // The days the ring keeps

    /** The pulse is asked for by date, as if midnight on the wall were in Greenwich. */
    fun pulseDay(d: LocalDate): ByteArray { val s = d.atStartOfDay().toEpochSecond(ZoneOffset.UTC); return frame(PULSE_DAY, *IntArray(4) { (s shr it * 8 and 0xff).toInt() }) }
    fun stepsDay(back: Int) = frame(STEPS_DAY, back, 15, 0, 95, 1)
    fun stepsNow(f: ByteArray) = f.be24(1)

    private fun midnight(d: LocalDate, zone: ZoneId) = d.atStartOfDay(zone).toEpochSecond()

    /** A day of one number at even steps, in numbered pieces: pulse, stress or HRV. */
    class Day(private val op: Int, private val asked: LocalDate) {
        private var pieces = 0; private var next = 0; private var every = 0; private var date = asked
        private val values = ArrayList<Int>()

        /** True when there is nothing more to wait for. */
        fun add(f: ByteArray): Boolean {
            val i = f.u(1)
            // Nothing that day.
            if (i == 0xff) return true
            if (i == 0) { values.clear(); pieces = f.u(2); every = f.u(3); next = 1; return pieces < 2 || every == 0 }
            // A piece got lost: better no day than a day out of place.
            if (i != next) { values.clear(); return true }
            if (i == 1 && op == PULSE_DAY) date = LocalDateTime.ofEpochSecond((0..3).sumOf { f.u(2 + it).toLong() shl it * 8 }, 0, ZoneOffset.UTC).toLocalDate()
            for (k in (if (i > 1) 2 else if (op == PULSE_DAY) 6 else 3) until SIZE - 1) values += f.u(k)
            next++
            return i >= pieces - 1
        }

        fun rows(zone: ZoneId, now: Long, range: IntRange): List<Row> {
            // A ring that answers with a day nobody asked for has its clock wrong.
            if (date != asked) return emptyList()
            val start = midnight(date, zone)
            return values.mapIndexedNotNull { k, v -> (start + k * every * 60L).takeIf { v in range && it <= now }?.let { Row(it, doubleArrayOf(v.toDouble(), v.toDouble())) } }
        }
    }

    /** Steps by quarters of an hour. */
    class Steps {
        private class Quarter(val date: LocalDate, val index: Int, val steps: Int)
        private val quarters = ArrayList<Quarter>()

        fun add(f: ByteArray): Boolean {
            if (f.u(1) == 0xff) return true
            if (f.u(1) == 0xf0) return false
            val date = runCatching { LocalDate.of(2000 + plain(f.u(1))!!, plain(f.u(2))!!, plain(f.u(3))!!) }.getOrNull()
            if (date != null && f.u(4) < 96) quarters += Quarter(date, f.u(4), f.le16(9))
            return f.u(5) >= f.u(6) - 1
        }

        fun rows(zone: ZoneId, now: Long): List<Row> = quarters.map { Row(midnight(it.date, zone) + it.index * QUARTER, doubleArrayOf(it.steps.toDouble())) }.filter { it.at <= now }.sortedBy { it.at }
    }

    /**
     * The quarter of an hour that is still running is not in the day's list, but the day's [total] has it. Returns that
     * quarter with what is missing from [rows].
     */
    fun running(rows: List<Row>, total: Int, zone: ZoneId, now: Long): Row? {
        val start = midnight(Instant.ofEpochSecond(now).atZone(zone).toLocalDate(), zone)
        val at = start + (now - start) / QUARTER * QUARTER
        val before = rows.filter { it.at in start until at }.sumOf { it[0] }
        return (total - before).takeIf { it > 0 }?.let { Row(at, doubleArrayOf(it)) }
    }

    // Long blocks

    fun block(action: Int, vararg body: Int): ByteArray {
        val b = ByteArray(body.size) { body[it].toByte() }; val c = crc(b)
        return byteArrayOf(0xBC.toByte(), action.toByte(), b.size.toByte(), (b.size shr 8).toByte(), c.toByte(), (c shr 8).toByte()) + b
    }

    fun crc(b: ByteArray): Int { var c = 0xffff; for (x in b) { c = c xor (x.toInt() and 0xff); repeat(8) { c = if (c and 1 != 0) c shr 1 xor 0xA001 else c shr 1 } }; return c }

    /** Puts the pieces of a block together again, and steps over what is broken. */
    class Blocks {
        private val kept = ByteArrayOutputStream()

        fun add(piece: ByteArray): List<Pair<Int, ByteArray>> {
            kept.write(piece)
            val b = kept.toByteArray(); val out = ArrayList<Pair<Int, ByteArray>>(); var i = 0
            while (true) {
                while (i < b.size && b.u(i) != 0xBC) i++
                if (b.size - i < 6) break
                val n = b.le16(i + 2)
                if (n > MOST) { i++; continue }
                if (b.size - i < 6 + n) break
                val body = b.copyOfRange(i + 6, i + 6 + n)
                if (crc(body) == b.le16(i + 4)) { out += b.u(i + 1) to body; i += 6 + n } else i++
            }
            kept.reset(); if (i < b.size) kept.write(b, i, b.size - i)
            return out
        }
        private companion object { const val MOST = 8192 }
    }

    /** One sleep, with a letter for each half minute as in [Signals.stages]. */
    data class Sleep(val start: Long, val end: Long, val stages: String)

    fun sleeps(action: Int, body: ByteArray, today: LocalDate, zone: ZoneId): List<Sleep> {
        val out = ArrayList<Sleep>(); var i = 1
        repeat(body.u(0)) {
            val n = body.u(i + 1)
            // What does not fit is not read as if it did.
            if (n < 4 || i + 2 + n > body.size) return out
            val midnight = midnight(today.minusDays(body.u(i).toLong()), zone)
            val from = midnight + body.le16(i + 2) * 60L; val to = midnight + body.le16(i + 4) * 60L
            val text = StringBuilder()
            for (k in i + 6 until i + 1 + n step 2) { val c = when (body.u(k)) { 2 -> 'L'; 3 -> 'D'; 4 -> 'R'; else -> 'A' }; repeat(body.u(k + 1) * 2) { text.append(c) } }
            // A night begins on the day before, so its end and its length say when.
            val start = if (action == NAP) from else to - text.length * 30L
            val end = minOf(to, start + text.length * 30L)
            if (text.any { it != 'A' } && end - start in 600..20 * 3600L) out += Sleep(start, end, text.toString())
            i += 2 + n
        }
        return out
    }

    /** Days of 24 hours with the lowest and the highest of each. */
    fun oxygen(body: ByteArray, today: LocalDate, zone: ZoneId, now: Long): List<Row> = (0..body.size - 49 step 49).flatMap { r ->
        val start = midnight(today.minusDays(body.u(r).toLong()), zone)
        (0..23).mapNotNull { h ->
            val v = listOf(body.u(r + 1 + h * 2), body.u(r + 2 + h * 2)).filter { it in 60..100 }
            Row(start + h * 3600L, doubleArrayOf(v.average())).takeIf { v.isNotEmpty() && it.at <= now }
        }
    }.sortedBy { it.at }

    /** One day of temperatures. Its first byte is how many days ago. */
    fun temperatures(body: ByteArray, today: LocalDate, zone: ZoneId, now: Long): List<Row> {
        val every = body.u(1); if (body.size < 3 || every == 0) return emptyList()
        val start = midnight(today.minusDays(body.u(0).toLong()), zone)
        return (2 until body.size).mapNotNull { k -> Row(start + (k - 2) * every * 60L, doubleArrayOf(20 + body.u(k) / 10.0)).takeIf { body.u(k) > 0 && it.at <= now } }
    }

    const val QUARTER = 900L
}
