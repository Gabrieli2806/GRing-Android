package com.gabrieli2806.gring.ui.components

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.gabrieli2806.gring.ui.theme.LocalReduceMotion
import com.gabrieli2806.gring.ui.theme.Type
import com.gabrieli2806.gring.ui.theme.halo
import kotlinx.coroutines.delay

/** Says that there is nothing to show yet, and what to do about it. */
@Composable
fun EmptyNote(title: String, detail: String, action: String, onClick: () -> Unit) = Panel(Modifier.enter(1), PaddingValues(22.dp, 24.dp)) {
    Heading(title)
    T(detail, Modifier.padding(top = 6.dp, bottom = 18.dp), color = halo.muted)
    MainButton(action, onClick = onClick)
}

@Composable
fun Field(value: String, label: String, modifier: Modifier = Modifier, onChange: (String) -> Unit) = Box(modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(halo.raised).heightIn(min = 58.dp).padding(18.dp, 14.dp), Alignment.CenterStart) {
    if (value.isEmpty()) T(label, color = halo.muted)
    BasicTextField(
        value, onChange, Modifier.fillMaxWidth().semantics { contentDescription = label }, singleLine = true, textStyle = Type.strong.copy(color = halo.ink), cursorBrush = SolidColor(halo.accent),
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, autoCorrectEnabled = false),
    )
}

/** Fills up when it knows how much is left; until then a light runs along it. */
@Composable
fun WorkBar(progress: Float?, modifier: Modifier = Modifier) {
    val c = halo
    val still = LocalReduceMotion.current
    val run = if (progress != null || still) 0f else rememberInfiniteTransition(label = "work").animateFloat(-.35f, 1f, infiniteRepeatable(tween(1300, easing = FastOutSlowInEasing)), label = "run").value
    val p by animateFloatAsState(progress ?: 0f, tween(400), label = "progress")
    Canvas(modifier.fillMaxWidth().height(8.dp).clip(CircleShape).semantics { progressBarRangeInfo = if (progress == null) ProgressBarRangeInfo.Indeterminate else ProgressBarRangeInfo(progress, 0f..1f) }) {
        drawRect(c.raised)
        val r = CornerRadius(size.height / 2)
        if (progress != null) drawRoundRect(c.accent, size = Size(size.width * p, size.height), cornerRadius = r)
        else drawRoundRect(c.accent, Offset(size.width * run, 0f), Size(size.width * .35f, size.height), r)
    }
}

/** A short message that leaves by itself. */
@Composable
fun BoxScope.Notice(text: Int?, onGone: () -> Unit) {
    var shown by remember { mutableIntStateOf(0) }
    LaunchedEffect(text) { if (text != null) { shown = text; delay(4500); onGone() } }
    AnimatedVisibility(text != null, Modifier.align(Alignment.TopCenter).safeDrawingPadding().padding(20.dp, 10.dp), enter = slideInVertically(spring(dampingRatio = .75f, stiffness = 380f)) { -it * 2 } + fadeIn(), exit = slideOutVertically(tween(240)) { -it * 2 } + fadeOut()) {
        Box(Modifier.widthIn(max = 460.dp).clip(RoundedCornerShape(24.dp)).background(halo.ink).padding(20.dp, 13.dp)) {
            if (shown != 0) T(stringResource(shown), Modifier.semantics { liveRegion = LiveRegionMode.Polite }, Type.strong, halo.bg, TextAlign.Center)
        }
    }
}
