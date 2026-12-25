package com.gabrieli2806.gring.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.PermissionController
import com.gabrieli2806.gring.AppViewModel
import com.gabrieli2806.gring.HealthLink
import com.gabrieli2806.gring.R
import com.gabrieli2806.gring.health.HealthExporter
import com.gabrieli2806.gring.settings.AppSettings
import com.gabrieli2806.gring.settings.HealthType
import com.gabrieli2806.gring.shared.Snapshot
import com.gabrieli2806.gring.ui.components.*
import com.gabrieli2806.gring.ui.theme.Type
import com.gabrieli2806.gring.ui.theme.halo

@Composable
fun HealthScreen(snap: Snapshot, s: AppSettings, link: HealthLink, vm: AppViewModel, onBack: () -> Unit) {
    val c = halo
    val context = LocalContext.current
    val names = stringArrayResource(R.array.health_types)
    val all = HealthType.entries
    val wanted = all.filter { it !in s.healthOff }
    val allowed = wanted.filter { it in link.granted }
    val ask = rememberLauncherForActivityResult(PermissionController.createRequestPermissionResultContract()) { vm.checkHealth(); vm.sendHealth(all = false) }
    LaunchedEffect(Unit) { vm.checkHealth() }
    @Composable
    fun rows(part: List<HealthType>, i: Int) = Panel(Modifier.enter(i), PaddingValues(20.dp, 6.dp)) {
        part.forEachIndexed { k, t ->
            if (k > 0) Rule()
            val on = t !in s.healthOff
            val detail = if (on && link.granted.isNotEmpty() && t !in link.granted) stringResource(R.string.health_not_allowed) else if (t == HealthType.VO2MAX && s.profile.birthYear == null) stringResource(R.string.health_vo2_needs) else null
            ToggleRow(names[t.ordinal], on, detail = detail) { v -> vm.edit { setHealthOff(if (v) s.healthOff - t else s.healthOff + t) } }
        }
    }
    Page(stringResource(R.string.health_title), stringResource(R.string.health_detail), onBack, second = {
        rows(all.drop(6), 4)
        T(stringResource(R.string.health_limits), Modifier.padding(horizontal = 6.dp).enter(5), Type.small, c.muted)
    }) {
        Panel(Modifier.enter(1)) {
            when {
                link.status != HealthExporter.Status.READY -> {
                    Heading(stringResource(R.string.health_missing))
                    T(stringResource(R.string.health_missing_detail), Modifier.padding(top = 5.dp, bottom = 14.dp), color = c.muted)
                    MainButton(stringResource(R.string.health_install)) { runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(HealthExporter.store)).putExtra("overlay", true).putExtra("callerId", context.packageName)) } }
                }
                allowed.size < wanted.size -> {
                    Heading(stringResource(if (allowed.isEmpty()) R.string.health_connect else R.string.health_partly, allowed.size, wanted.size))
                    T(stringResource(R.string.health_connect_detail), Modifier.padding(top = 5.dp, bottom = 14.dp), color = c.muted)
                    MainButton(stringResource(R.string.health_allow)) { ask.launch(vm.healthPermissions()) }
                }
                else -> {
                    Heading(stringResource(R.string.health_count, allowed.size, all.size))
                    T(stringResource(when { snap.sample -> R.string.health_sample; link.sending -> R.string.health_sending; link.failedAt > 0 -> R.string.health_failed; link.lastExport > 0 -> R.string.health_sent; else -> R.string.health_ready }, if (link.failedAt > 0) ago(link.failedAt) else if (link.lastExport > 0) ago(link.lastExport) else ""), Modifier.padding(top = 5.dp, bottom = 14.dp), color = if (link.failedAt > 0 && !link.sending) c.danger else c.muted)
                    if (!snap.sample) MainButton(stringResource(R.string.health_send), enabled = !link.sending) { vm.sendHealth(all = true) }
                }
            }
            if (link.status == HealthExporter.Status.READY && link.granted.isNotEmpty()) SoftButton(stringResource(R.string.health_open), Modifier.fillMaxWidth().padding(top = 10.dp)) { runCatching { context.startActivity(Intent(HealthConnectClient.getHealthConnectManageDataIntent(context))) } }
        }
        SoftButton(stringResource(if (s.healthOff.isNotEmpty()) R.string.turn_all_on else R.string.turn_all_off), Modifier.fillMaxWidth().enter(2)) { vm.edit { setHealthOff(if (s.healthOff.isNotEmpty()) emptySet() else all.toSet()) } }
        rows(all.take(6), 3)
    }
}
