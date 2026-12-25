package com.gabrieli2806.gring.ui.components

import android.view.HapticFeedbackConstants
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.gabrieli2806.gring.ui.theme.LocalHaptics
import com.gabrieli2806.gring.ui.theme.LocalReduceMotion
import com.gabrieli2806.gring.ui.theme.Type
import com.gabrieli2806.gring.ui.theme.halo
import kotlinx.coroutines.delay

val HaloEase = CubicBezierEasing(.16f, 1f, .3f, 1f)

@Composable
fun T(text: String, modifier: Modifier = Modifier, style: TextStyle = Type.body, color: Color = halo.ink, align: TextAlign = TextAlign.Unspecified, maxLines: Int = Int.MAX_VALUE) =
    BasicText(text, modifier, style.copy(color = color, textAlign = align), maxLines = maxLines, overflow = TextOverflow.Ellipsis)

@Composable
fun Heading(text: String, modifier: Modifier = Modifier) = T(text, modifier.semantics { heading() }, Type.heading)

@Composable
fun Glyph(icon: ImageVector, color: Color = halo.ink, size: Dp = 24.dp, modifier: Modifier = Modifier, description: String? = null) =
    Image(icon, description, modifier.size(size), colorFilter = ColorFilter.tint(color))

/** A short tick when the person's setting and Android's own allow it. */
@Composable
fun rememberTick(): (Boolean) -> Unit {
    val view = LocalView.current
    val on = LocalHaptics.current
    return remember(view, on) { { strong -> if (on) view.performHapticFeedback(if (strong) HapticFeedbackConstants.VIRTUAL_KEY else HapticFeedbackConstants.CLOCK_TICK) } }
}

@Composable
private fun rememberPress(source: MutableInteractionSource, to: Float = .965f): Float {
    val pressed by source.collectIsPressedAsState()
    val s by animateFloatAsState(if (pressed) to else 1f, spring(dampingRatio = .55f, stiffness = Spring.StiffnessMediumLow), label = "press")
    return s
}

/** Clickable with a springy press in place of a ripple. */
fun Modifier.press(role: Role = Role.Button, label: String? = null, enabled: Boolean = true, onClick: () -> Unit): Modifier = composed {
    val source = remember { MutableInteractionSource() }
    val scale = rememberPress(source)
    val tick = rememberTick()
    graphicsLayer { scaleX = scale; scaleY = scale }
        .clickable(source, null, enabled, label, role) { tick(true); onClick() }
}

/** Rises into place once, a little later for each [index]. */
fun Modifier.enter(index: Int = 0): Modifier = composed {
    val still = LocalReduceMotion.current
    val a = remember { Animatable(if (still) 1f else 0f) }
    LaunchedEffect(Unit) { if (a.value < 1f) { delay(index * 55L); a.animateTo(1f, tween(620, easing = HaloEase)) } }
    graphicsLayer { alpha = a.value; translationY = (1 - a.value) * 26.dp.toPx() }
}

/** Goes from 0 to 1 when the caller first appears, to draw charts in. */
@Composable
fun rememberReveal(key: Any? = Unit, millis: Int = 1100): Float {
    val still = LocalReduceMotion.current
    val a = remember(key) { Animatable(if (still) 1f else 0f) }
    LaunchedEffect(key) { a.animateTo(1f, tween(millis, easing = HaloEase)) }
    return a.value
}

@Composable
fun Panel(modifier: Modifier = Modifier, padding: PaddingValues = PaddingValues(20.dp, 18.dp), content: @Composable ColumnScope.() -> Unit) =
    Column(modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp)).background(halo.surface).padding(padding), content = content)

@Composable
fun MainButton(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    val alpha by animateFloatAsState(if (enabled) 1f else .4f, label = "enabled")
    Box(
        modifier.fillMaxWidth().press(enabled = enabled, onClick = onClick).graphicsLayer { this.alpha = alpha }
            .heightIn(min = 58.dp).clip(RoundedCornerShape(29.dp)).background(halo.accent).padding(20.dp, 14.dp), Alignment.Center,
    ) { T(text, style = Type.strong, color = halo.onAccent, align = TextAlign.Center) }
}

@Composable
fun SoftButton(text: String, modifier: Modifier = Modifier, onClick: () -> Unit) = Box(
    modifier.press(onClick = onClick).heightIn(min = 48.dp).clip(RoundedCornerShape(24.dp)).background(halo.raised).padding(18.dp, 10.dp), Alignment.Center,
) { T(text, style = Type.strong, align = TextAlign.Center) }

@Composable
fun RoundButton(icon: ImageVector, description: String, modifier: Modifier = Modifier, fill: Color = halo.raised, onClick: () -> Unit) = Box(
    modifier.press(label = description, onClick = onClick).size(48.dp).clip(CircleShape).background(fill), Alignment.Center,
) { Glyph(icon, description = description) }

/** The switch only draws; the row that holds it is what toggles. */
@Composable
fun Toggle(on: Boolean) {
    val x by animateDpAsState(if (on) 24.dp else 4.dp, spring(dampingRatio = .6f, stiffness = 500f), label = "knob")
    val track by animateColorAsState(if (on) halo.accent else halo.raised, label = "track")
    val knob by animateColorAsState(if (on) halo.onAccent else halo.muted, label = "knobColor")
    Box(Modifier.size(50.dp, 30.dp).clip(CircleShape).background(track)) { Box(Modifier.offset(x, 4.dp).size(22.dp).clip(CircleShape).background(knob)) }
}

@Composable
fun ToggleRow(title: String, on: Boolean, modifier: Modifier = Modifier, detail: String? = null, onChange: (Boolean) -> Unit) {
    val tick = rememberTick()
    Row(
        modifier.fillMaxWidth().toggleable(on, remember { MutableInteractionSource() }, null, role = Role.Switch) { tick(true); onChange(it) }.heightIn(min = 54.dp).padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Column(Modifier.weight(1f)) { T(title); detail?.let { T(it, style = Type.small, color = halo.muted) } }
        Toggle(on)
    }
}

/** One choice among a few, with a pill that slides to the chosen one. */
@Composable
fun Segments(options: List<String>, selected: Int, modifier: Modifier = Modifier, fill: Color = halo.raised, onSelect: (Int) -> Unit) {
    val tick = rememberTick()
    BoxWithConstraints(modifier.fillMaxWidth().height(52.dp).clip(RoundedCornerShape(26.dp)).background(fill).padding(4.dp)) {
        val w = maxWidth / options.size
        val x by animateDpAsState(w * selected, spring(dampingRatio = .72f, stiffness = 420f), label = "segment")
        Box(Modifier.offset(x).width(w).fillMaxHeight().clip(RoundedCornerShape(22.dp)).background(halo.accent))
        Row(Modifier.fillMaxSize()) {
            options.forEachIndexed { i, o ->
                val c by animateColorAsState(if (i == selected) halo.onAccent else halo.ink, label = "segmentText")
                Box(
                    Modifier.weight(1f).fillMaxHeight().selectable(i == selected, remember { MutableInteractionSource() }, null, role = Role.RadioButton) { if (i != selected) { tick(true); onSelect(i) } },
                    Alignment.Center,
                ) { T(o, style = Type.tab, color = c, maxLines = 1) }
            }
        }
    }
}

@Composable
fun Rule() = Box(Modifier.fillMaxWidth().height(1.dp).background(halo.raised))

/** A number with its unit in a smaller, quieter size. */
@Composable
fun Figure(value: String, unit: String, modifier: Modifier = Modifier, style: TextStyle = Type.figure) = Row(modifier) {
    T(value, Modifier.alignByBaseline(), style, maxLines = 1)
    if (unit.isNotEmpty()) T(" $unit", Modifier.alignByBaseline(), Type.small, halo.muted, maxLines = 1)
}

@Composable
fun MetricRow(title: String, detail: String, value: String, unit: String) = Row(
    Modifier.fillMaxWidth().padding(vertical = 11.dp).semantics(mergeDescendants = true) {}, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
) {
    Column(Modifier.weight(1f)) { T(title); T(detail, style = Type.small, color = halo.muted) }
    Figure(value, unit, style = Type.value)
}

@Composable
fun Bar(fraction: Float, color: Color, modifier: Modifier = Modifier, height: Dp = 6.dp) {
    val f = rememberReveal() * fraction.coerceIn(0f, 1f)
    Box(modifier.fillMaxWidth().height(height).clip(CircleShape).background(halo.raised)) { Box(Modifier.fillMaxWidth(f).fillMaxHeight().clip(CircleShape).background(color)) }
}
