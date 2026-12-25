package com.gabrieli2806.gring.ui.screens

import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import com.gabrieli2806.gring.R
import com.gabrieli2806.gring.AppViewModel
import com.gabrieli2806.gring.ring.RingOp
import com.gabrieli2806.gring.ring.RingState
import com.gabrieli2806.gring.settings.AppSettings
import com.gabrieli2806.gring.shared.*
import com.gabrieli2806.gring.ui.components.*
import com.gabrieli2806.gring.ui.theme.LocalReduceMotion
import com.gabrieli2806.gring.ui.theme.Type
import com.gabrieli2806.gring.ui.theme.halo
import java.time.LocalDate
import java.time.LocalTime
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

@Composable
fun SleepScreen(snap: Snapshot, s: AppSettings, ring: RingState, onRing: () -> Unit) {
    val c = halo
    val n = snap.nights.lastOrNull()
    if (n == null) { Page(stringResource(R.string.tab_sleep), null) { EmptyNote(stringResource(R.string.empty_title), stringResource(R.string.empty_sleep), stringResource(R.string.open_ring), onRing) }; return }
    val breath = snap.nights.dropLast(1).mapNotNull { it.breathsPerMin }.ifEmpty { null }?.average()
    val naps = snap.naps.filter { it.date == n.date }
    Page(stringResource(R.string.tab_sleep), stringResource(R.string.night_of, dayMonth(n.date)), trailing = {
        Column(horizontalAlignment = Alignment.End) { T(Scores.sleep(n).toString(), style = Type.figure); T(stringResource(R.string.score), style = Type.small, color = c.muted) }
    }, second = {
        Panel(Modifier.enter(3)) {
            Heading(stringResource(R.string.stages))
            T(stringResource(when { snap.sample -> R.string.sample_data; n.source == StageSource.RING -> R.string.stages_ring; n.source == StageSource.ESTIMATE -> R.string.stages_estimate; else -> R.string.stages_none }), Modifier.padding(bottom = 10.dp), Type.small, c.muted)
            if (n.source != StageSource.NONE)
            for (st in listOf(Stage.DEEP, Stage.LIGHT, Stage.REM)) Row(Modifier.fillMaxWidth().padding(vertical = 6.dp).semantics(true) {}, Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                T(stringResource(stageName(st)), Modifier.width(76.dp), maxLines = 1)
                Bar(n.minutesOf(st) / n.asleepMin.coerceAtLeast(1).toFloat(), c.stage(st), Modifier.weight(1f), 12.dp)
                T(duration(n.minutesOf(st)), Modifier.widthIn(min = 78.dp), align = androidx.compose.ui.text.style.TextAlign.End, maxLines = 1)
            }
        }
        Panel(Modifier.enter(4), PaddingValues(20.dp, 8.dp)) {
            val none = "–"
            if (n.spo2 != null || n.oxygenShift == null) MetricRow(stringResource(R.string.spo2), stringResource(R.string.spo2_detail), n.spo2?.let { number(it) } ?: none, if (n.spo2 != null) "%" else "")
            else MetricRow(stringResource(R.string.spo2), stringResource(R.string.oxygen_detail), stringResource(when (n.oxygenShift) { OxygenShift.LOWER -> R.string.oxygen_lower; OxygenShift.HIGHER -> R.string.oxygen_higher; else -> R.string.oxygen_usual }), "")
            Rule()
            if (n.breathsPerMin != null || Feature.BREATHING in ring.features) { MetricRow(stringResource(R.string.breathing), breath?.let { stringResource(R.string.usual_value, number(it, 1)) } ?: stringResource(R.string.night_average), n.breathsPerMin?.let { number(it, 1) } ?: none, stringResource(R.string.per_min)); Rule() }
            val unit = if (s.fahrenheit) "°F" else "°C"
            val delta = n.tempDeltaC; val temp = n.tempC
            if (delta != null) MetricRow(stringResource(R.string.temperature), stringResource(R.string.temperature_detail), number(if (s.fahrenheit) delta * 1.8 else delta, 1, true), unit)
            else MetricRow(stringResource(R.string.temperature), stringResource(R.string.temperature_learning), temp?.let { number(if (s.fahrenheit) it * 1.8 + 32 else it, 1) } ?: none, unit)
            for (nap in naps) { Rule(); MetricRow(stringResource(R.string.nap), "${nap.start.format(timeFormatter())} – ${nap.end.format(timeFormatter())}", duration(nap.asleepMin), "") }
        }
    }) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 6.dp).enter(1)) {
            Row { T("${n.asleepMin / 60}", Modifier.alignByBaseline(), Type.hero); T(" h ", Modifier.alignByBaseline(), Type.value); T("%02d".format(n.asleepMin % 60), Modifier.alignByBaseline(), Type.hero); T(" min", Modifier.alignByBaseline(), Type.value) }
            T(stringResource(R.string.asleep_of, duration(n.inBedMin)), Modifier.padding(top = 4.dp), color = c.muted)
        }
        if (n.source != StageSource.NONE) Hypnogram(n, Modifier.padding(horizontal = 6.dp).enter(2))
    }
}

@Composable
private fun Pulse(bpm: Int?, modifier: Modifier = Modifier) {
    val c = halo
    val still = LocalReduceMotion.current
    val beat = if (still || bpm == null) 0f else rememberInfiniteTransition(label = "beat").animateFloat(0f, 1f, infiniteRepeatable(tween(60_000 / max(30, bpm), easing = LinearEasing)), label = "beat").value
    Box(modifier.height(290.dp), Alignment.Center) {
        Canvas(Modifier.matchParentSize()) {
            // Two rings leave the centre with every beat, and the disc swells with it.
            val r = min(92.dp.toPx(), size.minDimension / 3.1f)
            val swell = 1f + .055f * kotlin.math.exp(-((beat - .12f) / .09f) * ((beat - .12f) / .09f)) + .025f * kotlin.math.exp(-((beat - .36f) / .1f) * ((beat - .36f) / .1f))
            for (o in listOf(0f, .5f)) { val p = (beat + o) % 1f; drawCircle(c.heart.copy(alpha = (1 - p) * .38f), r * (1f + p * .5f), style = Stroke(2.dp.toPx())) }
            drawCircle(c.heart, r * swell)
        }
        val on = Color(ColorMath.onColor(c.heart.toArgb()))
        Column(Modifier.semantics(true) {}, horizontalAlignment = Alignment.CenterHorizontally) { T(bpm?.toString() ?: "–", style = Type.giant, color = on); T(stringResource(R.string.bpm), style = Type.strong, color = on) }
    }
}

@Composable
fun HeartScreen(snap: Snapshot, s: AppSettings, ring: RingState, vm: AppViewModel, onPressure: () -> Unit) {
    val c = halo
    val recent = remember(snap) { snap.nights.filter { it.hrvMs != null }.takeLast(14) }
    val values = remember(recent) { recent.map { it.hrvMs!!.toDouble() } }
    val range = remember(snap) { Scores.usualRange(snap.nights.dropLast(1).mapNotNull { it.hrvMs?.toDouble() }) }
    val live = ring.op == RingOp.LIVE
    val ask = rememberRingAction()
    val view = LocalView.current
    // Two minutes without touching anything: the screen going off would end it.
    DisposableEffect(ring.byHand) { view.keepScreenOn = ring.byHand; onDispose { view.keepScreenOn = false } }
    LifecycleStartEffect(Unit) { onStopOrDispose { vm.leftHeart() } }
    val time = timeFormatter()
    val latest = snap.day.heart.lastOrNull()?.let { LocalTime.MIDNIGHT.plusMinutes(it.minute.toLong()).format(time) }
    val subtitle = when { snap.sample -> stringResource(R.string.heart_sample); ring.liveBpm != null -> stringResource(R.string.heart_live); live -> stringResource(R.string.heart_waiting); latest != null -> stringResource(R.string.heart_last, latest); else -> null }
    var at by remember { mutableStateOf<Int?>(null) }
    Page(stringResource(R.string.tab_heart), subtitle, trailing = { SampleTag(snap) }, second = {
        if (values.size > 1) Panel(Modifier.enter(3)) {
            Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                Heading(stringResource(R.string.hrv_nights, recent.size))
                val i = at
                T(if (i != null) stringResource(R.string.point_ms, dayMonth(recent[i].date), recent[i].hrvMs!!) else range?.let { stringResource(R.string.usual_range, it.start.roundToInt(), it.endInclusive.roundToInt()) }.orEmpty(), style = Type.small, color = c.muted)
            }
            TrendLine(values, c.heart, Modifier.padding(top = 10.dp), range, description = stringResource(R.string.hrv_nights, recent.size)) { at = it }
        }
        Panel(Modifier.enter(4).press(label = stringResource(R.string.pressure_title), onClick = onPressure)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Glyph(Icons.Pressure, c.heart)
                Column(Modifier.weight(1f)) { T(stringResource(R.string.pressure_title), style = Type.strong); T(patternText(snap, s, ring), style = Type.small, color = c.muted) }
                Glyph(Icons.Next, c.muted, 20.dp)
            }
        }
    }) {
        Hero({ Pulse(ring.liveBpm ?: if (live) null else snap.lastBpm, it.enter(1)) }) { Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp).enter(2), Arrangement.spacedBy(14.dp)) {
            for ((l, v, u) in listOf<Triple<Int, Int?, Int>>(Triple(R.string.resting, snap.nights.lastOrNull()?.restingHr, R.string.bpm), Triple(R.string.max_today, snap.day.heart.filter { it.minute >= 0 }.maxOfOrNull { it.bpm }, R.string.bpm), Triple(R.string.hrv, snap.nights.lastOrNull()?.hrvMs, R.string.ms)))
                Column(Modifier.weight(1f).semantics(true) {}) { T(stringResource(l), style = Type.small, color = c.muted, maxLines = 1); Figure(v?.toString() ?: "–", stringResource(u)) }
        } }
        if (ring.known) { if (ring.kind == RingKind.OURA) MeasureNow(ring, vm, ask) else VitalsNow(ring, s, vm, ask) }
        if (Feature.STRESS in ring.features && snap.stress.isNotEmpty()) StressPanel(snap.stress)
        if (!live && ring.problem != null && ring.op == null) ProblemPanel(ring, vm)
    }
}

/** Measuring by hand: pulse, HRV and breathing in two minutes, and oxygen if the ring agrees. */
@Composable
private fun MeasureNow(ring: RingState, vm: AppViewModel, ask: (() -> Unit) -> Unit) {
    val c = halo
    val time = timeFormatter()
    @Composable
    fun at(ms: Long) = stringResource(R.string.heart_last, java.time.Instant.ofEpochMilli(ms).atZone(java.time.ZoneId.systemDefault()).toLocalTime().format(time))
    when (ring.op) {
        RingOp.LIVE, RingOp.OXYGEN -> Panel {
            val oxygen = ring.op == RingOp.OXYGEN
            Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                Heading(stringResource(if (!ring.linked) R.string.op_looking else if (oxygen) R.string.oxygen_measuring else R.string.live_measuring), Modifier.weight(1f))
                if (oxygen) Figure(ring.liveOxygen?.toString() ?: "–", "%")
            }
            T(stringResource(if (oxygen) R.string.oxygen_still else R.string.live_still), Modifier.padding(top = 6.dp, bottom = 14.dp), Type.small, c.muted)
            ring.progress?.let { Bar(it, if (oxygen) c.oxygen else c.heart) ; Spacer(Modifier.height(14.dp)) }
            SoftButton(stringResource(R.string.stop), Modifier.fillMaxWidth(), vm::cancel)
        }
        null -> {
            SoftButton(stringResource(R.string.live_start), Modifier.fillMaxWidth()) { ask { vm.live() } }
            SoftButton(stringResource(R.string.oxygen_start), Modifier.fillMaxWidth()) { ask { vm.oxygen() } }
        }
        else -> T(ringStatus(ring), Modifier.fillMaxWidth().padding(6.dp), color = c.muted)
    }
    ring.reading?.takeIf { ring.op != RingOp.LIVE }?.let { (r, ms) ->
        Panel(padding = PaddingValues(20.dp, 8.dp)) {
            MetricRow(stringResource(R.string.live_pulse), at(ms), r.bpm.toString(), stringResource(R.string.bpm)); Rule()
            MetricRow(stringResource(R.string.hrv), stringResource(if (r.hrvMs != null) R.string.live_hrv_d else R.string.live_uneven), r.hrvMs?.toString() ?: "–", stringResource(R.string.ms)); Rule()
            MetricRow(stringResource(R.string.breathing), stringResource(if (r.breathsPerMin != null) R.string.estimated else R.string.live_uneven), r.breathsPerMin?.let { number(it, 0) } ?: "–", stringResource(R.string.per_min))
        }
    }
    ring.oxygen?.takeIf { ring.op != RingOp.OXYGEN }?.let { o ->
        Panel {
            if (o.percent != null) {
                MetricRow(stringResource(R.string.spo2), at(o.at), o.percent.toString(), "%")
                T(stringResource(R.string.oxygen_not_medical), style = Type.small, color = c.muted)
            } else {
                Heading(stringResource(if (o.refused) R.string.oxygen_refused else R.string.oxygen_silent))
                T(stringResource(if (o.refused) R.string.oxygen_refused_d else R.string.oxygen_silent_d), Modifier.padding(top = 6.dp), color = c.muted)
                T(stringResource(R.string.oxygen_code, o.code), Modifier.padding(top = 10.dp), Type.small, c.muted)
            }
        }
    }
}

/** For rings that measure one thing at a time: each one with its last result, and a touch measures it again. */
@Composable
private fun VitalsNow(ring: RingState, s: AppSettings, vm: AppViewModel, ask: (() -> Unit) -> Unit) {
    val c = halo
    val time = timeFormatter()
    @Composable
    fun name(v: Vital) = stringResource(when (v) { Vital.PULSE -> R.string.live_pulse; Vital.OXYGEN -> R.string.m_oxygen; Vital.HRV -> R.string.hrv; Vital.STRESS -> R.string.stress; Vital.TEMPERATURE -> R.string.temperature })
    @Composable
    fun unit(v: Vital) = when (v) { Vital.PULSE -> stringResource(R.string.bpm); Vital.OXYGEN -> "%"; Vital.HRV -> stringResource(R.string.ms); Vital.STRESS -> "/100"; Vital.TEMPERATURE -> if (s.fahrenheit) "°F" else "°C" }
    val now = ring.vital
    if (now != null) Panel {
        Heading(if (ring.linked) stringResource(R.string.vital_measuring, name(now)) else stringResource(R.string.op_looking))
        T(stringResource(R.string.vital_still), Modifier.padding(top = 6.dp, bottom = 14.dp), Type.small, c.muted)
        ring.progress?.let { Bar(it, if (now == Vital.OXYGEN || now == Vital.TEMPERATURE) c.oxygen else c.heart); Spacer(Modifier.height(14.dp)) }
        SoftButton(stringResource(R.string.stop), Modifier.fillMaxWidth(), vm::cancel)
    } else if (ring.op != null) T(ringStatus(ring), Modifier.fillMaxWidth().padding(6.dp), color = c.muted)
    Panel(padding = PaddingValues(20.dp, 14.dp)) {
        Heading(stringResource(R.string.live_start), Modifier.padding(bottom = 4.dp))
        Vital.entries.filter { it.feature in ring.features }.forEachIndexed { i, v ->
            if (i > 0) Rule()
            val r = ring.readings[v]
            val at = r?.let { java.time.Instant.ofEpochMilli(it.at).atZone(java.time.ZoneId.systemDefault()).toLocalTime().format(time) }
            Row(Modifier.fillMaxWidth().press(label = stringResource(R.string.vital_measure, name(v)), enabled = ring.op == null) { ask { vm.vital(v) } }.padding(vertical = 12.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    T(name(v), style = Type.strong)
                    T(if (r == null) stringResource(R.string.vital_touch) else if (r.value == null) stringResource(R.string.vital_none, at!!) else stringResource(R.string.heart_last, at!!), style = Type.small, color = c.muted)
                }
                val value = r?.value
                if (value != null) Figure(number(if (v == Vital.TEMPERATURE && s.fahrenheit) value * 1.8 + 32 else value, if (v == Vital.TEMPERATURE) 1 else 0), unit(v)) else Glyph(Icons.Next, c.muted, 18.dp)
            }
        }
        T(stringResource(R.string.vital_note), Modifier.padding(top = 8.dp, bottom = 4.dp), Type.small, c.muted)
    }
}

@Composable
private fun StressPanel(day: List<HrSample>) {
    val c = halo
    val time = timeFormatter()
    var at by remember(day) { mutableStateOf<Int?>(null) }
    val shown = day[at ?: day.lastIndex]
    Panel {
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) { Heading(stringResource(R.string.stress)); T(stringResource(R.string.heart_last, LocalTime.MIDNIGHT.plusMinutes(shown.minute.toLong()).format(time)), style = Type.small, color = c.muted) }
            Figure(shown.bpm.toString(), "/100")
        }
        if (day.size > 1) TrendLine(day.map { it.bpm.toDouble() }, c.heart, Modifier.padding(top = 10.dp), description = stringResource(R.string.stress)) { at = it }
        T(stringResource(R.string.stress_d), Modifier.padding(top = 10.dp), Type.small, c.muted)
    }
}

@Composable
fun ActivityScreen(snap: Snapshot, s: AppSettings) {
    val c = halo
    val d = snap.day
    val time = timeFormatter()
    val from = 6; val to = 23
    val hours = remember(d) { (from..to).map { h -> d.movement.subList(h * 4, h * 4 + 4).sum() } }
    var at by remember { mutableStateOf<Int?>(null) }
    Page(stringResource(R.string.tab_activity), "${weekday(d.date)}, ${dayMonth(d.date)}", trailing = { SampleTag(snap) }, second = {
        for (w in d.workouts) Panel(Modifier.enter(4)) {
            Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) { Heading(stringResource(R.string.workout_walk)); T(LocalTime.MIDNIGHT.plusMinutes(w.startMinute.toLong()).format(time), color = c.muted) }
            T(stringResource(if (snap.sample) R.string.workout_auto else R.string.workout_estimated), Modifier.padding(bottom = 12.dp), Type.small, c.muted)
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp)) {
                val cells = listOf(w.minutes.toString() to stringResource(R.string.min), number(if (s.miles) w.km / KM_PER_MILE else w.km, 1) to (if (s.miles) "mi" else "km"), (w.paceSec?.let { pace(it, s.miles) } ?: "–") to (if (s.miles) "/mi" else "/km"), (w.avgHr?.toString() ?: "–") to stringResource(R.string.bpm))
                for ((v, u) in cells) Column(Modifier.weight(1f).semantics(true) {}) { T(v, style = Type.value, maxLines = 1); T(u, style = Type.small, color = c.muted) }
            }
        }
        Panel(Modifier.enter(5), PaddingValues(20.dp, 8.dp)) {
            MetricRow(stringResource(R.string.active_calories), stringResource(R.string.estimated), number(d.activeKcal), "kcal"); Rule()
            MetricRow(stringResource(R.string.active_minutes), stringResource(R.string.active_goal, Scores.ACTIVE_GOAL_MIN), number(d.activeMin), stringResource(R.string.min))
        }
    }) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 6.dp).enter(1)) {
            T(number((d.steps * rememberReveal()).roundToInt()), style = Type.giant.copy(fontSize = Type.hero.fontSize * 1.1f), maxLines = 1)
            T(stringResource(if (snap.counted) R.string.steps_counted else R.string.steps_of_goal, number(s.stepGoal)), Modifier.padding(top = 4.dp, bottom = 14.dp), color = c.muted)
            Bar(d.steps / s.stepGoal.toFloat(), c.activity, height = 14.dp)
        }
        Column(Modifier.fillMaxWidth().padding(horizontal = 6.dp).enter(2)) {
            Row(Modifier.fillMaxWidth().padding(bottom = 14.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                Heading(stringResource(R.string.movement_by_hour))
                at?.let { T(LocalTime.of(from + it, 0).format(time), style = Type.small, color = c.muted) }
            }
            Columns(hours, c.activity, description = stringResource(R.string.movement_by_hour)) { at = it }
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), Arrangement.SpaceBetween) { for (h in listOf(6, 12, 18, 23)) T(LocalTime.of(h, 0).format(time), style = Type.small, color = c.muted) }
        }
    }
}

private class Metric(val label: Int, val unit: String, val digits: Int, val color: Color, val points: List<Pair<LocalDate, Double>>)

@Composable
fun TrendsScreen(snap: Snapshot, s: AppSettings, onBack: () -> Unit) {
    val c = halo
    var month by remember { mutableStateOf(false) }
    val days = if (month) 30 else 7
    val bpm = stringResource(R.string.bpm)
    fun nights(f: (Night) -> Number?) = snap.nights.mapNotNull { n -> f(n)?.let { n.date to it.toDouble() } }
    val metrics = remember(snap, s.fahrenheit, bpm) {
        listOf(
            Metric(R.string.sleep_time, "h", 1, c.sleep, nights { it.asleepMin / 60.0 }), Metric(R.string.resting, bpm, 0, c.heart, nights { it.restingHr }),
            Metric(R.string.hrv, "ms", 0, c.heart, nights { it.hrvMs }), Metric(R.string.steps, "", 0, c.activity, snap.days.map { it.date to it.steps.toDouble() }),
            Metric(R.string.active_calories, "kcal", 0, c.activity, snap.days.map { it.date to it.activeKcal.toDouble() }),
            Metric(R.string.spo2, "%", 0, c.oxygen, nights { it.spo2 }), Metric(R.string.breathing, "/min", 1, c.oxygen, nights { it.breathsPerMin }),
            Metric(R.string.temperature, if (s.fahrenheit) "°F" else "°C", 1, c.oxygen, nights { n -> n.tempDeltaC?.let { it * if (s.fahrenheit) 1.8 else 1.0 } }),
        )
    }
    val first = snap.day.date.minusDays(days - 1L)
    @Composable
    fun card(m: Metric, i: Int) {
        val shown = remember(days, m) { m.points.filter { it.first >= first } }
        if (shown.isNotEmpty()) Panel(Modifier.enter(i)) {
            var at by remember(shown) { mutableStateOf<Int?>(null) }
            val values = remember(shown) { shown.map { it.second } }
            val k = at
            Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) { Heading(stringResource(m.label)); T(if (k == null) stringResource(R.string.average) else dayMonth(shown[k].first), style = Type.small, color = c.muted) }
                Figure(number(if (k == null) values.average() else values[k], m.digits), m.unit)
            }
            TrendLine(values, m.color, Modifier.padding(top = 10.dp), Scores.usualRange(m.points.dropLast(1).map { it.second }), 92.dp, stringResource(m.label)) { at = it }
        }
    }
    Page(stringResource(R.string.trends), stringResource(R.string.trends_detail), onBack, { SampleTag(snap) }, second = { metrics.drop(3).forEachIndexed { i, m -> card(m, i + 4) } }) {
        Segments(listOf(stringResource(R.string.days_7), stringResource(R.string.days_30)), if (month) 1 else 0, Modifier.enter(1), halo.surface) { month = it == 1 }
        if (!snap.hasData) T(stringResource(R.string.empty_trends), Modifier.fillMaxWidth().padding(6.dp), color = c.muted)
        metrics.take(3).forEachIndexed { i, m -> card(m, i + 1) }
    }
}
