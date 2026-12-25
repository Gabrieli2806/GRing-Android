package com.gabrieli2806.gring.ui.screens

import android.icu.text.RelativeDateTimeFormatter
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.gabrieli2806.gring.AppViewModel
import com.gabrieli2806.gring.HealthLink
import com.gabrieli2806.gring.R
import com.gabrieli2806.gring.pc.PcPhase
import com.gabrieli2806.gring.pc.PcState
import com.gabrieli2806.gring.ring.RingState
import com.gabrieli2806.gring.settings.AppSettings
import com.gabrieli2806.gring.settings.HealthType
import com.gabrieli2806.gring.shared.Feature
import com.gabrieli2806.gring.shared.Pattern
import com.gabrieli2806.gring.shared.RingKind
import com.gabrieli2806.gring.shared.Snapshot
import com.gabrieli2806.gring.ui.Sub
import com.gabrieli2806.gring.ui.components.*
import com.gabrieli2806.gring.ui.theme.*
import kotlin.math.exp

/** "5 minutes ago", in the app's language. */
@Composable
fun ago(unix: Long): String {
    val min = (System.currentTimeMillis() / 1000 - unix) / 60
    if (min < 1) return stringResource(R.string.just_now)
    val (n, unit) = when { min < 60 -> min to RelativeDateTimeFormatter.RelativeUnit.MINUTES; min < 1440 -> min / 60 to RelativeDateTimeFormatter.RelativeUnit.HOURS; else -> min / 1440 to RelativeDateTimeFormatter.RelativeUnit.DAYS }
    return RelativeDateTimeFormatter.getInstance(locale()).format(n.toDouble(), RelativeDateTimeFormatter.Direction.LAST, unit)
}

/** A door to a page, with a small living picture of what is behind it. */
@Composable
private fun Tile(title: String, detail: String, index: Int, modifier: Modifier, onClick: () -> Unit, art: DrawScope.() -> Unit) {
    val c = halo
    Column(modifier.enter(index).press(label = title, onClick = onClick).clip(RoundedCornerShape(30.dp)).background(c.surface).padding(18.dp), Arrangement.SpaceBetween) {
        Canvas(Modifier.fillMaxWidth().height(74.dp)) { art() }
        Row(Modifier.padding(top = 16.dp), Arrangement.spacedBy(4.dp), Alignment.Bottom) {
            Column(Modifier.weight(1f)) { T(title, style = Type.strong, maxLines = 2); T(detail, Modifier.padding(top = 2.dp), Type.small, c.muted, maxLines = 2) }
            Glyph(Icons.Next, c.muted, 18.dp)
        }
    }
}

@Composable
private fun WideTile(title: String, detail: String, index: Int, onClick: () -> Unit, art: @Composable (Modifier) -> Unit) = Row(
    Modifier.fillMaxWidth().enter(index).press(label = title, onClick = onClick).clip(RoundedCornerShape(30.dp)).background(halo.surface).padding(18.dp), Arrangement.spacedBy(18.dp), Alignment.CenterVertically,
) {
    art(Modifier.size(84.dp, 60.dp))
    Column(Modifier.weight(1f)) { T(title, style = Type.strong); T(detail, Modifier.padding(top = 2.dp), Type.small, halo.muted, maxLines = 2) }
    Glyph(Icons.Next, halo.muted, 18.dp)
}

@Composable
fun CameraArt(modifier: Modifier) {
    val c = halo
    Canvas(modifier) {
        val h = size.height; val w = size.width
        drawRoundRect(c.raised, Offset(w * .32f, 0f), androidx.compose.ui.geometry.Size(w * .36f, h * .4f), androidx.compose.ui.geometry.CornerRadius(h * .12f))
        drawRoundRect(c.raised, Offset(0f, h * .16f), androidx.compose.ui.geometry.Size(w, h * .84f), androidx.compose.ui.geometry.CornerRadius(h * .2f))
        drawCircle(c.surface, h * .29f, Offset(w / 2, h * .58f)); drawCircle(c.accent, h * .19f, Offset(w / 2, h * .58f))
    }
}

/** A phone whose posts go by. */
@Composable
fun ScrollArt(modifier: Modifier) {
    val c = halo
    val go = if (LocalReduceMotion.current) 0f else rememberInfiniteTransition(label = "feed").animateFloat(0f, 1f, infiniteRepeatable(keyframes { durationMillis = 2600; 0f at 1300 using FastOutSlowInEasing; 1f at 2000 }), label = "feed").value
    Canvas(modifier) {
        val h = size.height; val w = h * .62f; val left = (size.width - w) / 2; val gap = h * .06f
        val round = androidx.compose.ui.geometry.CornerRadius(h * .14f)
        drawRoundRect(c.raised, Offset(left, 0f), androidx.compose.ui.geometry.Size(w, h), round)
        val inside = Path().apply { addRoundRect(androidx.compose.ui.geometry.RoundRect(left + gap, gap, left + w - gap, h - gap, androidx.compose.ui.geometry.CornerRadius(h * .09f))) }
        clipPath(inside) {
            val post = h - 2 * gap
            for (i in 0..1) {
                val top = gap + (i - go) * (post + gap); val x = size.width / 2; val y = top + post / 2; val r = h * .1f
                drawRoundRect(c.accent, Offset(left + gap, top), androidx.compose.ui.geometry.Size(w - 2 * gap, post), androidx.compose.ui.geometry.CornerRadius(h * .09f))
                val play = Path().apply { moveTo(x - r * .7f, y - r); lineTo(x + r, y); lineTo(x - r * .7f, y + r); close() }
                drawPath(play, c.surface); drawPath(play, c.surface, style = Stroke(h * .04f, join = StrokeJoin.Round))
            }
        }
    }
}

@Composable
fun MenuScreen(snap: Snapshot, s: AppSettings, ring: RingState, link: HealthLink, pc: PcState, vm: AppViewModel, onOpen: (Sub) -> Unit) {
    val c = halo
    val context = LocalContext.current
    val still = LocalReduceMotion.current
    val ask = rememberRingAction()
    val reveal = rememberReveal(millis = 1500)
    val beat = if (still || !s.pressurePattern) .62f else rememberInfiniteTransition(label = "tiles").animateFloat(0f, 1f, infiniteRepeatable(tween(3200, easing = LinearEasing)), label = "beat").value
    val sleep = remember(snap) { snap.nights.takeLast(14).map { it.asleepMin.toFloat() } }
    val on = HealthType.entries.map { it !in s.healthOff && it in link.granted }
    val swatches = remember(s.accent) { listOf(s.accent) + Accents.presets.map { it.id }.filter { it != s.accent }.take(3) }.map { Color(Accents.argb(context, it)) }

    val trends: DrawScope.() -> Unit = {
        if (sleep.size < 2) drawLine(c.raised, Offset(0f, size.height * .7f), Offset(size.width, size.height * .7f), 3.dp.toPx(), StrokeCap.Round)
        else {
            val lo = sleep.min(); val span = (sleep.max() - lo).coerceAtLeast(1f); val pad = 6.dp.toPx()
            fun at(i: Int) = Offset(pad + (size.width - 2 * pad) * i / (sleep.size - 1), size.height - pad - (sleep[i] - lo) / span * (size.height - 3 * pad))
            val line = Path().apply { moveTo(at(0).x, at(0).y); for (i in 1 until sleep.size) { val a = at(i - 1); val b = at(i); cubicTo((a.x + b.x) / 2, a.y, (a.x + b.x) / 2, b.y, b.x, b.y) } }
            val area = Path().apply { addPath(line); lineTo(at(sleep.size - 1).x, size.height); lineTo(at(0).x, size.height); close() }
            clipRect(right = size.width * reveal) {
                drawPath(area, Brush.verticalGradient(listOf(c.sleep.copy(alpha = .35f), Color.Transparent)))
                drawPath(line, c.sleep, style = Stroke(3.dp.toPx(), cap = StrokeCap.Round))
            }
            if (reveal > .97f) drawCircle(c.sleep, 5.dp.toPx(), at(sleep.size - 1))
        }
    }
    val pressure: DrawScope.() -> Unit = {
        // Two beats. A light travels along them while GRing is watching.
        fun y(x: Float): Float { val p = (x * 2) % 1f; return size.height * (.86f - .66f * exp(-((p - .28f) / .09f) * ((p - .28f) / .09f)) - .26f * exp(-((p - .55f) / .12f) * ((p - .55f) / .12f))) }
        val path = Path().apply { var x = 0f; moveTo(0f, y(0f)); while (x < 1f) { x += .01f; lineTo(x * size.width, y(x)) } }
        val col = if (s.pressurePattern) c.heart else c.muted
        clipRect(right = size.width * reveal) { drawPath(path, col.copy(alpha = if (s.pressurePattern) .45f else .6f), style = Stroke(3.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)) }
        if (s.pressurePattern && reveal > .97f) {
            clipRect(size.width * (beat - .16f), 0f, size.width * beat, size.height) { drawPath(path, c.heart, style = Stroke(3.dp.toPx(), cap = StrokeCap.Round)) }
            drawCircle(c.heart, 5.dp.toPx(), Offset(size.width * beat, y(beat)))
        }
    }
    val health: DrawScope.() -> Unit = {
        val r = 7.dp.toPx(); val dx = (size.width - 2 * r).coerceAtMost(6 * r * 4.2f) / 5; val dy = size.height * .42f
        on.forEachIndexed { i, lit ->
            val at = Offset(r + i % 6 * dx, size.height * .28f + i / 6 * dy)
            val grow = (reveal * 2 - i / 12f).coerceIn(0f, 1f)
            if (i % 6 > 0) drawLine(c.raised, at - Offset(dx - r, 0f), at - Offset(r, 0f), 2.dp.toPx())
            drawCircle(c.raised, r, at); if (lit) drawCircle(c.oxygen, r * grow, at)
        }
    }
    val settings: DrawScope.() -> Unit = {
        val r = 24.dp.toPx()
        // Drawn from the back; the chosen colour is in front.
        for (i in swatches.indices.reversed()) { val x = r + i * r * 1.05f * reveal; drawCircle(c.surface, r + 3.dp.toPx(), Offset(x, center.y)); drawCircle(swatches[i], r, Offset(x, center.y)) }
        drawCircle(c.surface, r * .42f, Offset(r, center.y))
    }

    Page(stringResource(R.string.tab_menu), stringResource(R.string.menu_detail), trailing = { SampleTag(snap) }, second = {
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Max), Arrangement.spacedBy(12.dp)) {
            Tile(stringResource(R.string.trends), stringResource(R.string.trends_detail), 2, Modifier.weight(1f).fillMaxHeight(), { onOpen(Sub.TRENDS) }, trends)
            Tile(stringResource(R.string.pressure_title), patternText(snap, s, ring), 3, Modifier.weight(1f).fillMaxHeight(), { onOpen(Sub.PRESSURE) }, pressure)
        }
        Row(Modifier.fillMaxWidth().offset(y = (-8).dp).height(IntrinsicSize.Max), Arrangement.spacedBy(12.dp)) {
            val count = on.count { it }
            Tile(stringResource(R.string.health_title), if (count == 0) stringResource(R.string.health_off) else if (link.failedAt > 0) stringResource(R.string.health_failed_short) else stringResource(R.string.health_count, count, on.size), 4, Modifier.weight(1f).fillMaxHeight(), { onOpen(Sub.HEALTH) }, health)
            Tile(stringResource(R.string.settings), stringResource(R.string.settings_detail), 5, Modifier.weight(1f).fillMaxHeight(), { onOpen(Sub.SETTINGS) }, settings)
        }
        Column(Modifier.offset(y = (-16).dp), Arrangement.spacedBy(12.dp)) {
            WideTile(stringResource(R.string.pc_title), pcStatus(pc), 6, { onOpen(Sub.PC) }) { PcArt(it, pc.phase == PcPhase.ON) }
            if (Feature.TOUCH in ring.features) WideTile(stringResource(R.string.touch_title), touchStatus(ring), 7, { onOpen(Sub.TOUCH) }) { TouchArt(it) }
            if (Feature.MOUSE in ring.features) WideTile(stringResource(R.string.air_title), stringResource(R.string.air_detail), 7, { onOpen(Sub.AIR) }) { m ->
                Canvas(m) {
                    // An arrow, and the way it came.
                    val p = Path().apply { listOf(.5f to .22f, .5f to .92f, .63f to .74f, .74f to .98f, .82f to .93f, .71f to .7f, .88f to .68f).forEachIndexed { i, (x, y) -> if (i == 0) moveTo(x * size.width, y * size.height) else lineTo(x * size.width, y * size.height) }; close() }
                    val way = Path().apply { moveTo(size.width * .06f, size.height * .8f); quadraticTo(size.width * .1f, size.height * .2f, size.width * .44f, size.height * .2f) }
                    drawPath(way, c.raised, style = Stroke(3.dp.toPx(), cap = StrokeCap.Round))
                    drawPath(p, c.accent); drawPath(p, c.accent, style = Stroke(3.dp.toPx(), join = StrokeJoin.Round))
                }
            }
            if (Feature.PHOTOS in ring.features) WideTile(stringResource(R.string.shutter_title), stringResource(R.string.shutter_detail), 8, { onOpen(Sub.SHUTTER) }) { CameraArt(it) }
            if (Feature.SCROLL in ring.features) WideTile(stringResource(R.string.scroll_title), stringResource(R.string.scroll_detail), 9, { onOpen(Sub.SCROLL) }) { ScrollArt(it) }
        }
    }) {
        Column(Modifier.fillMaxWidth().enter(1).clip(RoundedCornerShape(34.dp)).background(Brush.linearGradient(listOf(lerp(c.surface, c.pure, if (c.dark) .16f else .3f), c.surface, c.surface))).padding(20.dp)) {
            Row(Modifier.fillMaxWidth().press(label = stringResource(R.string.ring_title)) { onOpen(Sub.RING) }, Arrangement.spacedBy(20.dp), Alignment.CenterVertically) {
                RingArt(124.dp, battery = ring.battery.takeIf { ring.known })
                Column(Modifier.weight(1f)) {
                    T(if (ring.known && ring.kind != RingKind.OURA) ring.name else stringResource(R.string.ring_title), style = Type.heading)
                    T(ringStatus(ring), Modifier.padding(top = 2.dp), Type.small, c.muted)
                    LastFailure(ring, Modifier.padding(top = 2.dp))
                    if (ring.known) ring.battery?.let { Figure(it.toString(), "%", Modifier.padding(top = 8.dp)) }
                }
                Glyph(Icons.Next, c.muted, 20.dp)
            }
            Spacer(Modifier.height(18.dp))
            when {
                ring.op != null -> WorkBar(ring.progress, Modifier.padding(vertical = 25.dp))
                ring.known -> MainButton(stringResource(R.string.sync_now)) { ask { vm.sync() } }
                else -> MainButton(stringResource(R.string.ring_connect)) { onOpen(Sub.RING) }
            }
        }
        if (s.pressurePattern && snap.pattern.state == Pattern.State.CHANGED) T(stringResource(R.string.pattern_changed), Modifier.padding(horizontal = 6.dp), Type.small, c.danger)
    }
}
