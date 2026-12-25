package com.gabrieli2806.gring.ui.screens

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.gabrieli2806.gring.AppViewModel
import com.gabrieli2806.gring.R
import com.gabrieli2806.gring.air.AirMode
import com.gabrieli2806.gring.air.ShutterService
import com.gabrieli2806.gring.ring.RingState
import com.gabrieli2806.gring.shared.RingKind
import com.gabrieli2806.gring.ui.components.*
import com.gabrieli2806.gring.ui.theme.*

/** Photos with the phone's own camera, taken with a gesture of the hand that wears the ring. */
@Composable
fun ShutterScreen(ring: RingState, vm: AppViewModel, onRing: () -> Unit, onBack: () -> Unit) {
    val c = halo
    val context = LocalContext.current
    val air = vm.air
    val state by air.state.collectAsStateWithLifecycle()
    val o by air.options.collectAsStateWithLifecycle()
    val ask = rememberRingAction()
    var allowed by remember { mutableStateOf(ShutterService.allowed(context)) }
    LifecycleResumeEffect(Unit) { allowed = ShutterService.allowed(context); onPauseOrDispose {} }
    val on = state.mode == AirMode.CAMERA
    val own = ring.kind == RingKind.QRING
    val camera = remember { ShutterService.cameraPackage(context)?.let { context.packageManager.getLaunchIntentForPackage(it) } }
    fun openCamera() { camera?.let { runCatching { context.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } } }

    Page(stringResource(R.string.shutter_title), stringResource(R.string.shutter_detail), onBack, second = {
        if (!on) Panel(Modifier.enter(2)) {
            Heading(stringResource(R.string.shutter_gesture)); Spacer(Modifier.height(12.dp))
            // The ring that notices the gesture by itself knows only one.
            if (!own) Segments(listOf(stringResource(R.string.shutter_shake), stringResource(R.string.shutter_knocks)), if (o.shake) 0 else 1) { i -> air.choose { it.copy(shake = i == 0) } }
            T(stringResource(if (o.shake || own) R.string.shutter_shake_d else R.string.shutter_knocks_d), Modifier.padding(top = 10.dp, bottom = 18.dp), Type.small, c.muted)
            Heading(stringResource(R.string.shutter_wait)); Spacer(Modifier.height(12.dp))
            Segments(listOf(stringResource(R.string.shutter_now), "3 s", "5 s"), when (o.wait) { 0 -> 0; 3 -> 1; else -> 2 }) { i -> air.choose { it.copy(wait = listOf(0, 3, 5)[i]) } }
            T(stringResource(R.string.shutter_wait_d), Modifier.padding(top = 10.dp), Type.small, c.muted)
        }
        Panel(Modifier.enter(3)) { T(stringResource(R.string.shutter_how)); T(stringResource(if (own) R.string.shutter_battery_light else R.string.shutter_battery), Modifier.padding(top = 12.dp), Type.small, c.muted) }
    }) {
        Panel(Modifier.enter(1), PaddingValues(22.dp, 24.dp)) {
            CameraArt(Modifier.align(Alignment.CenterHorizontally).size(130.dp, 92.dp))
            Spacer(Modifier.height(18.dp))
            when {
                !ring.known -> { Heading(stringResource(R.string.pc_needs_ring)); Spacer(Modifier.height(14.dp)); MainButton(stringResource(R.string.ring_connect), onClick = onRing) }
                camera == null -> Heading(stringResource(R.string.shutter_no_camera))
                on -> {
                    Heading(if (ring.linked) stringResource(R.string.shutter_on) else if (ring.op == null) stringResource(R.string.air_reconnect) else ringStatus(ring))
                    T(stringResource(if (state.missed) R.string.shutter_missed else R.string.shutter_count, state.photos), Modifier.padding(top = 6.dp, bottom = 16.dp), color = c.muted)
                    MainButton(stringResource(R.string.shutter_open)) { openCamera() }; Spacer(Modifier.height(10.dp))
                    SoftButton(stringResource(R.string.stop), Modifier.fillMaxWidth()) { air.stop() }
                }
                !allowed -> {
                    Heading(stringResource(R.string.shutter_permission))
                    T(stringResource(R.string.shutter_permission_d), Modifier.padding(top = 6.dp)); T(stringResource(R.string.shutter_permission_help), Modifier.padding(top = 10.dp, bottom = 16.dp), Type.small, c.muted)
                    MainButton(stringResource(R.string.shutter_allow)) { runCatching { context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) } }
                }
                ring.op != null -> T(ringStatus(ring), color = c.muted)
                else -> MainButton(stringResource(R.string.shutter_start)) { ask { air.start(AirMode.CAMERA); openCamera() } }
            }
        }
        if (ring.problem != null && ring.op == null) ProblemPanel(ring, vm)
    }
}
