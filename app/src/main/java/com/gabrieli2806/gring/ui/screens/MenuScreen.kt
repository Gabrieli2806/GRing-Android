package com.gabrieli2806.gring.ui.screens

import android.icu.text.RelativeDateTimeFormatter
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.gabrieli2806.gring.AppViewModel
import com.gabrieli2806.gring.HealthLink
import com.gabrieli2806.gring.R
import com.gabrieli2806.gring.pc.PcState
import com.gabrieli2806.gring.ring.RingState
import com.gabrieli2806.gring.settings.AppSettings
import com.gabrieli2806.gring.settings.HealthType
import com.gabrieli2806.gring.shared.Feature
import com.gabrieli2806.gring.shared.Pattern
import com.gabrieli2806.gring.shared.Snapshot
import com.gabrieli2806.gring.ui.Sub
import com.gabrieli2806.gring.ui.components.*
import com.gabrieli2806.gring.ui.theme.*

/** "5 minutes ago", in the app's language. */
@Composable
fun ago(unix: Long): String {
    val min = (System.currentTimeMillis() / 1000 - unix) / 60
    if (min < 1) return stringResource(R.string.just_now)
    val (n, unit) = when { min < 60 -> min to RelativeDateTimeFormatter.RelativeUnit.MINUTES; min < 1440 -> min / 60 to RelativeDateTimeFormatter.RelativeUnit.HOURS; else -> min / 1440 to RelativeDateTimeFormatter.RelativeUnit.DAYS }
    return RelativeDateTimeFormatter.getInstance(locale()).format(n.toDouble(), RelativeDateTimeFormatter.Direction.LAST, unit)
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

/** The ring in use: how it is, and one touch to bring its data. */
@Composable
private fun RingCard(ring: RingState, vm: AppViewModel, onOpen: () -> Unit, onFind: () -> Unit) {
    val c = halo
    val ask = rememberRingAction()
    val busy = ring.op != null
    val spin = if (!busy || LocalReduceMotion.current) 0f else rememberInfiniteTransition(label = "sync").animateFloat(0f, 360f, infiniteRepeatable(tween(1100, easing = LinearEasing)), label = "spin").value
    Column(Modifier.fillMaxWidth().enter(1).clip(RoundedCornerShape(30.dp)).background(c.surface).padding(18.dp), Arrangement.spacedBy(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(Modifier.weight(1f).press(label = ring.name, onClick = if (ring.known) onOpen else onFind), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
                RingArt(76.dp, searching = !ring.known, battery = ring.battery.takeIf { ring.known })
                Column(Modifier.weight(1f)) {
                    T(if (ring.known) ring.name else stringResource(R.string.menu_no_ring), style = Type.heading)
                    T(if (ring.known) ringStatus(ring) else stringResource(R.string.menu_no_ring_d), Modifier.padding(top = 2.dp), Type.small, c.muted)
                    if (ring.known) { ring.battery?.let { T(stringResource(R.string.menu_battery, it), Modifier.padding(top = 2.dp), Type.small, if (it <= 15) c.danger else c.muted) }; LastFailure(ring, Modifier.padding(top = 2.dp)) }
                }
            }
            if (ring.known && !ring.wasReset) Box(
                Modifier.press(label = stringResource(R.string.sync_now), enabled = !busy) { ask { vm.sync() } }.size(52.dp).clip(CircleShape).background(if (busy) c.raised else c.accent), Alignment.Center,
            ) { Glyph(Icons.Sync, if (busy) c.ink else c.onAccent, 24.dp, Modifier.graphicsLayer { rotationZ = spin }) }
        }
        if (!ring.known) MainButton(stringResource(R.string.find_mine), onClick = onFind)
    }
}

@Composable
fun MenuScreen(snap: Snapshot, s: AppSettings, ring: RingState, rings: List<RingState>, link: HealthLink, pc: PcState, vm: AppViewModel, onOpen: (Sub) -> Unit) {
    val c = halo
    val sharing = HealthType.entries.count { it !in s.healthOff && it in link.granted }
    val others = rings.filter { it.known && it.kind != ring.kind }
    @Composable
    fun text(id: Int) = stringResource(id)

    Page(stringResource(R.string.tab_menu), stringResource(R.string.menu_detail), trailing = { SampleTag(snap) }, second = {
        DoorGroup(stringResource(R.string.menu_health), 4, listOf(
            { DoorRow(Icons.Trends, text(R.string.trends), text(R.string.trends_detail), c.sleep) { onOpen(Sub.TRENDS) } },
            { DoorRow(Icons.Pressure, text(R.string.menu_pressure), patternText(snap, s, ring), c.heart, s.pressurePattern && snap.pattern.state == Pattern.State.CHANGED) { onOpen(Sub.PRESSURE) } },
        ))
        DoorGroup(stringResource(R.string.menu_share), 5, listOf(
            { DoorRow(Icons.Share, text(R.string.health_title), if (sharing == 0) text(R.string.menu_health_connect) else if (link.failedAt > 0) text(R.string.health_failed_short) else stringResource(R.string.health_count, sharing, HealthType.entries.size), c.oxygen, sharing > 0 && link.failedAt > 0) { onOpen(Sub.HEALTH) } },
            { DoorRow(Icons.Computer, text(R.string.pc_title), pcStatus(pc), c.oxygen) { onOpen(Sub.PC) } },
        ))
        DoorGroup(stringResource(R.string.menu_app), 6, listOf(
            { DoorRow(Icons.Settings, text(R.string.settings), text(R.string.settings_detail), c.muted) { onOpen(Sub.SETTINGS) } },
            { DoorRow(Icons.Widget, text(R.string.widget), text(R.string.widget_detail), c.muted) { onOpen(Sub.WIDGET) } },
        ))
    }) {
        RingCard(ring, vm, { onOpen(Sub.RING) }, { onOpen(Sub.FIND) })
        if (ring.known) DoorGroup(stringResource(R.string.menu_rings), 2, others.map { o -> @Composable { DoorRow(Icons.Ring, o.name, stringResource(R.string.menu_use), c.accent) { vm.useRing(o.kind) } } } +
            listOf<@Composable () -> Unit>({ DoorRow(Icons.Plus, text(R.string.find_another), text(R.string.menu_add_d), c.accent) { onOpen(Sub.FIND) } }))
        DoorGroup(stringResource(R.string.menu_control), 3, if (!ring.known) emptyList() else buildList<@Composable () -> Unit> {
            if (Feature.TOUCH in ring.features) add { DoorRow(Icons.Touch, text(R.string.touch_title), touchStatus(ring), c.activity) { onOpen(Sub.TOUCH) } }
            if (Feature.PHOTOS in ring.features) add { DoorRow(Icons.Camera, text(R.string.shutter_title), text(R.string.shutter_detail), c.activity) { onOpen(Sub.SHUTTER) } }
            if (Feature.SCROLL in ring.features) add { DoorRow(Icons.Scroll, text(R.string.scroll_title), text(R.string.scroll_detail), c.activity) { onOpen(Sub.SCROLL) } }
            if (Feature.MOUSE in ring.features) add { DoorRow(Icons.Mouse, text(R.string.air_title), text(R.string.air_detail), c.activity) { onOpen(Sub.AIR) } }
        })
    }
}
