package com.gabrieli2806.gring.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.gabrieli2806.gring.shared.Night
import com.gabrieli2806.gring.shared.Stage
import com.gabrieli2806.gring.ui.theme.Type
import com.gabrieli2806.gring.ui.theme.halo

/** Reports where a finger is, from 0 to 1, and null when it lifts. Vertical drags still scroll the page. */
private fun Modifier.inspect(key: Any?, onChange: (Float?) -> Unit) = pointerInput(key) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        fun at(x: Float) = (x / size.width).coerceIn(0f, 1f)
        onChange(at(down.position.x))
        val slop = awaitHorizontalTouchSlopOrCancellation(down.id) { ch, _ -> ch.consume(); onChange(at(ch.position.x)) }
        if (slop != null) horizontalDrag(slop.id) { it.consume(); onChange(at(it.position.x)) }
        onChange(null)
    }
}

@Composable
fun Hypnogram(night: Night, modifier: Modifier = Modifier, rowHeight: Dp = 38.dp) {
    val c = halo
    val time = timeFormatter()
    val tick = rememberTick()
    val reveal = rememberReveal(night)
    var minute by remember(night) { mutableStateOf<Int?>(null) }
    val rows = listOf(Stage.AWAKE, Stage.REM, Stage.LIGHT, Stage.DEEP)
    val names = rows.map { stringResource(stageName(it)) }
    val desc = "${night.start.format(time)} – ${night.end.format(time)}"
    Column(modifier) {
        val m = minute
        T(if (m == null) " " else night.start.plusMinutes(m.toLong()).format(time) + " · " + night.stageAt(m)?.let { names[rows.indexOf(it)] }.orEmpty(), Modifier.align(Alignment.End), Type.small)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Column { names.forEach { Box(Modifier.height(rowHeight), Alignment.CenterStart) { T(it, style = Type.small, color = c.muted, maxLines = 1) } } }
            Column(Modifier.weight(1f)) {
                Canvas(
                    Modifier.fillMaxWidth().height(rowHeight * 4).semantics { contentDescription = desc }.inspect(night) { f ->
                        val next = f?.let { (it * (night.inBedMin - 1)).toInt() }
                        if (next != null && minute?.let { night.stageAt(it) } != night.stageAt(next)) tick(false)
                        minute = next
                    },
                ) {
                    val rh = rowHeight.toPx(); val px = size.width / night.inBedMin; val gap = 4.dp.toPx()
                    clipRect(right = size.width * reveal) {
                        var t = 0; var prev = -1
                        for (s in night.spans) {
                            val row = rows.indexOf(s.stage); val x = t * px
                            if (prev >= 0) drawLine(c.raised, Offset(x, (minOf(prev, row) + .5f) * rh), Offset(x, (maxOf(prev, row) + .5f) * rh), 2.dp.toPx())
                            val w = maxOf(s.minutes * px - 1.5.dp.toPx(), 2.dp.toPx())
                            drawRoundRect(c.stage(s.stage), Offset(x + .75.dp.toPx(), row * rh + gap), Size(w, rh - 2 * gap), CornerRadius(minOf(5.dp.toPx(), w / 2)))
                            t += s.minutes; prev = row
                        }
                    }
                    minute?.let { drawLine(c.ink, Offset(it * px, 0f), Offset(it * px, size.height), 1.5.dp.toPx()) }
                }
                Row(Modifier.fillMaxWidth().padding(top = 6.dp), Arrangement.SpaceBetween) { T(night.start.format(time), style = Type.small, color = c.muted); T(night.end.format(time), style = Type.small, color = c.muted) }
            }
        }
    }
}

/** A line over the person's usual range. Touch it to read a value; [onInspect] gets the index, or null. */
@Composable
fun TrendLine(values: List<Double>, color: Color, modifier: Modifier = Modifier, band: ClosedFloatingPointRange<Double>? = null, height: Dp = 110.dp, description: String = "", onInspect: (Int?) -> Unit = {}) {
    if (values.isEmpty()) return
    val c = halo
    val tick = rememberTick()
    val reveal = rememberReveal(values)
    var index by remember(values) { mutableStateOf<Int?>(null) }
    Canvas(Modifier.then(modifier).fillMaxWidth().height(height).semantics { contentDescription = description }.inspect(values) { f ->
        val i = f?.let { (it * (values.size - 1) + .5f).toInt() }
        if (i != index) { if (i != null) tick(false); index = i; onInspect(i) }
    }) {
        val lo = minOf(values.min(), band?.start ?: values.min()); val hi = maxOf(values.max(), band?.endInclusive ?: values.max())
        val span = (hi - lo).takeIf { it > 0 } ?: 1.0
        val pad = 9.dp.toPx()
        fun x(i: Int) = pad + (size.width - 2 * pad) * (if (values.size == 1) .5f else i / (values.size - 1f))
        fun y(v: Double) = (size.height - pad - (v - lo) / span * (size.height - 2 * pad)).toFloat()
        band?.let { drawRoundRect(c.raised, Offset(0f, y(it.endInclusive)), Size(size.width, y(it.start) - y(it.endInclusive)), CornerRadius(8.dp.toPx())) }
        val path = Path().apply { values.forEachIndexed { i, v -> if (i == 0) moveTo(x(0), y(v)) else lineTo(x(i), y(v)) } }
        clipRect(right = size.width * reveal) { drawPath(path, color, style = Stroke(2.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)) }
        val k = index ?: (values.size - 1)
        index?.let { drawLine(c.muted, Offset(x(it), 0f), Offset(x(it), size.height), 1.dp.toPx()) }
        if (reveal > .97f || index != null) { drawCircle(c.surface, 7.5.dp.toPx(), Offset(x(k), y(values[k]))); drawCircle(color, 5.5.dp.toPx(), Offset(x(k), y(values[k]))) }
    }
}

/** Columns that grow from the baseline. The touched one, or the highest, is the bright one. */
@Composable
fun Columns(values: List<Float>, color: Color, modifier: Modifier = Modifier, height: Dp = 160.dp, description: String = "", onInspect: (Int?) -> Unit = {}) {
    val c = halo
    val tick = rememberTick()
    val reveal = rememberReveal(values)
    var index by remember(values) { mutableStateOf<Int?>(null) }
    val top = values.maxOrNull()?.takeIf { it > 0 } ?: 1f
    Canvas(modifier.fillMaxWidth().height(height).semantics { contentDescription = description }.inspect(values) { f ->
        val i = f?.let { (it * values.size).toInt().coerceAtMost(values.size - 1) }
        if (i != index) { if (i != null) tick(false); index = i; onInspect(i) }
    }) {
        val slot = size.width / values.size; val gap = (slot * .24f).coerceIn(2.dp.toPx(), 8.dp.toPx())
        val lit = index ?: values.indexOf(top)
        values.forEachIndexed { i, v ->
            val late = (reveal * 1.5f - i / values.size.toFloat() * .5f).coerceIn(0f, 1f)
            val h = maxOf(v / top * size.height * late, 3.dp.toPx())
            drawRoundRect(if (i == lit) c.ink else color, Offset(i * slot + gap / 2, size.height - h), Size(slot - gap, h), CornerRadius(minOf(6.dp.toPx(), (slot - gap) / 2)))
        }
    }
}
