package com.gabrieli2806.gring.ui.screens

import android.bluetooth.BluetoothAdapter
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.gabrieli2806.gring.AppViewModel
import com.gabrieli2806.gring.R
import com.gabrieli2806.gring.ring.RingProblem
import com.gabrieli2806.gring.ring.Rings
import com.gabrieli2806.gring.shared.Feature
import com.gabrieli2806.gring.shared.RingKind
import com.gabrieli2806.gring.ui.components.*
import com.gabrieli2806.gring.ui.theme.Type
import com.gabrieli2806.gring.ui.theme.halo

/** Looks for rings nearby, whatever their kind, and hands the chosen one to its page. */
@Composable
fun FindRingScreen(vm: AppViewModel, onChosen: () -> Unit, onBack: () -> Unit) {
    val c = halo
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val ask = rememberRingAction()
    var round by remember { mutableIntStateOf(0) }
    var found by remember { mutableStateOf<List<Rings.Found>>(emptyList()) }
    var problem by remember { mutableStateOf<RingProblem?>(null) }
    val enable = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { round++ }
    LaunchedEffect(Unit) { ask { round++ } }
    LaunchedEffect(round) { if (round > 0) owner.repeatOnLifecycle(Lifecycle.State.STARTED) { problem = null; problem = vm.findRings { found = it } } }
    Page(stringResource(R.string.find_title), stringResource(R.string.find_detail), onBack, second = {
        Panel(Modifier.enter(3)) { Heading(stringResource(R.string.find_help)); T(stringResource(R.string.find_help_d), Modifier.padding(top = 6.dp), color = c.muted) }
        Panel(Modifier.enter(4)) { Heading(stringResource(R.string.find_which)); T(stringResource(R.string.find_which_d), Modifier.padding(top = 6.dp), color = c.muted) }
    }) {
        RingArt(220.dp, Modifier.enter(1), searching = problem == null)
        val p = problem
        if (p != null) Panel {
            Heading(stringResource(if (p == RingProblem.BLUETOOTH_OFF) R.string.p_bluetooth else R.string.p_permission))
            T(stringResource(if (p == RingProblem.BLUETOOTH_OFF) R.string.p_bluetooth_d else R.string.p_permission_d), Modifier.padding(top = 5.dp, bottom = 14.dp))
            if (p == RingProblem.BLUETOOTH_OFF) SoftButton(stringResource(R.string.turn_on)) { runCatching { enable.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)) } }
            else SoftButton(stringResource(R.string.open_settings)) { runCatching { context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))) } }
        } else if (found.isEmpty()) T(stringResource(R.string.find_looking), Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite }, color = c.muted, align = TextAlign.Center)
        else Panel(Modifier.animateContentSize(), PaddingValues(20.dp, 8.dp)) {
            found.forEachIndexed { i, f ->
                if (i > 0) Rule()
                Row(Modifier.fillMaxWidth().press(label = f.name) { vm.adopt(f); onChosen() }.padding(vertical = 13.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
                    Glyph(Icons.Ring, c.accent)
                    Column(Modifier.weight(1f)) {
                        T(f.name, style = Type.strong, maxLines = 1)
                        val near = stringResource(when { f.strength == null -> R.string.find_known; f.strength > -60 -> R.string.find_close; f.strength > -80 -> R.string.find_near; else -> R.string.find_far })
                        T(if (f.kind == RingKind.QRING) "${f.kind.label} · $near" else near, style = Type.small, color = c.muted)
                    }
                    Glyph(Icons.Next, c.muted, 18.dp)
                }
            }
        }
    }
}

@Composable
fun featureName(f: Feature): String = stringResource(when (f) {
    Feature.PULSE -> R.string.f_pulse; Feature.SLEEP -> R.string.f_sleep; Feature.HRV, Feature.HRV_NOW -> R.string.hrv; Feature.OXYGEN, Feature.OXYGEN_NOW -> R.string.m_oxygen
    Feature.TEMPERATURE, Feature.TEMPERATURE_NOW -> R.string.temperature; Feature.BREATHING -> R.string.breathing; Feature.STRESS, Feature.STRESS_NOW -> R.string.stress; Feature.STEPS -> R.string.steps
    Feature.PRESSURE -> R.string.pressure_title; Feature.LIVE -> R.string.live_pulse; Feature.PHOTOS -> R.string.shutter_title; Feature.SCROLL -> R.string.scroll_title; Feature.MOUSE -> R.string.air_title
    Feature.TOUCH -> R.string.touch_title; Feature.FIND -> R.string.f_find
})

/** What a ring can do, in three groups, and what it cannot. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FeatureList(has: Set<Feature>) {
    val c = halo
    val groups = listOf(Triple(R.string.f_data, Feature.DATA, c.sleep), Triple(R.string.f_now, Feature.NOW, c.heart), Triple(R.string.f_extras, Feature.EXTRAS, c.accent))
    Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(16.dp)) {
        for ((title, list, color) in groups) if (list.any { it in has }) Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            T(stringResource(title), style = Type.small, color = c.muted)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                for (f in list) if (f in has) Row(Modifier.clip(RoundedCornerShape(16.dp)).background(c.raised).padding(12.dp, 8.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                    Box(Modifier.size(8.dp).clip(CircleShape).background(color)); T(featureName(f), style = Type.small)
                }
            }
        }
        val missing = (Feature.DATA + Feature.EXTRAS).filter { it !in has }
        if (missing.isNotEmpty()) T(stringResource(R.string.f_missing, missing.map { featureName(it) }.joinToString(", ")), style = Type.small, color = c.muted)
    }
}
