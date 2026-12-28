package com.gabrieli2806.gring.ui.screens

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.gabrieli2806.gring.AppViewModel
import com.gabrieli2806.gring.R
import com.gabrieli2806.gring.ring.BleLink
import com.gabrieli2806.gring.ring.Measure
import com.gabrieli2806.gring.ring.RingOp
import com.gabrieli2806.gring.ring.RingProblem
import com.gabrieli2806.gring.ring.RingState
import com.gabrieli2806.gring.shared.Feature
import com.gabrieli2806.gring.shared.QRing
import com.gabrieli2806.gring.shared.RingKind
import com.gabrieli2806.gring.shared.Vital
import com.gabrieli2806.gring.ui.components.*
import com.gabrieli2806.gring.ui.theme.Type
import com.gabrieli2806.gring.ui.theme.halo

/** Runs something that needs Bluetooth, after asking Android for permission if that has not happened yet. */
@Composable
fun rememberRingAction(): (() -> Unit) -> Unit {
    val context = LocalContext.current
    var waiting by remember { mutableStateOf<(() -> Unit)?>(null) }
    // Without the permission it runs all the same: the ring's own message then says what is missing and offers the way.
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { waiting?.invoke(); waiting = null }
    return { action ->
        val need = BleLink.missing(context)
        if (need.isEmpty()) action() else {
            waiting = action
            launcher.launch((need + (if (Build.VERSION.SDK_INT >= 33) listOf(Manifest.permission.POST_NOTIFICATIONS) else emptyList()) + (if (Build.VERSION.SDK_INT < 31) listOf(Manifest.permission.ACCESS_COARSE_LOCATION) else emptyList())).toTypedArray())
        }
    }
}

@Composable
fun ringStatus(r: RingState): String = when {
    r.op != null && !r.linked -> stringResource(R.string.op_looking)
    r.op == RingOp.SYNC -> if (r.events > 0) stringResource(R.string.op_sync_events, number(r.events)) else stringResource(R.string.syncing)
    r.op == RingOp.LIVE -> stringResource(R.string.heart_live)
    r.op == RingOp.MOTION -> stringResource(R.string.air_on)
    r.op == RingOp.OXYGEN -> stringResource(R.string.oxygen_measuring)
    r.op == RingOp.VITAL -> stringResource(R.string.live_measuring)
    r.op == RingOp.FIND -> stringResource(R.string.lighting)
    r.op != null -> stringResource(R.string.op_working)
    r.wasReset -> stringResource(R.string.ring_was_reset)
    !r.known -> stringResource(R.string.ring_none)
    r.lastSync > 0 -> stringResource(R.string.synced_ago, ago(r.lastSync))
    else -> stringResource(R.string.never_synced)
}

private fun problemText(p: RingProblem): Pair<Int, Int> = when (p) {
    RingProblem.PERMISSION -> R.string.p_permission to R.string.p_permission_d
    RingProblem.BLUETOOTH_OFF -> R.string.p_bluetooth to R.string.p_bluetooth_d
    RingProblem.NOT_FOUND -> R.string.p_not_found to R.string.p_not_found_d
    RingProblem.NO_ANSWER -> R.string.p_no_answer to R.string.p_no_answer_d
    RingProblem.BOND -> R.string.p_bond to R.string.p_bond_d
    RingProblem.KEY -> R.string.p_key to R.string.p_key_d
    RingProblem.KEY_UNREADABLE -> R.string.p_key_unreadable to R.string.p_key_unreadable_d
    RingProblem.NO_KEY -> R.string.p_no_key to R.string.p_no_key_d
    RingProblem.HAS_KEY -> R.string.p_has_key to R.string.p_has_key_d
    RingProblem.WRONG_RING -> R.string.p_wrong to R.string.p_wrong_d
    RingProblem.LOST -> R.string.p_lost to R.string.p_lost_d
    RingProblem.STORAGE -> R.string.p_storage to R.string.p_storage_d
    RingProblem.NO_READING -> R.string.p_no_reading to R.string.p_no_reading_d
    RingProblem.OTHER -> R.string.p_other to R.string.p_other_d
}

/** When the last sync failed and why, also after closing the app. It goes away with a sync that works. */
@Composable
fun LastFailure(r: RingState, modifier: Modifier = Modifier) {
    val why = r.failedWhy ?: return
    if (r.op == null) T(stringResource(R.string.sync_failed, ago(r.failedAt), stringResource(problemText(why).first)), modifier, Type.small, halo.danger)
}

/** What went wrong, and the one button that helps. */
@Composable
fun ProblemPanel(r: RingState, vm: AppViewModel) {
    val p = r.problem ?: return
    val c = halo
    val context = LocalContext.current
    val enable = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { vm.dismissProblem() }
    val (title, body) = problemText(p)
    var sure by rememberSaveable(p) { mutableStateOf(false) }
    fun open(i: Intent) { runCatching { context.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }
    Panel(Modifier.border(1.5.dp, c.danger, RoundedCornerShape(28.dp))) {
        T(stringResource(title), Modifier.semantics { heading(); liveRegion = LiveRegionMode.Polite }, Type.heading, c.danger)
        T(stringResource(body), Modifier.padding(top = 5.dp))
        if (r.detail.isNotEmpty()) T(r.detail, Modifier.padding(top = 4.dp), Type.small, c.muted)
        // It may be the only copy, so forgetting it takes a second tap.
        if (sure) T(stringResource(R.string.forget_detail), Modifier.padding(top = 10.dp))
        Row(Modifier.padding(top = 14.dp), Arrangement.spacedBy(10.dp)) {
            when (p) {
                RingProblem.PERMISSION -> SoftButton(stringResource(R.string.open_settings)) { open(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))) }
                RingProblem.BLUETOOTH_OFF -> SoftButton(stringResource(R.string.turn_on)) { runCatching { enable.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)) }.onFailure { open(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) } }
                RingProblem.BOND, RingProblem.NO_ANSWER -> SoftButton(stringResource(R.string.bluetooth_settings)) { open(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) }
                RingProblem.KEY, RingProblem.KEY_UNREADABLE -> if (r.known) { if (sure) SoftButton(stringResource(R.string.forget_key), onClick = vm::forgetRing) else SoftButton(stringResource(R.string.use_other_key)) { sure = true } }
                else -> {}
            }
            SoftButton(stringResource(R.string.close), onClick = vm::dismissProblem)
        }
    }
}

@Composable
fun RingScreen(r: RingState, all: List<RingState>, vm: AppViewModel, setup: Boolean, onSetup: () -> Unit, onFind: () -> Unit, onTouch: () -> Unit, onBack: () -> Unit) {
    // The one in use, and any other that is set up.
    val mine = all.filter { it.known || it.kind == r.kind }
    val ask = rememberRingAction()
    // Only somebody with an Oura Ring needs to hear about keys.
    val keys = r.kind == RingKind.OURA && !r.known && (setup || mine.size > 1)
    var resetting by rememberSaveable { mutableStateOf(false) }
    var forgetting by rememberSaveable { mutableStateOf(false) }
    Box(Modifier.fillMaxSize()) {
        Page(if (r.known || keys) r.name else stringResource(R.string.ring_connect), if (r.known || keys || r.op != null) ringStatus(r) else stringResource(R.string.ring_connect_d), onBack, second = {
            when {
                r.wasReset -> PairPanel(r, vm, ask)
                r.known -> Connected(r, vm, ask, onTouch, { resetting = true }, { forgetting = true })
                keys -> FirstTime(r, vm, ask)
                else -> {
                    DoorGroup(stringResource(R.string.which_ring), 3, listOf(
                        { DoorRow(Icons.Ring, stringResource(R.string.which_qring), stringResource(R.string.which_qring_d), halo.accent, onClick = onFind) },
                        { DoorRow(Icons.Ring, RingKind.OURA.label, stringResource(R.string.which_oura_d), halo.accent) { vm.useRing(RingKind.OURA); onSetup() } },
                    ))
                    Panel(Modifier.enter(4)) { Heading(stringResource(R.string.find_help)); T(stringResource(R.string.find_help_d), Modifier.padding(top = 6.dp), color = halo.muted) }
                }
            }
        }) {
            if (mine.size > 1) Segments(mine.map { it.name }, mine.indexOfFirst { it.kind == r.kind }, Modifier.enter(0), halo.surface) { i -> if (mine[i].kind != r.kind) vm.useRing(mine[i].kind) }
            RingArt(if (r.known) 250.dp else 280.dp, Modifier.enter(1), searching = r.op != null || !r.known, battery = r.battery.takeIf { r.known && r.op == null })
            if (r.op != null) {
                WorkBar(r.progress)
                if (r.op == RingOp.SYNC) T(stringResource(R.string.op_leave), style = Type.small, color = halo.muted, align = TextAlign.Center)
                // Half a pairing or half a reset is worse than waiting for it.
                if (r.op != RingOp.RESET && r.op != RingOp.PAIR) SoftButton(stringResource(R.string.stop), onClick = vm::cancel)
            } else {
                if (r.known && !r.wasReset) MainButton(stringResource(R.string.sync_now), Modifier.enter(2)) { ask { vm.sync() } }
                ProblemPanel(r, vm)
                if (r.problem == null) LastFailure(r, Modifier.padding(horizontal = 6.dp))
                if (r.known) { if (!r.wasReset) SoftButton(stringResource(R.string.find_another), onClick = onFind) } else if (!keys) MainButton(stringResource(R.string.find_mine), Modifier.enter(2), onClick = onFind)
            }
        }
        ResetSheet(resetting, r, { resetting = false }) { ask { vm.reset(r.serial.orEmpty()) } }
        Sheet(forgetting, { forgetting = false }) {
            val keyed = r.kind == RingKind.OURA
            Heading(stringResource(if (keyed) R.string.forget_key else R.string.forget_ring))
            T(stringResource(if (keyed) R.string.forget_detail else R.string.forget_ring_d), align = TextAlign.Center)
            if (!r.keySaved) T(stringResource(R.string.key_not_saved), color = halo.danger, align = TextAlign.Center)
            MainButton(stringResource(if (keyed) R.string.forget_key else R.string.forget_ring)) { forgetting = false; vm.forgetRing() }
        }
        // Right after pairing: what this ring brings.
        Sheet(r.fresh, { vm.seenFeatures(false) }) {
            Heading(stringResource(R.string.f_ready, r.name))
            FeatureList(r.features)
            if (r.measuring.any { !it.value }) {
                T(stringResource(R.string.f_all_d), Modifier.fillMaxWidth(), Type.small, halo.muted)
                MainButton(stringResource(R.string.f_all)) { vm.seenFeatures(true) }
                SoftButton(stringResource(R.string.f_not_now), Modifier.fillMaxWidth()) { vm.seenFeatures(false) }
            } else MainButton(stringResource(R.string.close)) { vm.seenFeatures(false) }
        }
    }
}

/** Starts where browsers leave files: "recent files" does not list a type that Android does not know, like a key. */
private class OpenInDownloads : ActivityResultContracts.OpenDocument() {
    override fun createIntent(context: Context, input: Array<String>): Intent = super.createIntent(context, input).apply {
        putExtra(DocumentsContract.EXTRA_INITIAL_URI, DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "primary:Download"))
    }
}

@Composable
private fun FirstTime(r: RingState, vm: AppViewModel, ask: (() -> Unit) -> Unit) {
    val context = LocalContext.current
    val file = rememberLauncherForActivityResult(OpenInDownloads()) { uri -> uri?.let { vm.useKeyFile(it) } }
    Panel(Modifier.enter(2)) {
        Heading(stringResource(R.string.have_key))
        T(stringResource(R.string.have_key_detail), Modifier.padding(top = 5.dp, bottom = 14.dp), color = halo.muted)
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp)) {
            // The permission comes first, so the sync can start as soon as the key is in.
            SoftButton(stringResource(R.string.key_file), Modifier.weight(1f)) { ask { file.launch(arrayOf("*/*")) } }
            SoftButton(stringResource(R.string.key_paste), Modifier.weight(1f)) {
                ask {
                    val clip = context.getSystemService(ClipboardManager::class.java)
                    val text = clip.primaryClip?.takeIf { clip.primaryClipDescription?.hasMimeType("text/*") == true || clip.primaryClipDescription?.hasMimeType(ClipDescription.MIMETYPE_TEXT_PLAIN) == true }?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
                    // Do not leave the key where other apps can read it.
                    if (vm.useKey(text) && Build.VERSION.SDK_INT >= 28) clip.clearPrimaryClip()
                }
            }
        }
    }
    PairPanel(r, vm, ask)
    Panel(Modifier.enter(4)) {
        Heading(stringResource(R.string.with_oura))
        T(stringResource(R.string.with_oura_detail), Modifier.padding(top = 5.dp), color = halo.muted)
    }
}

@Composable
private fun PairPanel(r: RingState, vm: AppViewModel, ask: (() -> Unit) -> Unit) {
    val context = LocalContext.current
    Panel(Modifier.enter(3)) {
        Heading(stringResource(R.string.pair_title))
        T(stringResource(R.string.pair_detail), Modifier.padding(top = 5.dp, bottom = 14.dp), color = halo.muted)
        if (r.wasReset) SoftButton(stringResource(R.string.bluetooth_settings), Modifier.fillMaxWidth().padding(bottom = 10.dp)) { runCatching { context.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) } }
        if (r.wasReset) MainButton(stringResource(R.string.pair_now), enabled = r.op == null) { ask { vm.pair() } } else SoftButton(stringResource(R.string.pair_now), Modifier.fillMaxWidth()) { if (r.op == null) ask { vm.pair() } }
    }
}

@Composable
private fun measureText(m: Measure, kind: RingKind): Pair<String, String> = when (m) {
    Measure.PULSE -> stringResource(R.string.m_pulse) to stringResource(R.string.m_pulse_d)
    Measure.OXYGEN if kind == RingKind.QRING -> stringResource(R.string.m_oxygen) to stringResource(R.string.m_hourly)
    Measure.HRV -> stringResource(R.string.hrv) to stringResource(R.string.m_half_hour)
    Measure.STRESS -> stringResource(R.string.stress) to stringResource(R.string.m_half_hour)
    Measure.TEMPERATURE -> stringResource(R.string.temperature) to stringResource(R.string.m_half_hour)
    Measure.STEPS -> stringResource(R.string.m_steps) to stringResource(R.string.m_steps_d)
    Measure.EXERCISE -> stringResource(R.string.m_exercise) to stringResource(R.string.m_exercise_d)
    Measure.OXYGEN -> stringResource(R.string.m_oxygen) to stringResource(R.string.m_oxygen_d)
    Measure.RESTING -> stringResource(R.string.m_resting) to stringResource(R.string.m_resting_d)
    Measure.WAVE -> stringResource(R.string.m_wave) to stringResource(R.string.m_wave_d)
}

@Composable
private fun ColumnScope.Connected(r: RingState, vm: AppViewModel, ask: (() -> Unit) -> Unit, onTouch: () -> Unit, onReset: () -> Unit, onForget: () -> Unit) {
    val keyed = r.kind == RingKind.OURA
    val c = halo
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { it?.let(vm::saveKey) }
    val name = "oura-${r.serial ?: "ring"}.key"
    if (!r.keySaved && r.verified) Panel(Modifier.enter(2)) {
        Heading(stringResource(R.string.key_title))
        T(stringResource(R.string.key_detail), Modifier.padding(top = 5.dp, bottom = 14.dp))
        MainButton(stringResource(R.string.key_save)) { save.launch(name) }
    }
    DoorGroup(stringResource(R.string.ring_use), 2, buildList<@Composable () -> Unit> {
        if (Feature.TOUCH in r.features) add { DoorRow(Icons.Touch, stringResource(R.string.touch_title), touchStatus(r), c.activity, onClick = onTouch) }
        if (Feature.FIND in r.features) add { DoorRow(Icons.Light, stringResource(R.string.f_find), stringResource(R.string.f_find_d), c.activity) { if (r.op == null) ask { vm.findRing() } } }
    })
    Panel(Modifier.enter(3), PaddingValues(20.dp, 14.dp)) {
        Heading(stringResource(R.string.measures))
        T(stringResource(if (r.measuring.isEmpty()) R.string.measures_unknown else R.string.measures_detail), Modifier.padding(top = 2.dp, bottom = 6.dp), Type.small, c.muted)
        // An Oura ring has its six, answered or not. Another one says which it has.
        if (r.measuring.isNotEmpty()) Measure.entries.filter { if (keyed) it.id > 0 else it in r.measuring }.forEachIndexed { i, m ->
            val (title, detail) = measureText(m, r.kind)
            if (i > 0) Rule()
            ToggleRow(title, r.pending[m] ?: r.measuring[m] ?: false, detail = if (m in r.pending) stringResource(R.string.measure_pending) else detail) { v -> ask { vm.measure(m, v) } }
            if (m == Measure.PULSE && r.every != null && (r.pending[m] ?: r.measuring[m]) == true) {
                T(stringResource(R.string.m_every), Modifier.padding(top = 2.dp, bottom = 8.dp), Type.small, c.muted)
                Segments(QRing.EVERY.map { "$it" }, QRing.EVERY.indexOf(r.every), Modifier.padding(bottom = 14.dp)) { k -> ask { vm.pulseEvery(QRing.EVERY[k]) } }
            }
        }
    }
    Panel(Modifier.enter(4)) { Heading(stringResource(R.string.f_title)); Spacer(Modifier.height(12.dp)); FeatureList(r.features) }
    Panel(Modifier.enter(4), PaddingValues(20.dp, 8.dp)) {
        Column {
            MetricRow(stringResource(R.string.battery), if (r.lastSync > 0) stringResource(R.string.synced_ago, ago(r.lastSync)) else stringResource(R.string.never_synced), r.battery?.toString() ?: "–", "%"); Rule()
            Row(Modifier.fillMaxWidth().padding(vertical = 11.dp), Arrangement.SpaceBetween) { T(stringResource(R.string.firmware)); T(r.firmware ?: "–", color = c.muted) }
            if (keyed) { Rule(); Row(Modifier.fillMaxWidth().padding(vertical = 11.dp), Arrangement.SpaceBetween) { T(stringResource(R.string.serial)); T(r.serial ?: "–", color = c.muted) } }
        }
    }
    Panel(Modifier.enter(5), PaddingValues(20.dp, 8.dp)) {
        @Composable
        fun row(title: Int, detail: Int, danger: Boolean = false, onClick: () -> Unit) = Row(Modifier.fillMaxWidth().press(label = stringResource(title), onClick = onClick).padding(vertical = 11.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) { T(stringResource(title), color = if (danger) c.danger else c.ink); T(stringResource(detail), style = Type.small, color = c.muted) }
            Glyph(Icons.Next, c.muted, 18.dp)
        }
        if (keyed) { row(R.string.key_save, R.string.key_save_detail) { save.launch(name) }; Rule(); row(R.string.forget_key, R.string.forget_short, onClick = onForget) }
        else row(R.string.forget_ring, R.string.forget_short, onClick = onForget)
        if (r.verified && r.serial != null) { Rule(); row(R.string.reset, R.string.reset_short, true, onReset) }
    }
}

/** Erasing the ring cannot be undone, so the person types the end of its serial number. */
@Composable
private fun BoxScope.ResetSheet(open: Boolean, r: RingState, onClose: () -> Unit, onReset: () -> Unit) {
    var typed by remember(open) { mutableStateOf("") }
    val end = r.serial.orEmpty().takeLast(4)
    Sheet(open, onClose) {
        Heading(stringResource(R.string.reset))
        T(stringResource(R.string.reset_detail), Modifier.fillMaxWidth())
        T(if (r.lastSync > 0) stringResource(R.string.synced_ago, ago(r.lastSync)) else stringResource(R.string.never_synced), Modifier.fillMaxWidth(), Type.strong)
        T(stringResource(R.string.reset_type, end), Modifier.fillMaxWidth())
        Field(typed, stringResource(R.string.reset_field)) { typed = it.take(4) }
        MainButton(stringResource(R.string.reset_now), enabled = end.length == 4 && typed.equals(end, ignoreCase = true) && r.op == null) { onClose(); onReset() }
    }
}
