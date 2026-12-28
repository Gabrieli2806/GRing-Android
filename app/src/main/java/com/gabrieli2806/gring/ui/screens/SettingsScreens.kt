package com.gabrieli2806.gring.ui.screens

import android.content.ClipData
import android.content.Intent
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import com.gabrieli2806.gring.AppViewModel
import com.gabrieli2806.gring.BuildConfig
import com.gabrieli2806.gring.R
import com.gabrieli2806.gring.settings.AppSettings
import com.gabrieli2806.gring.ring.Measure
import com.gabrieli2806.gring.ring.RingState
import com.gabrieli2806.gring.settings.Language
import com.gabrieli2806.gring.settings.ThemeMode
import com.gabrieli2806.gring.shared.*
import com.gabrieli2806.gring.ui.Edit
import com.gabrieli2806.gring.ui.components.*
import com.gabrieli2806.gring.ui.theme.*
import java.time.Instant
import java.time.ZoneId
import kotlin.math.roundToInt
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** The ring itself, turning slowly under the light. */
@Composable
fun RingArt(size: Dp, modifier: Modifier = Modifier, searching: Boolean = false, battery: Int? = null) {
    val fill by animateFloatAsState((battery ?: 0) / 100f, tween(1200, easing = HaloEase), label = "battery")
    val c = halo
    val still = LocalReduceMotion.current
    val turn = if (still) 0f else rememberInfiniteTransition(label = "ring").animateFloat(0f, 360f, infiniteRepeatable(tween(14_000, easing = LinearEasing)), label = "turn").value
    val wave = if (still || !searching) 0f else rememberInfiniteTransition(label = "wave").animateFloat(0f, 1f, infiniteRepeatable(tween(2_600, easing = LinearEasing)), label = "wave").value
    Canvas(modifier.size(size)) {
        val r = this.size.width * if (searching) .33f else if (battery != null) .385f else .43f; val w = r * .26f
        if (battery != null) {
            val b = this.size.width * .47f; val box = androidx.compose.ui.geometry.Size(2 * b, 2 * b); val at = Offset(center.x - b, center.y - b); val line = Stroke(this.size.width * .032f, cap = StrokeCap.Round)
            drawArc(c.raised, 0f, 360f, false, at, box, style = line)
            drawArc(if (battery <= 15) c.danger else c.accent, -90f, 360f * fill, false, at, box, style = line)
        }
        if (searching && !still) for (o in listOf(0f, .5f)) { val p = (wave + o) % 1f; drawCircle(c.accent.copy(alpha = (1 - p) * .4f), r * (1.12f + p * .4f), style = Stroke(1.5.dp.toPx())) }
        drawCircle(lerp(c.bg, Color.Black, if (c.dark) .5f else .08f), r - w)
        rotate(turn) { drawCircle(Brush.sweepGradient(c.metal, center), r - w / 2, style = Stroke(w)) }
        drawCircle(lerp(c.accent, Color.Black, .72f), r - w - w * .12f, style = Stroke(w * .24f))
        val dot = w * .13f
        listOf(Color(0xFF5BD08A), Color(0xFFE0524C), Color(0xFF5BD08A)).forEachIndexed { i, col -> drawCircle(col, dot, Offset(center.x + (i - 1) * dot * 5f, center.y - r + w * 1.12f)) }
    }
}

@Composable
private fun Swatch(name: String, color: Color, on: Boolean, modifier: Modifier = Modifier, brush: Brush? = null, onClick: () -> Unit) {
    val c = halo
    val grow by animateFloatAsState(if (on) 1f else 0f, spring(dampingRatio = .5f, stiffness = 420f), label = "swatch")
    val tick = rememberTick()
    Column(modifier.selectable(on, remember { MutableInteractionSource() }, null, role = Role.RadioButton) { tick(true); onClick() }.padding(vertical = 6.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Canvas(Modifier.size(50.dp)) {
            val r = this.size.width / 2
            if (brush != null) drawCircle(brush, r * (1 - .24f * grow)) else drawCircle(color, r * (1 - .24f * grow))
            if (grow > .01f) drawCircle(c.ink, r - 1.5.dp.toPx(), alpha = grow.coerceIn(0f, 1f), style = Stroke(2.5.dp.toPx()))
        }
        T(name, style = Type.small, color = if (on) c.ink else c.muted, align = TextAlign.Center, maxLines = 1)
    }
}

/** A value with a button on each side. Hold one to go faster. */
@Composable
private fun StepRow(title: String, value: String, onStep: (Int) -> Unit) = Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
    Column(Modifier.weight(1f)) { T(title, style = Type.small, color = halo.muted); T(value, style = Type.value, maxLines = 1) }
    HoldButton(Icons.Minus, stringResource(R.string.less)) { onStep(-1) }
    HoldButton(Icons.Plus, stringResource(R.string.more)) { onStep(1) }
}

@Composable
private fun HoldButton(icon: ImageVector, description: String, onStep: () -> Unit) {
    val step by rememberUpdatedState(onStep)
    val tick = rememberTick()
    Box(
        Modifier.size(48.dp).clip(CircleShape).background(halo.raised).semantics { role = Role.Button; contentDescription = description; onClick { step(); true } }.pointerInput(Unit) {
            coroutineScope {
                awaitEachGesture {
                    awaitFirstDown().consume(); tick(true); step()
                    val repeat = launch { delay(420); while (true) { step(); delay(70) } }
                    waitForUpOrCancellation(); repeat.cancel()
                }
            }
        }, Alignment.Center,
    ) { Glyph(icon) }
}

/** A strip with every hue. It reports while dragging and once more when the finger lifts. */
@Composable
private fun HueStrip(hue: Float, onChange: (Float, Boolean) -> Unit) {
    val c = halo
    val name = stringResource(R.string.accent_custom)
    val colors = remember { (0..12).map { Color(ColorMath.hsl(it * 30f)) } }
    Canvas(
        Modifier.fillMaxWidth().height(48.dp).semantics { contentDescription = name; progressBarRangeInfo = ProgressBarRangeInfo(hue, 0f..360f); setProgress { onChange(it, true); true } }
            .pointerInput(Unit) {
                awaitEachGesture {
                    val d = awaitFirstDown(); d.consume()
                    fun at(x: Float) = (x / size.width).coerceIn(0f, 1f) * 359f
                    var h = at(d.position.x); onChange(h, false)
                    horizontalDrag(d.id) { it.consume(); h = at(it.position.x); onChange(h, false) }
                    onChange(h, true)
                }
            },
    ) {
        val h = 28.dp.toPx(); val y = (size.height - h) / 2
        drawRoundRect(Brush.horizontalGradient(colors), Offset(0f, y), androidx.compose.ui.geometry.Size(size.width, h), CornerRadius(h / 2))
        val x = (hue / 359f * size.width).coerceIn(18.dp.toPx(), size.width - 18.dp.toPx())
        drawCircle(c.surface, 21.dp.toPx(), Offset(x, center.y)); drawCircle(c.ink, 18.dp.toPx(), Offset(x, center.y)); drawCircle(Color(ColorMath.hsl(hue)), 14.dp.toPx(), Offset(x, center.y))
    }
}

@Composable
fun SettingsScreen(snap: Snapshot, s: AppSettings, vm: AppViewModel, onWidget: () -> Unit, onBack: () -> Unit) {
    val edit: Edit = vm::edit
    val activity = androidx.activity.compose.LocalActivity.current
    val table = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { it?.let(vm::saveTable) }
    val raw = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/vnd.sqlite3")) { it?.let(vm::saveRaw) }
    val c = halo
    val context = LocalContext.current
    val links = LocalUriHandler.current
    val scope = rememberCoroutineScope()
    val custom = s.accent.startsWith("#")
    var hue by rememberSaveable { mutableFloatStateOf(210f) }
    LaunchedEffect(Unit) { if (custom) { val hsv = FloatArray(3); android.graphics.Color.colorToHSV(Accents.argb(context, s.accent), hsv); hue = hsv[0] } }
    Page(stringResource(R.string.settings), stringResource(R.string.settings_detail), onBack, second = {
        Panel(Modifier.enter(3), PaddingValues(20.dp, 14.dp)) {
            Heading(stringResource(R.string.units))
            ToggleRow(stringResource(R.string.use_fahrenheit), s.fahrenheit) { v -> edit { setFahrenheit(v) } }; Rule()
            ToggleRow(stringResource(R.string.use_miles), s.miles) { v -> edit { setMiles(v) } }; Rule()
            ToggleRow(stringResource(R.string.haptics), s.haptics, detail = stringResource(R.string.haptics_detail)) { v -> edit { setHaptics(v) } }; Rule()
            Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) { T(stringResource(R.string.step_goal)); T(number(s.stepGoal), style = Type.value) }
                RoundButton(Icons.Minus, stringResource(R.string.less)) { edit { setStepGoal(s.stepGoal - 500) } }
                RoundButton(Icons.Plus, stringResource(R.string.more)) { edit { setStepGoal(s.stepGoal + 500) } }
            }
        }
        Panel(Modifier.enter(4), PaddingValues(20.dp, 14.dp)) {
            Heading(stringResource(R.string.about_you))
            T(stringResource(R.string.about_you_detail), Modifier.padding(top = 2.dp, bottom = 6.dp), Type.small, c.muted)
            val p = s.profile
            val feet = (p.heightCm / 2.54).roundToInt()
            StepRow(stringResource(R.string.weight), if (s.miles) "${(p.weightKg * 2.20462).roundToInt()} lb" else "${p.weightKg} kg") { d -> edit { setProfile(p.copy(weightKg = p.weightKg + d)) } }; Rule()
            StepRow(stringResource(R.string.height), if (s.miles) "${feet / 12}′ ${feet % 12}″" else "${p.heightCm} cm") { d -> edit { setProfile(p.copy(heightCm = p.heightCm + d)) } }; Rule()
            val year = java.time.LocalDate.now().year
            StepRow(stringResource(R.string.birth_year), p.birthYear?.toString() ?: stringResource(R.string.not_set)) { d -> edit { setProfile(p.copy(birthYear = ((p.birthYear ?: 1990) + if (p.birthYear == null) 0 else d).coerceIn(year - 100, year - 14))) } }
        }
        Panel(Modifier.enter(5), PaddingValues(20.dp, 14.dp)) {
            Heading(stringResource(R.string.widget))
            T(stringResource(R.string.widget_detail), Modifier.padding(top = 2.dp, bottom = 12.dp), Type.small, c.muted)
            SoftButton(stringResource(R.string.widget_choose), Modifier.fillMaxWidth(), onWidget)
        }
        if (!snap.sample) Panel(Modifier.enter(5), PaddingValues(20.dp, 14.dp)) {
            Heading(stringResource(R.string.your_data))
            T(stringResource(R.string.your_data_detail), Modifier.padding(top = 2.dp, bottom = 12.dp), Type.small, c.muted)
            val day = java.time.LocalDate.now()
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp)) { SoftButton(stringResource(R.string.save_table), Modifier.weight(1f)) { table.launch("GRing-$day.csv") }; SoftButton(stringResource(R.string.save_raw), Modifier.weight(1f)) { raw.launch("GRing-$day.db") } }
        }
        Panel(Modifier.enter(5), PaddingValues(20.dp, 14.dp)) {
            Heading(stringResource(R.string.log))
            T(stringResource(R.string.log_detail), Modifier.padding(top = 2.dp, bottom = 12.dp), Type.small, c.muted)
            SoftButton(stringResource(R.string.log_share), Modifier.fillMaxWidth()) {
                scope.launch {
                    val uri = vm.logFile() ?: return@launch
                    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    // The clip is what gives the chooser the permission too.
                    send.clipData = ClipData.newRawUri(null, uri)
                    runCatching { context.startActivity(Intent.createChooser(send, null)) }
                }
            }
        }
        Panel(Modifier.enter(6)) {
            T(stringResource(R.string.app_name), style = Type.title)
            T(stringResource(R.string.version, BuildConfig.VERSION_NAME), style = Type.small, color = c.muted)
            T(stringResource(R.string.created_by), Modifier.padding(top = 10.dp))
            for ((l, u) in listOf(R.string.about_discord to "https://discord.gg/s5w2HEGvdX", R.string.about_more to "https://g2806.net/apps")) {
                Spacer(Modifier.height(4.dp))
                Row(Modifier.fillMaxWidth().press { runCatching { links.openUri(u) } }.heightIn(min = 48.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) { T(stringResource(l), style = Type.strong); Glyph(Icons.Open, c.accent, 20.dp) }
            }
            T(stringResource(R.string.disclaimer), Modifier.padding(top = 10.dp), Type.small, c.muted)
        }
    }) {
        Panel(Modifier.enter(1)) {
            Heading(stringResource(R.string.theme), Modifier.padding(bottom = 12.dp))
            Segments(listOf(stringResource(R.string.theme_system), stringResource(R.string.theme_light), stringResource(R.string.theme_dark)), s.themeMode.ordinal) { i -> edit { setThemeMode(ThemeMode.entries[i]) } }
        }
        Panel(Modifier.enter(2)) {
            Heading(stringResource(R.string.language), Modifier.padding(bottom = 12.dp))
            // Each language by its own name, so anyone can find theirs.
            Segments(listOf(stringResource(R.string.theme_system), "English", "Español"), Language.TAGS.indexOf(Language.current(context))) { i -> activity?.let { Language.set(it, Language.TAGS[i]) } }
        }
        Panel(Modifier.enter(3)) {
            Heading(stringResource(R.string.main_color))
            T(stringResource(R.string.main_color_detail), Modifier.padding(top = 2.dp, bottom = 10.dp), Type.small, c.muted)
            val all = Accents.presets.map { Triple(it.id, stringResource(it.label), Color(it.argb)) } + if (Accents.systemAvailable) listOf(Triple(Accents.SYSTEM, stringResource(R.string.theme_system), Color(Accents.argb(context, Accents.SYSTEM)))) else emptyList()
            for (row in all.chunked(4)) Row(Modifier.fillMaxWidth()) {
                for ((id, name, color) in row) Swatch(name, color, s.accent == id, Modifier.weight(1f)) { edit { setAccent(id) } }
                repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
            }
            Row(Modifier.fillMaxWidth().padding(top = 12.dp), Arrangement.SpaceBetween) { T(stringResource(R.string.accent_custom), style = Type.strong); if (custom) Glyph(Icons.Check, c.accent, 20.dp) }
            HueStrip(hue) { h, done -> hue = h; if (done) edit { setAccent(Accents.custom(ColorMath.hsl(h))) } }
        }
    }
}

/** A picture of the idea, not a measurement: two pulse waves whose second bump sits in a different place. */
@Composable
private fun WaveArt(modifier: Modifier = Modifier) {
    val c = halo
    val reveal = rememberReveal(millis = 1600)
    Canvas(modifier.fillMaxWidth().height(120.dp)) {
        fun wave(bump: Float, high: Float) = Path().apply {
            var x = 0f
            while (x <= 1f) {
                val p = (x * 3) % 1f
                val v = .72f * kotlin.math.exp(-((p - .24f) / .1f) * ((p - .24f) / .1f)) + high * kotlin.math.exp(-((p - bump) / .12f) * ((p - bump) / .12f))
                val y = size.height * (.96f - v)
                if (x == 0f) moveTo(0f, y) else lineTo(x * size.width, y)
                x += .005f
            }
        }
        clipPath(Path().apply { addRect(androidx.compose.ui.geometry.Rect(0f, 0f, size.width * reveal, size.height)) }) {
            drawPath(wave(.52f, .28f), c.muted, style = Stroke(2.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 5.dp.toPx()))))
            drawPath(wave(.44f, .43f), c.heart, style = Stroke(3.dp.toPx(), join = StrokeJoin.Round, cap = StrokeCap.Round))
        }
    }
}

/** What the menu and the heart page say about the pattern. */
@Composable
fun patternText(snap: Snapshot, s: AppSettings, ring: RingState): String = when {
    Feature.PRESSURE !in ring.features && !snap.sample -> stringResource(R.string.pressure_cuff_only)
    !s.pressurePattern -> stringResource(R.string.pressure_off)
    snap.pattern.state == Pattern.State.CHANGED -> stringResource(R.string.pattern_changed_title)
    snap.pattern.state == Pattern.State.STEADY -> stringResource(R.string.pattern_steady_title)
    else -> stringResource(R.string.pattern_learning, snap.pattern.nights, Pattern.NEEDED)
}

@Composable
private fun PatternPanel(p: Pattern) {
    val c = halo
    val changed = p.state == Pattern.State.CHANGED
    Panel(Modifier.enter(2).then(if (changed) Modifier.border(1.5.dp, c.danger, RoundedCornerShape(28.dp)) else Modifier)) {
        when (p.state) {
            Pattern.State.LEARNING -> { Heading(stringResource(R.string.pattern_learning, p.nights, Pattern.NEEDED)); Bar(p.nights / Pattern.NEEDED.toFloat(), c.heart, Modifier.padding(vertical = 12.dp)); T(stringResource(R.string.pattern_learning_detail), style = Type.small, color = c.muted) }
            else -> {
                T(stringResource(if (changed) R.string.pattern_changed_title else R.string.pattern_steady_title), Modifier.semantics { heading() }, Type.heading, if (changed) c.danger else c.ink)
                T(stringResource(if (changed) R.string.pattern_changed else R.string.pattern_steady), Modifier.padding(top = 5.dp, bottom = 12.dp))
                // Zero is the baseline. The band is what counts as usual.
                TrendLine(p.recent.map { it.second }, c.heart, band = -2.0..2.0, height = 92.dp, description = stringResource(R.string.pattern_nights))
                T(stringResource(R.string.pattern_nights), Modifier.padding(top = 6.dp), Type.small, c.muted)
            }
        }
    }
}

@Composable
private fun Stepper(label: String, value: Int, range: IntRange, onChange: (Int) -> Unit) = Column(horizontalAlignment = Alignment.CenterHorizontally) {
    val tick = rememberTick()
    val now by rememberUpdatedState(value)
    val change by rememberUpdatedState(onChange)
    T(label, style = Type.small, color = halo.muted)
    // Drag sideways for large jumps; the buttons move one at a time.
    T(value.toString(), modifier = Modifier.width(140.dp).semantics { progressBarRangeInfo = ProgressBarRangeInfo(value.toFloat(), range.first.toFloat()..range.last.toFloat()); setProgress { change(it.toInt().coerceIn(range)); true } }
        .pointerInput(Unit) {
            awaitEachGesture {
                val d = awaitFirstDown(); d.consume(); val from = now; val x0 = d.position.x
                horizontalDrag(d.id) { it.consume(); val v = (from + ((it.position.x - x0) / 7.dp.toPx()).toInt()).coerceIn(range); if (v != now) { tick(false); change(v) } }
            }
        }, style = Type.hero, align = TextAlign.Center)
    Row(Modifier.padding(top = 10.dp), Arrangement.spacedBy(12.dp)) {
        RoundButton(Icons.Minus, stringResource(R.string.less)) { change((now - 1).coerceIn(range)) }
        RoundButton(Icons.Plus, stringResource(R.string.more)) { change((now + 1).coerceIn(range)) }
    }
}

@Composable
fun PressureScreen(snap: Snapshot, s: AppSettings, ring: RingState, vm: AppViewModel, onBack: () -> Unit) {
    val edit: Edit = vm::edit
    val notify = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    val c = halo
    val time = timeFormatter()
    var adding by rememberSaveable { mutableStateOf(false) }
    var sys by rememberSaveable { mutableIntStateOf(120) }
    var dia by rememberSaveable { mutableIntStateOf(80) }
    val advice = Cuff.advice(s.cuff)
    Box(Modifier.fillMaxSize()) {
        Page(stringResource(R.string.pressure_title), stringResource(R.string.pressure_detail), onBack, second = {
            if (advice != CuffAdvice.NONE) Panel(Modifier.border(1.5.dp, c.danger, RoundedCornerShape(28.dp))) {
                T(stringResource(if (advice == CuffAdvice.VERY_HIGH) R.string.cuff_very_high_title else R.string.cuff_high_title), Modifier.semantics { heading(); liveRegion = LiveRegionMode.Polite }, Type.heading, c.danger)
                T(stringResource(if (advice == CuffAdvice.VERY_HIGH) R.string.cuff_very_high else R.string.cuff_high), Modifier.padding(top = 5.dp))
            }
            Panel(Modifier.enter(4)) {
                Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) { Heading(stringResource(R.string.cuff_title)); T("mmHg", style = Type.small, color = c.muted) }
                if (s.cuff.isEmpty()) T(stringResource(R.string.cuff_empty), color = c.muted)
                for (r in s.cuff.take(10)) {
                    Rule()
                    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                        val at = Instant.ofEpochSecond(r.epochMinute * 60).atZone(ZoneId.systemDefault())
                        Column(Modifier.weight(1f)) { T(dayMonth(at.toLocalDate())); T(at.format(time), style = Type.small, color = c.muted) }
                        T("${r.systolic} / ${r.diastolic}", style = Type.value)
                        RoundButton(Icons.Trash, stringResource(R.string.delete), fill = Color.Transparent) { vm.removeCuff(r) }
                    }
                }
            }
            MainButton(stringResource(R.string.cuff_add), Modifier.enter(5)) { s.cuff.firstOrNull()?.let { sys = it.systolic; dia = it.diastolic }; adding = true }
        }) {
            if (Feature.PRESSURE !in ring.features) { Panel(Modifier.enter(1)) { T(stringResource(R.string.pressure_no_ring)) }; return@Page }
            Panel(Modifier.enter(1), PaddingValues(20.dp, 10.dp)) { ToggleRow(stringResource(R.string.pressure_switch), s.pressurePattern, detail = stringResource(R.string.pressure_switch_detail)) { v ->
                edit { setPressurePattern(v) }
                // The pattern needs the ring's raw recordings, which are off unless somebody asks for them.
                if (ring.known) vm.measure(Measure.WAVE, v)
                if (v && android.os.Build.VERSION.SDK_INT >= 33) notify.launch(android.Manifest.permission.POST_NOTIFICATIONS)
            } }
            if (s.pressurePattern) PatternPanel(snap.pattern)
            Panel(Modifier.enter(2)) {
                WaveArt()
                T(stringResource(R.string.pressure_wave), Modifier.padding(top = 10.dp), Type.small, c.muted)
                T(stringResource(R.string.pressure_how), Modifier.padding(top = 12.dp))
            }
        }
        Sheet(adding, { adding = false }) {
            Heading(stringResource(R.string.cuff_add))
            Row(Modifier.fillMaxWidth(), Arrangement.SpaceEvenly) {
                Stepper(stringResource(R.string.systolic), sys, Cuff.SYSTOLIC) { sys = it }
                Stepper(stringResource(R.string.diastolic), dia, Cuff.DIASTOLIC) { dia = it }
            }
            T(stringResource(R.string.cuff_drag), style = Type.small, color = c.muted, align = TextAlign.Center)
            MainButton(stringResource(R.string.save), enabled = Cuff.isPlausible(sys, dia)) { val r = CuffReading(System.currentTimeMillis() / 60_000, sys, dia); vm.addCuff(r); adding = false }
        }
    }
}

