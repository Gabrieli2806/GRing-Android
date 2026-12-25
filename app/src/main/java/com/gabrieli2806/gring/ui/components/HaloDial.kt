package com.gabrieli2806.gring.ui.components

import android.text.format.DateFormat
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.*
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.gabrieli2806.gring.R
import com.gabrieli2806.gring.shared.Snapshot
import com.gabrieli2806.gring.shared.Stage
import com.gabrieli2806.gring.ui.theme.LocalReduceMotion
import com.gabrieli2806.gring.ui.theme.Type
import com.gabrieli2806.gring.ui.theme.halo
import java.time.Duration
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import kotlin.math.*

private const val DAY = 1440f

/** Degrees for Canvas (0 is three o'clock). Noon is at the top and midnight at the bottom. */
private fun angle(minute: Float) = (minute - 720f) / DAY * 360f - 90f

@Composable
fun timeFormatter(): DateTimeFormatter {
    val context = LocalContext.current
    val locale = androidx.compose.ui.platform.LocalConfiguration.current.locales[0]
    return remember(context, locale) { DateTimeFormatter.ofPattern(if (DateFormat.is24HourFormat(context)) "HH:mm" else "h:mm a", locale) }
}

/** The day as a ring: sleep, movement and pulse around 24 hours. Drag along it to read any moment. */
@Composable
fun HaloDial(snap: Snapshot, title: String, score: String, caption: String, modifier: Modifier = Modifier) {
    val c = halo
    val day = snap.day
    val night = snap.lastNight
    val reveal = rememberReveal(millis = 1500)
    val still = LocalReduceMotion.current
    val tick = rememberTick()
    val measurer = rememberTextMeasurer()
    val time = timeFormatter()
    var scrub by remember { mutableStateOf<Float?>(null) }
    val knob = remember { Animatable(day.nowMinute.toFloat()) }
    LaunchedEffect(scrub) {
        val s = scrub
        if (s != null) knob.snapTo(s) else {
            var from = knob.value
            if (from - day.nowMinute > DAY / 2) from -= DAY
            if (day.nowMinute - from > DAY / 2) from += DAY
            knob.snapTo(from); knob.animateTo(day.nowMinute.toFloat(), spring(dampingRatio = .8f, stiffness = 120f))
        }
    }
    val glow = if (still) 0f else rememberInfiniteTransition(label = "glow").animateFloat(0f, 1f, infiniteRepeatable(tween(60_000 / max(30, snap.lastBpm ?: 60) * 2, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "glow").value
    // Minutes from midnight; the evening before is negative.
    val nightStart = remember(night) { night?.let { Duration.between(day.date.atStartOfDay(), it.start).toMinutes().toInt() } ?: 0 }

    fun moment(m: Float): Int { val v = m.roundToInt().mod(1440); return if (v >= nightStart + 1440 && v > day.nowMinute) v - 1440 else v }

    val sm = scrub?.let(::moment)
    val label: String; val big: String; val sub: String
    if (sm == null) { label = title; big = score; sub = caption } else {
        label = LocalTime.of(0, 0).plusMinutes(sm.toLong()).format(time)
        val hr = day.heartAt(sm)
        val stage = night?.stageAt(sm - nightStart)
        val state = when {
            stage != null -> stringResource(stageName(stage))
            day.workouts.any { sm in it.startMinute..it.endMinute } -> stringResource(R.string.workout_walk)
            else -> stringResource(R.string.awake)
        }
        big = hr?.bpm?.toString() ?: "–"
        sub = if (hr == null) stringResource(R.string.no_data_yet) else stringResource(R.string.bpm_and_state, state)
    }
    val desc = stringResource(R.string.dial_description)
    val hours = remember { listOf(720f to "12", 1080f to "18", 0f to "0", 360f to "6") }

    BoxWithConstraints(
        modifier.widthIn(max = 460.dp).aspectRatio(1f)
            .semantics(mergeDescendants = true) {
                contentDescription = desc
                stateDescription = "$label, $big, $sub"
                progressBarRangeInfo = ProgressBarRangeInfo((scrub ?: day.nowMinute.toFloat()).mod(DAY), 0f..DAY, 95)
                setProgress { scrub = it.mod(DAY); true }
            }
            .pointerInput(day) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val mid = Offset(size.width / 2f, size.height / 2f)
                    // The middle stays free, so a finger there still scrolls the page.
                    if ((down.position - mid).getDistance() < size.width * .27f) return@awaitEachGesture
                    var last = -1
                    fun read(p: Offset) {
                        val d = p - mid
                        val m = ((atan2(d.y, d.x) * 180 / PI.toFloat() + 90f) / 360f * DAY + 720f).mod(DAY)
                        scrub = m
                        val q = (m / 15).toInt()
                        if (q != last) { if (last >= 0) tick(false); last = q }
                    }
                    down.consume(); read(down.position)
                    drag(down.id) { it.consume(); read(it.position) }
                    scrub = null
                }
            },
        Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val u = size.width / 350f
            val mid = center
            fun at(m: Float, r: Float): Offset { val a = angle(m) * PI.toFloat() / 180f; return Offset(mid.x + r * u * cos(a), mid.y + r * u * sin(a)) }
            // Light around the band, breathing with the pulse.
            drawCircle(Brush.radialGradient(0f to Color.Transparent, .84f to Color.Transparent, .92f to c.accent.copy(alpha = if (c.dark) .10f + .12f * glow else .05f + .07f * glow), 1f to Color.Transparent, center = mid, radius = 184f * u), 184f * u, mid)
            rotate(-60f + 60f * reveal + glow * 5f) { drawCircle(Brush.sweepGradient(c.metal, mid), 167f * u, mid, style = Stroke(10f * u)) }
            drawCircle(c.raised, 131f * u, mid, style = Stroke(1.5f * u))
            // Sleep.
            var t = nightStart.toFloat()
            val total = (night?.inBedMin ?: 1).toFloat()
            for (s in night?.spans.orEmpty()) {
                val start = t; t += s.minutes
                if ((start - nightStart) / total > reveal) break
                val w = when (s.stage) { Stage.DEEP -> 22f; Stage.LIGHT -> 14f; Stage.REM -> 18f; Stage.AWAKE -> 6f }
                val r = 132f + w / 2
                drawArc(c.stage(s.stage), angle(start) + .35f, s.minutes / DAY * 360f - .7f, false, Offset(mid.x - r * u, mid.y - r * u), Size(2 * r * u, 2 * r * u), style = Stroke(w * u))
            }
            // Movement.
            day.movement.forEachIndexed { q, v -> if (v > 0f) { val m = q * 15f + 7.5f; drawLine(c.activity, at(m, 134f), at(m, 134f + 20f * v * reveal), 3.6f * u, StrokeCap.Round) } }
            // Pulse.
            val path = Path(); var first = true; var before = 0
            val until = nightStart + (day.nowMinute - nightStart) * reveal
            for (h in day.heart) { if (h.minute > until) break; val p = at(h.minute.toFloat(), 98f + (h.bpm.coerceIn(40, 150) - 45) / 90f * 28f); if (first || h.minute - before > 30) path.moveTo(p.x, p.y) else path.lineTo(p.x, p.y); first = false; before = h.minute }
            drawPath(path, c.heart, style = Stroke(2f * u, join = StrokeJoin.Round, cap = StrokeCap.Round))
            // Small dials keep only the figure in the middle.
            if (size.width >= 300.dp.toPx()) for ((m, h) in hours) { val l = measurer.measure(h, Type.small.copy(color = c.muted)); val p = at(m, 86f); drawText(l, topLeft = p - Offset(l.size.width / 2f, l.size.height / 2f)) }
            val k = at(knob.value, 167f)
            val grow = if (scrub != null) 14f else 10f
            drawCircle(c.bg, (grow + 4f) * u, k); drawCircle(c.ink, grow * u, k)
        }
        Column(Modifier.width(maxWidth * if (maxWidth < 260.dp) .58f else .43f), horizontalAlignment = Alignment.CenterHorizontally) {
            T(label, style = Type.small, color = c.muted, align = TextAlign.Center, maxLines = 1)
            if (scrub != null || still) T(big, style = Type.hero, maxLines = 1)
            else AnimatedContent(big, transitionSpec = { (fadeIn(tween(260)) + scaleIn(tween(320, easing = HaloEase), .85f)) togetherWith fadeOut(tween(120)) }, label = "score") { T(it, style = Type.hero, maxLines = 1) }
            if (this@BoxWithConstraints.maxWidth >= 260.dp || scrub != null) T(sub, style = Type.small, align = TextAlign.Center, maxLines = 3)
        }
    }
}

fun stageName(s: Stage) = when (s) { Stage.DEEP -> R.string.stage_deep; Stage.LIGHT -> R.string.stage_light; Stage.REM -> R.string.stage_rem; Stage.AWAKE -> R.string.stage_awake }
