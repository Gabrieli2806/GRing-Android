package com.gabrieli2806.gring.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.gabrieli2806.gring.R
import com.gabrieli2806.gring.ring.RingState
import com.gabrieli2806.gring.settings.AppSettings
import com.gabrieli2806.gring.shared.Scores
import com.gabrieli2806.gring.shared.Snapshot
import com.gabrieli2806.gring.shared.Stage
import com.gabrieli2806.gring.shared.StageSource
import com.gabrieli2806.gring.ui.components.*
import com.gabrieli2806.gring.ui.theme.Type
import com.gabrieli2806.gring.ui.theme.halo
import java.time.LocalTime
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable
fun SampleTag(snap: Snapshot) {
    if (snap.sample) Box(Modifier.clip(RoundedCornerShape(16.dp)).background(halo.raised).padding(12.dp, 7.dp)) { T(stringResource(R.string.sample_data), style = Type.small) }
}

@Composable
private fun RowScope.Score(label: String, value: Int?, color: Color, onClick: () -> Unit) = Column(Modifier.weight(1f).press(label = label, onClick = onClick), Arrangement.spacedBy(3.dp)) {
    T(label, style = Type.small, color = halo.muted, maxLines = 1)
    T(value?.toString() ?: "–", style = Type.figure)
    Bar((value ?: 0) / 100f, color)
}

@Composable
fun TodayScreen(snap: Snapshot, s: AppSettings, ring: RingState, onTab: (Tab) -> Unit, onRing: () -> Unit) {
    val c = halo
    val night = snap.lastNight
    // Scores speak about last night, so an older one does not count.
    val recovery = if (night != null) Scores.recovery(snap.nights) else null
    val caption = stringResource(when { night == null -> R.string.recovery_waiting; recovery == null -> R.string.recovery_none; recovery >= 75 -> R.string.recovery_high; recovery >= 50 -> R.string.recovery_mid; else -> R.string.recovery_low })
    val hrvs = snap.nights.dropLast(1).takeLast(14).mapNotNull { it.hrvMs }
    val diff = night?.hrvMs?.takeIf { hrvs.size >= 3 }?.let { (it - hrvs.average()).roundToInt() }
    // The middle of the person's own bedtimes, rounded to five minutes.
    val bed = snap.nights.takeLast(14).map { n -> val m = n.start.toLocalTime().toSecondOfDay() / 60; if (m < 720) m + 1440 else m }.sorted().let { it.getOrNull(it.size / 2) }?.let { it / 5 * 5 }
    val time = timeFormatter()
    Page(weekday(snap.day.date), dayMonth(snap.day.date), trailing = { SampleTag(snap) }, second = {
        if (!snap.sample && !snap.hasData) EmptyNote(stringResource(R.string.empty_title), stringResource(if (ring.lastSync > 0) R.string.empty_synced else R.string.empty_detail), stringResource(R.string.open_ring), onRing)
        if (night != null) Panel(Modifier.enter(3)) {
            if (diff != null && night.hrvMs != null) Heading(stringResource(when { diff > 0 -> R.string.hrv_up; diff < 0 -> R.string.hrv_down; else -> R.string.hrv_same }, night.hrvMs!!))
            T(
                (if (diff == null || diff == 0) "" else stringResource(if (diff > 0) R.string.hrv_above else R.string.hrv_below, abs(diff)) + " ") + if (night.source == StageSource.NONE) stringResource(R.string.slept_short, duration(night.asleepMin)) else stringResource(R.string.slept_summary, duration(night.asleepMin), duration(night.minutesOf(Stage.DEEP))),
                Modifier.padding(top = 5.dp), color = c.muted,
            )
        }
        if (night != null && night.source != StageSource.NONE) Panel(Modifier.enter(4).press(label = stringResource(R.string.tab_sleep)) { onTab(Tab.SLEEP) }) {
            Heading(stringResource(R.string.last_night))
            Hypnogram(night, rowHeight = 28.dp)
        }
        if (bed != null) Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp).enter(5), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) { T(stringResource(R.string.bedtime_title), style = Type.strong); T(stringResource(R.string.bedtime_detail), style = Type.small, color = c.muted) }
            T(LocalTime.MIDNIGHT.plusMinutes(bed.toLong()).format(time), style = Type.figure)
        }
    }) {
        Hero({ HaloDial(snap, stringResource(R.string.recovery), recovery?.toString() ?: "–", caption, it) }) { Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp).enter(2), Arrangement.spacedBy(18.dp)) {
            Score(stringResource(R.string.tab_sleep), night?.let { Scores.sleep(it) }, c.sleep) { onTab(Tab.SLEEP) }
            Score(stringResource(R.string.tab_heart), if (night != null) Scores.heart(snap.nights) else null, c.heart) { onTab(Tab.HEART) }
            Score(stringResource(R.string.tab_activity), Scores.activity(snap.day, s.stepGoal), c.activity) { onTab(Tab.ACTIVITY) }
        } }
    }
}
