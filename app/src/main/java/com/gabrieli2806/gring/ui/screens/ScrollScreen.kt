package com.gabrieli2806.gring.ui.screens

import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.gabrieli2806.gring.AppViewModel
import com.gabrieli2806.gring.R
import com.gabrieli2806.gring.air.AirMode
import com.gabrieli2806.gring.air.ShutterService
import com.gabrieli2806.gring.ring.RingState
import com.gabrieli2806.gring.shared.AirScroll.Step
import com.gabrieli2806.gring.ui.components.*
import com.gabrieli2806.gring.ui.theme.*
import kotlinx.coroutines.delay

/** The feeds that people scroll the most, if they are on the phone. The names are the apps' own. */
private fun feeds(c: Context): List<Pair<String, Intent>> = listOf("Instagram" to "com.instagram.android", "YouTube" to "com.google.android.youtube", "TikTok" to "com.zhiliaoapp.musically", "TikTok" to "com.ss.android.ugc.trill")
    .mapNotNull { (name, id) -> c.packageManager.getLaunchIntentForPackage(id)?.let { name to it } }.distinctBy { it.first }

/** Moves through videos and posts by tilting the hand that wears the ring. */
@Composable
fun ScrollScreen(ring: RingState, vm: AppViewModel, onRing: () -> Unit, onBack: () -> Unit) {
    val c = halo
    val context = LocalContext.current
    val air = vm.air
    val state by air.state.collectAsStateWithLifecycle()
    val o by air.options.collectAsStateWithLifecycle()
    val ask = rememberRingAction()
    var allowed by remember { mutableStateOf(ShutterService.allowed(context)) }
    LifecycleResumeEffect(Unit) { allowed = ShutterService.allowed(context); onPauseOrDispose {} }
    val on = state.mode == AirMode.SCROLL
    val apps = remember { feeds(context) }
    var step by remember { mutableStateOf(Step.REST) }
    LaunchedEffect(on) { while (on) { step = air.scroll.step; delay(80) } }

    Page(stringResource(R.string.scroll_title), stringResource(R.string.scroll_detail), onBack, second = {
        Panel(Modifier.enter(2)) {
            Heading(stringResource(R.string.scroll_way)); Spacer(Modifier.height(12.dp))
            Segments(listOf(stringResource(R.string.scroll_next), stringResource(R.string.scroll_back)), if (o.flip) 1 else 0) { i -> air.choose { it.copy(flip = i == 1) } }
            Spacer(Modifier.height(20.dp))
            Heading(stringResource(R.string.scroll_hold)); Spacer(Modifier.height(12.dp))
            Segments(listOf(stringResource(R.string.scroll_one), stringResource(R.string.scroll_on_and_on)), if (o.steady) 1 else 0) { i -> air.choose { it.copy(steady = i == 1) } }
            T(stringResource(if (o.steady) R.string.scroll_on_and_on_d else R.string.scroll_one_d), Modifier.padding(top = 10.dp), Type.small, c.muted)
        }
        Panel(Modifier.enter(3)) { T(stringResource(R.string.scroll_how)); T(stringResource(R.string.scroll_battery), Modifier.padding(top = 12.dp), Type.small, c.muted) }
    }) {
        Panel(Modifier.enter(1), PaddingValues(22.dp, 24.dp)) {
            ScrollArt(Modifier.align(Alignment.CenterHorizontally).size(130.dp, 112.dp))
            Spacer(Modifier.height(18.dp))
            when {
                !ring.known -> { Heading(stringResource(R.string.pc_needs_ring)); Spacer(Modifier.height(14.dp)); MainButton(stringResource(R.string.ring_connect), onClick = onRing) }
                on -> {
                    val (title, body) = when {
                        !ring.linked -> (if (ring.op == null) stringResource(R.string.air_reconnect) else ringStatus(ring)) to ""
                        step == Step.REST -> stringResource(R.string.scroll_rest) to stringResource(R.string.scroll_rest_d)
                        step == Step.UP -> stringResource(R.string.scroll_show) to stringResource(R.string.scroll_show_d)
                        state.way == 0 -> stringResource(R.string.scroll_ready) to stringResource(R.string.scroll_ready_d)
                        else -> stringResource(if (state.way > 0) R.string.scroll_next else R.string.scroll_back) to stringResource(R.string.scroll_count, state.steps)
                    }
                    Column(Modifier.semantics(true) { liveRegion = LiveRegionMode.Polite }) { Heading(title); if (body.isNotEmpty()) T(body, Modifier.padding(top = 6.dp), color = c.muted) }
                    Spacer(Modifier.height(16.dp))
                    if (ring.linked && step == Step.READY) {
                        for ((name, open) in apps) { MainButton(stringResource(R.string.scroll_open, name)) { runCatching { context.startActivity(open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }; Spacer(Modifier.height(10.dp)) }
                        SoftButton(stringResource(R.string.scroll_again), Modifier.fillMaxWidth()) { air.scroll.forget() }; Spacer(Modifier.height(10.dp))
                    }
                    SoftButton(stringResource(R.string.stop), Modifier.fillMaxWidth()) { air.stop() }
                }
                !allowed -> {
                    Heading(stringResource(R.string.shutter_permission))
                    T(stringResource(R.string.shutter_permission_d), Modifier.padding(top = 6.dp)); T(stringResource(R.string.shutter_permission_help), Modifier.padding(top = 10.dp, bottom = 16.dp), Type.small, c.muted)
                    MainButton(stringResource(R.string.shutter_allow)) { runCatching { context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) } }
                }
                ring.op != null -> T(ringStatus(ring), color = c.muted)
                else -> MainButton(stringResource(R.string.scroll_start)) { ask { air.start(AirMode.SCROLL) } }
            }
        }
        if (ring.problem != null && ring.op == null) ProblemPanel(ring, vm)
    }
}
