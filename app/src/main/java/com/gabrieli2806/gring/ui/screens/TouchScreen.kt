package com.gabrieli2806.gring.ui.screens

import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.gabrieli2806.gring.AppViewModel
import com.gabrieli2806.gring.R
import com.gabrieli2806.gring.ring.RingOp
import com.gabrieli2806.gring.ring.RingState
import com.gabrieli2806.gring.shared.Feature
import com.gabrieli2806.gring.shared.TouchMode
import com.gabrieli2806.gring.ui.components.*
import com.gabrieli2806.gring.ui.theme.LocalReduceMotion
import com.gabrieli2806.gring.ui.theme.Type
import com.gabrieli2806.gring.ui.theme.halo

/** A ring with a finger that goes up and down on it. */
@Composable
fun TouchArt(modifier: Modifier) {
    val c = halo
    val go = if (LocalReduceMotion.current) .5f else rememberInfiniteTransition(label = "touch").animateFloat(0f, 1f, infiniteRepeatable(tween(1500, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "touch").value
    Canvas(modifier) {
        val h = size.height; val r = h * .4f; val line = h * .13f; val x = size.width / 2
        drawCircle(c.raised, r, Offset(x, h / 2), style = Stroke(line))
        val y = h * (.72f - .44f * go); val side = x + r
        drawCircle(c.accent.copy(alpha = .28f), h * .17f, Offset(side, y)); drawCircle(c.accent, h * .1f, Offset(side, y))
        for (up in listOf(-1, 1)) drawPath(Path().apply { val tip = h / 2 + up * h * .4f; val a = side + h * .3f; moveTo(a - h * .08f, tip - up * h * .08f); lineTo(a, tip); lineTo(a + h * .08f, tip - up * h * .08f) }, c.muted, style = Stroke(h * .045f, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

@Composable
private fun modeText(m: TouchMode): Pair<String, String> = when (m) {
    TouchMode.OFF -> stringResource(R.string.touch_off) to stringResource(R.string.touch_off_d)
    TouchMode.MUSIC -> stringResource(R.string.touch_music) to stringResource(R.string.touch_music_d)
    TouchMode.VIDEO -> stringResource(R.string.touch_video) to stringResource(R.string.touch_video_d)
    TouchMode.CAMERA -> stringResource(R.string.touch_camera) to stringResource(R.string.touch_camera_d)
    TouchMode.BOOK -> stringResource(R.string.touch_book) to stringResource(R.string.touch_book_d)
}

@Composable
fun touchStatus(r: RingState): String = r.touch?.takeIf { it != TouchMode.OFF }?.let { modeText(it).first } ?: stringResource(R.string.touch_detail)

/** What a finger on the ring controls. The ring keeps the choice and works without GRing. */
@Composable
fun TouchScreen(ring: RingState, vm: AppViewModel, onRing: () -> Unit, onBack: () -> Unit) {
    val c = halo
    val ask = rememberRingAction()
    val tick = rememberTick()
    Page(stringResource(R.string.touch_title), stringResource(R.string.touch_detail), onBack, second = {
        Panel(Modifier.enter(3)) { T(stringResource(R.string.touch_how)); T(stringResource(R.string.touch_battery), Modifier.padding(top = 12.dp), Type.small, c.muted) }
    }) {
        TouchArt(Modifier.enter(1).size(180.dp, 130.dp))
        if (!ring.known || Feature.TOUCH !in ring.features) Panel { Heading(stringResource(R.string.pc_needs_ring)); Spacer(Modifier.height(14.dp)); MainButton(stringResource(R.string.ring_connect), onClick = onRing) }
        else {
            Panel(Modifier.enter(2), PaddingValues(20.dp, 8.dp)) {
                (listOf(TouchMode.OFF) + TouchMode.entries.filter { it in ring.touches }).forEachIndexed { i, m ->
                    if (i > 0) Rule()
                    val on = (ring.touch ?: TouchMode.OFF) == m; val (title, detail) = modeText(m)
                    Row(
                        Modifier.fillMaxWidth().selectable(on, remember { MutableInteractionSource() }, null, enabled = ring.op == null, role = Role.RadioButton) { tick(true); ask { vm.touch(m) } }.padding(vertical = 12.dp),
                        Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) { T(title, style = Type.strong); T(detail, style = Type.small, color = c.muted) }
                        Box(Modifier.size(22.dp)) { if (on) Glyph(Icons.Check, c.accent, 22.dp) }
                    }
                }
            }
            if (ring.op == RingOp.TOUCH) { WorkBar(null); T(stringResource(R.string.touch_saving), Modifier.padding(horizontal = 6.dp), Type.small, c.muted) }
            else if (ring.op != null) T(ringStatus(ring), Modifier.padding(horizontal = 6.dp), color = c.muted)
        }
        if (ring.op == null) ProblemPanel(ring, vm)
    }
}
