package com.gabrieli2806.gring.ui.screens

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.gabrieli2806.gring.air.AirMode
import com.gabrieli2806.gring.air.AirState
import com.gabrieli2806.gring.air.MousePhase

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import com.gabrieli2806.gring.AppViewModel
import com.gabrieli2806.gring.R
import com.gabrieli2806.gring.ring.RingOp
import com.gabrieli2806.gring.ring.RingState
import com.gabrieli2806.gring.shared.AirPointer.Step
import com.gabrieli2806.gring.ui.components.*
import com.gabrieli2806.gring.ui.theme.*
import kotlinx.coroutines.delay
import kotlin.random.Random

/** A first try at using the ring as a mouse: a dot that the hand moves, and circles to knock on. */
@Composable
fun AirScreen(ring: RingState, vm: AppViewModel, onRing: () -> Unit, onBack: () -> Unit) {
    val c = halo
    val air = vm.air
    val state by air.state.collectAsStateWithLifecycle()
    val o by air.options.collectAsStateWithLifecycle()
    val onPc = state.mode == AirMode.PC
    val on = ring.op == RingOp.MOTION && state.mode != AirMode.CAMERA && state.mode != AirMode.SCROLL
    val ask = rememberRingAction()
    var step by remember { mutableStateOf(Step.REST) }
    var rate by remember { mutableIntStateOf(0) }
    var silent by remember { mutableStateOf(false) }
    val view = LocalView.current
    LifecycleStartEffect(Unit) { onStopOrDispose { if (air.state.value.mode == AirMode.TEST) air.stop() } }
    DisposableEffect(on) { view.keepScreenOn = on; onDispose { view.keepScreenOn = false } }
    LaunchedEffect(on, ring.linked) {
        silent = false; step = Step.REST; rate = 0
        var quiet = 0
        while (on && ring.linked) { step = air.pointer.step; rate = air.pointer.rate; quiet = if (rate == 0) quiet + 1 else 0; silent = quiet > 80; delay(100) }
    }
    val ready = on && step == Step.READY

    Page(stringResource(R.string.air_title), stringResource(R.string.air_detail), onBack, second = {
        Panel(Modifier.enter(2)) {
            Heading(stringResource(R.string.air_mode)); Spacer(Modifier.height(12.dp))
            Segments(listOf(stringResource(R.string.air_follow), stringResource(R.string.air_push)), if (o.push) 1 else 0) { i -> air.choose { it.copy(push = i == 1) } }
            T(stringResource(if (o.push) R.string.air_push_d else R.string.air_follow_d), Modifier.padding(top = 10.dp, bottom = 18.dp), Type.small, c.muted)
            Heading(stringResource(R.string.air_speed)); Spacer(Modifier.height(12.dp))
            Segments(listOf(stringResource(R.string.air_slow), stringResource(R.string.air_medium), stringResource(R.string.air_fast)), o.speed) { i -> air.choose { it.copy(speed = i) } }
            T(stringResource(R.string.air_how), Modifier.padding(top = 16.dp))
            T(stringResource(R.string.air_battery), Modifier.padding(top = 12.dp), Type.small, c.muted)
        }
    }) {
        if (!ring.known) { Panel { Heading(stringResource(R.string.pc_needs_ring)); Spacer(Modifier.height(14.dp)); MainButton(stringResource(R.string.ring_connect), onClick = onRing) }; return@Page }
        val message = when {
            !on -> null
            !ring.linked -> stringResource(R.string.op_looking)
            silent -> stringResource(R.string.air_silent)
            rate == 0 -> stringResource(R.string.op_working)
            step == Step.REST -> stringResource(if (air.pointer.known) R.string.air_rest_known else R.string.air_rest)
            step == Step.RIGHT -> stringResource(R.string.air_right)
            step == Step.DOWN -> stringResource(R.string.air_down)
            else -> null
        }
        if (onPc) PcPanel(state, message ?: if (ready) null else stringResource(R.string.op_looking)) else Board(vm, ready, message, rate)
        when {
            state.mode == AirMode.TEST || onPc -> {
                if (onPc && ready) Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp)) {
                    SoftButton(stringResource(if (state.paused) R.string.air_resume else R.string.air_pause), Modifier.weight(1f)) { air.pause(!state.paused) }
                    SoftButton(stringResource(R.string.air_right_click), Modifier.weight(1f)) { air.rightClick() }
                }
                Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp)) {
                    if (ready) SoftButton(stringResource(R.string.air_centre), Modifier.weight(1f)) { air.pointer.centre() }
                    SoftButton(stringResource(R.string.stop), Modifier.weight(1f)) { air.stop() }
                }
                if (ready) SoftButton(stringResource(R.string.air_again), Modifier.fillMaxWidth()) { air.pointer.forget() }
            }
            ring.op != null -> T(ringStatus(ring), Modifier.padding(6.dp), color = c.muted)
            else -> {
                if (Build.VERSION.SDK_INT >= 28) MainButton(stringResource(R.string.air_pc_start)) { ask { air.start(AirMode.PC) } }
                SoftButton(stringResource(R.string.air_start), Modifier.fillMaxWidth()) { ask { air.start(AirMode.TEST) } }
            }
        }
        if (ring.problem != null && ring.op == null) ProblemPanel(ring, vm)
    }
}

/** The link with the PC, and how to pair the first time. */
@Composable
private fun PcPanel(state: AirState, message: String?) {
    val c = halo
    val context = LocalContext.current
    val show = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {}
    fun visible() { runCatching { show.launch(Intent(BluetoothAdapter.ACTION_REQUEST_DISCOVERABLE).putExtra(BluetoothAdapter.EXTRA_DISCOVERABLE_DURATION, 180)) } }
    val may = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { if (it) visible() }
    val pc = state.pc
    Panel(Modifier.enter(1), PaddingValues(22.dp, 24.dp)) {
        PcArt(Modifier.align(Alignment.CenterHorizontally).size(120.dp, 85.dp), false)
        Spacer(Modifier.height(16.dp))
        T(when (pc.phase) {
            MousePhase.ON -> stringResource(if (state.paused) R.string.air_pc_paused else R.string.air_pc_on, pc.name)
            MousePhase.FAILED -> stringResource(R.string.air_pc_failed)
            else -> stringResource(R.string.air_pc_waiting)
        }, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, Type.heading)
        message?.let { T(it, Modifier.padding(top = 8.dp), Type.strong, c.ink) }
        if (pc.phase == MousePhase.WAITING) {
            T(stringResource(R.string.air_pc_steps), Modifier.padding(top = 10.dp, bottom = 16.dp), color = c.muted)
            MainButton(stringResource(R.string.air_pc_visible)) {
                if (Build.VERSION.SDK_INT >= 31 && ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_ADVERTISE) != PackageManager.PERMISSION_GRANTED) may.launch(Manifest.permission.BLUETOOTH_ADVERTISE) else visible()
            }
        }
    }
}

@Composable
private fun Board(vm: AppViewModel, ready: Boolean, message: String?, rate: Int) {
    val c = halo
    val tick = rememberTick()
    val dp = LocalDensity.current.density
    var size by remember { mutableStateOf(IntSize.Zero) }
    var dot by remember { mutableStateOf(Offset(.5f, .5f)) }
    var target by remember { mutableStateOf(Offset(.75f, .3f)) }
    var hits by remember { mutableIntStateOf(0) }
    var misses by remember { mutableIntStateOf(0) }
    var doubles by remember { mutableIntStateOf(0) }
    val ripple = remember { Animatable(1f) }
    val goal = 30f * dp
    LaunchedEffect(ready) {
        if (!ready) return@LaunchedEffect
        dot = Offset(.5f, .5f); hits = 0; misses = 0; doubles = 0
        var aimed = dot
        var last = withFrameNanos { it }
        while (true) withFrameNanos { now ->
            val s = ((now - last) / 1e9f).coerceAtMost(.05f); last = now
            if (size.width == 0) return@withFrameNanos
            val tall = size.height / size.width.toFloat()
            val (x, y) = vm.air.step(s)
            aimed = Offset((aimed.x + x).coerceIn(0f, 1f), (aimed.y + y / tall).coerceIn(0f, 1f))
            // Readings come in pairs, fewer than the screen's frames: this hides the steps.
            val k = 1 - kotlin.math.exp(-s / .02f)
            dot += (aimed - dot) * k
        }
    }
    LaunchedEffect(ready) {
        if (!ready) return@LaunchedEffect
        vm.air.taps.collect { n ->
            tick(true)
            val away = Offset((dot.x - target.x) * size.width, (dot.y - target.y) * size.height).getDistance()
            when {
                n == 2 -> doubles++
                away < goal * 1.25f -> { hits++; target = Offset(Random.nextFloat() * .76f + .12f, Random.nextFloat() * .7f + .15f) }
                else -> misses++
            }
        }
    }
    LaunchedEffect(hits, misses, doubles) { if (hits + misses + doubles > 0) { ripple.snapTo(0f); ripple.animateTo(1f, tween(420)) } }
    Box(Modifier.fillMaxWidth().height(340.dp).enter(1).clip(RoundedCornerShape(30.dp)).background(c.surface).onSizeChanged { size = it }, Alignment.Center) {
        if (ready) Canvas(Modifier.matchParentSize()) {
            val t = Offset(target.x * this.size.width, target.y * this.size.height); val d = Offset(dot.x * this.size.width, dot.y * this.size.height)
            drawCircle(c.accent.copy(alpha = .22f), goal, t); drawCircle(c.accent, goal, t, style = Stroke(3.dp.toPx()))
            if (ripple.value < 1f) drawCircle(c.ink.copy(alpha = 1 - ripple.value), (10 + 34 * ripple.value).dp.toPx(), d, style = Stroke(2.dp.toPx()))
            drawCircle(c.bg, 12.dp.toPx(), d); drawCircle(c.ink, 9.dp.toPx(), d)
        } else T(message ?: stringResource(R.string.air_idle), Modifier.padding(30.dp).semantics { liveRegion = LiveRegionMode.Polite }, Type.heading, align = androidx.compose.ui.text.style.TextAlign.Center)
    }
    if (rate > 0) T(if (ready) stringResource(R.string.air_score, hits, misses, doubles, rate) else stringResource(R.string.air_rate, rate), Modifier.padding(horizontal = 6.dp), Type.small, c.muted)
}
