package com.gabrieli2806.gring.shared

/** A row of the core's output: Unix seconds and its values. */
class Row(val at: Long, val v: DoubleArray) {
    operator fun get(i: Int) = v[i]
}

/** A ring's signals, the same for every kind. For an Oura ring the Rust core reduces them (`core/src/signals.rs` describes each one). Every list is in order of time. */
class Signals(
    val events: Int = 0,
    val battery: Pair<Long, Int>? = null,
    val hr: List<Row> = emptyList(),
    val hrv: List<Row> = emptyList(),
    val temp: List<Row> = emptyList(),
    val spo2: List<Row> = emptyList(),
    val ratio: List<Row> = emptyList(),
    val sleep: List<Row> = emptyList(),
    val met: List<Row> = emptyList(),
    val beds: List<LongRange> = emptyList(),
    val stages: List<Pair<Long, String>> = emptyList(),
    val pulse: List<Row> = emptyList(),
    /** Steps by quarters of an hour, from rings that count them. The others are worked out from [met]. */
    val steps: List<Row> = emptyList(),
    val stress: List<Row> = emptyList(),
    /** The ring counts the steps, even if there are none yet. */
    val counted: Boolean = false,
) {
    companion object {
        fun parse(json: String): Signals {
            val r = Reader(json)
            val rows = HashMap<String, List<Row>>(); val texts = ArrayList<Pair<Long, String>>()
            var events = 0; var battery: Pair<Long, Int>? = null
            r.fields { key ->
                when (key) {
                    "events" -> events = r.number().toInt()
                    "battery" -> battery = r.row()?.let { it.at to it[0].toInt() }
                    "stages" -> r.list { r.expect('['); val at = r.number().toLong(); r.expect(','); texts += at to r.text(); r.expect(']') }
                    "undated" -> r.number()
                    else -> { val list = ArrayList<Row>(); r.list { r.row()?.let { list += it } }; rows[key] = list }
                }
            }
            fun of(key: String) = rows[key].orEmpty()
            return Signals(
                events, battery, hr = of("hr"), hrv = of("hrv"), temp = of("temp"), spo2 = of("spo2"), ratio = of("ratio"), sleep = of("sleep"), met = of("met"),
                beds = of("beds").map { it.at..it[0].toLong() }, stages = texts, pulse = of("pulse"),
            )
        }
    }

    /** Reads only the shapes that the core writes. A month and a half is over a megabyte, and a general JSON tree took seconds on a cold start. */
    private class Reader(private val s: String) {
        private var i = 0
        private val buffer = DoubleArray(8)

        fun expect(c: Char) { require(s[i] == c) { "Expected $c at $i" }; i++ }
        private fun next(c: Char): Boolean = (s[i] == c).also { if (it) i++ }

        fun number(): Double {
            val from = i
            var whole = 0L; var simple = true
            val minus = next('-')
            while (s[i] in '0'..'9') whole = whole * 10 + (s[i++] - '0')
            while (s[i] in '0'..'9' || s[i] == '.' || s[i] == 'e' || s[i] == 'E' || s[i] == '-' || s[i] == '+') { simple = false; i++ }
            require(i > from) { "Expected a number at $i" }
            return if (simple) (if (minus) -whole else whole).toDouble() else s.substring(from, i).toDouble()
        }

        fun text(): String { expect('"'); val end = s.indexOf('"', i); return s.substring(i, end).also { i = end + 1 } }

        /** `[time, value, …]`, or null. */
        fun row(): Row? {
            if (s.startsWith("null", i)) { i += 4; return null }
            expect('[')
            val at = number().toLong(); var n = 0
            while (next(',')) buffer[n++] = number()
            expect(']')
            return Row(at, buffer.copyOf(n))
        }

        fun list(item: () -> Unit) { expect('['); if (next(']')) return; do item() while (next(',')); expect(']') }
        fun fields(item: (String) -> Unit) { expect('{'); if (next('}')) return; do { val key = text(); expect(':'); item(key) } while (next(',')); expect('}') }
    }
}

/** The rows from [from] until just before [to]. */
fun List<Row>.between(from: Long, to: Long): List<Row> {
    fun first(t: Long): Int { val i = binarySearch { it.at.compareTo(t) }; return if (i < 0) -i - 1 else i }
    val a = first(from); val b = first(to)
    return if (a < b) subList(a, b) else emptyList()
}

fun List<Double>.median(): Double? = if (isEmpty()) null else sorted().let { (it[(size - 1) / 2] + it[size / 2]) / 2 }
