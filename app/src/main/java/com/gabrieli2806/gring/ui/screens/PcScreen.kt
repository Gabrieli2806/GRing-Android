package com.gabrieli2806.gring.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.gabrieli2806.gring.AppViewModel
import com.gabrieli2806.gring.R
import com.gabrieli2806.gring.pc.GPulse
import com.gabrieli2806.gring.pc.Pc
import com.gabrieli2806.gring.pc.PcPhase
import com.gabrieli2806.gring.pc.PcState
import com.gabrieli2806.gring.ring.RingState
import com.gabrieli2806.gring.ui.components.*
import com.gabrieli2806.gring.ui.theme.*

@Composable
fun pcStatus(pc: PcState): String = when (pc.phase) {
    PcPhase.OFF -> stringResource(R.string.pc_off)
    PcPhase.CONNECTING -> stringResource(R.string.pc_connecting, pc.name)
    PcPhase.PENDING -> stringResource(R.string.pc_pending, pc.name)
    PcPhase.ON -> stringResource(R.string.pc_on, pc.name)
    PcPhase.RETRYING -> stringResource(R.string.pc_retrying, pc.name)
    PcPhase.DENIED -> stringResource(R.string.pc_denied, pc.name)
}

/** A screen with a pulse on it. The pulse moves while the PC is receiving. */
@Composable
fun PcArt(modifier: Modifier, live: Boolean) {
    val c = halo
    val run = if (!live || LocalReduceMotion.current) 1f else rememberInfiniteTransition(label = "pc").animateFloat(0f, 1.25f, infiniteRepeatable(tween(2200, easing = LinearEasing)), label = "run").value
    Canvas(modifier) {
        val line = 3.dp.toPx(); val h = size.height * .78f
        drawRoundRect(c.raised, size = Size(size.width, h), cornerRadius = CornerRadius(10.dp.toPx()))
        drawLine(c.raised, Offset(size.width * .34f, size.height - line), Offset(size.width * .66f, size.height - line), line * 1.6f, StrokeCap.Round)
        val p = Path().apply { listOf(.12f to .55f, .34f to .55f, .43f to .22f, .55f to .8f, .63f to .55f, .88f to .55f).forEachIndexed { i, (x, y) -> if (i == 0) moveTo(x * size.width, y * h) else lineTo(x * size.width, y * h) } }
        val stroke = Stroke(line, cap = StrokeCap.Round, join = StrokeJoin.Round)
        drawPath(p, if (live) c.heart.copy(alpha = .3f) else c.muted, style = stroke)
        if (live) clipRect(right = size.width * run) { drawPath(p, c.heart, style = stroke) }
    }
}

@Composable
fun PcScreen(ring: RingState, pc: PcState, vm: AppViewModel, onRing: () -> Unit, onBack: () -> Unit) {
    val c = halo
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    var found by remember { mutableStateOf(emptyList<Pc>()) }
    var blocked by remember { mutableStateOf(GPulse.blocked(context)) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { blocked = !it }
    val action = rememberRingAction()
    val idle = pc.phase == PcPhase.OFF || pc.phase == PcPhase.DENIED
    // Looks for PCs only while this page is in front and there is something to choose.
    LaunchedEffect(idle, blocked, ring.known) { if (idle && !blocked && ring.known) owner.repeatOnLifecycle(Lifecycle.State.STARTED) { vm.searchPc { found = it } } }
    Page(stringResource(R.string.pc_title), stringResource(R.string.pc_detail), onBack, second = {
        Panel(Modifier.enter(2)) {
            Heading(stringResource(R.string.pc_sends))
            T(stringResource(R.string.pc_sends_detail), Modifier.padding(top = 6.dp))
            T(stringResource(R.string.pc_battery), Modifier.padding(top = 12.dp), Type.small, c.muted)
        }
    }) {
        Panel(Modifier.enter(1), PaddingValues(22.dp, 24.dp)) {
            PcArt(Modifier.align(Alignment.CenterHorizontally).size(150.dp, 106.dp), pc.phase == PcPhase.ON)
            Spacer(Modifier.height(18.dp))
            when {
                !ring.known -> { Heading(stringResource(R.string.pc_needs_ring)); Spacer(Modifier.height(14.dp)); MainButton(stringResource(R.string.ring_connect), onClick = onRing) }
                !idle -> {
                    T(pcStatus(pc), Modifier.semantics { liveRegion = LiveRegionMode.Polite }, Type.heading)
                    if (pc.phase == PcPhase.ON) T(ring.liveBpm?.let { "$it ${stringResource(R.string.bpm)}" } ?: ringStatus(ring), Modifier.padding(top = 4.dp), color = c.muted)
                    Spacer(Modifier.height(16.dp)); SoftButton(stringResource(R.string.stop), Modifier.fillMaxWidth(), vm::stopPc)
                }
                blocked -> { Heading(stringResource(R.string.pc_permission)); Spacer(Modifier.height(14.dp)); MainButton(stringResource(R.string.pc_allow)) { ask.launch(GPulse.PERMISSION) } }
                else -> {
                    if (pc.phase == PcPhase.DENIED) T(pcStatus(pc), Modifier.padding(bottom = 14.dp), Type.strong, c.danger)
                    if (found.isEmpty()) {
                        Heading(stringResource(R.string.pc_searching)); WorkBar(null, Modifier.padding(vertical = 14.dp))
                        T(stringResource(R.string.pc_searching_detail), color = c.muted)
                    } else {
                        Heading(stringResource(R.string.pc_choose)); Spacer(Modifier.height(14.dp))
                        for (p in found) { MainButton(p.name) { action { vm.startPc(p) } }; Spacer(Modifier.height(8.dp)) }
                    }
                }
            }
        }
    }
}
