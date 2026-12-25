package com.gabrieli2806.gring.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.animation.*
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.gabrieli2806.gring.R
import com.gabrieli2806.gring.ui.theme.Type
import com.gabrieli2806.gring.ui.theme.halo

/** How a page should lay itself out in the current window and fold. */
sealed interface PageLayout {
    /** One column. */
    data object Single : PageLayout

    /** Side by side; [first] is the width of the left pane, which ends at the hinge when there is one. */
    data class SideBySide(val first: Dp, val hinge: Dp) : PageLayout

    /** Half folded on a table: the first part above the hinge, the rest below. */
    data class Tabletop(val top: Dp, val hinge: Dp) : PageLayout
}

val LocalPageLayout = compositionLocalOf<PageLayout> { PageLayout.Single }
val LocalDockSpace = compositionLocalOf { 0.dp }

/** Every screen is two groups of content. The fold decides whether they stack or sit on each side of the hinge. */
@Composable
fun Page(
    title: String, subtitle: String?, onBack: (() -> Unit)? = null, trailing: @Composable () -> Unit = {},
    second: (@Composable ColumnScope.() -> Unit)? = null, first: @Composable ColumnScope.() -> Unit,
) {
    val top = WindowInsets.safeDrawing.asPaddingValues().calculateTopPadding()
    val bottom = WindowInsets.safeDrawing.asPaddingValues().calculateBottomPadding() + LocalDockSpace.current + 20.dp
    val header: @Composable () -> Unit = {
        Row(Modifier.fillMaxWidth().padding(6.dp, 20.dp, 6.dp, 0.dp).enter(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            onBack?.let { RoundButton(Icons.Back, stringResource(R.string.back), onClick = it) }
            Column(Modifier.weight(1f)) {
                T(title, Modifier.semantics { heading() }, Type.title)
                subtitle?.let { T(it, Modifier.padding(top = 3.dp), Type.small, halo.muted) }
            }
            trailing()
        }
    }
    @Composable
    fun pane(modifier: Modifier, insetTop: Dp, insetBottom: Dp, body: @Composable ColumnScope.() -> Unit) = Column(
        modifier.verticalScroll(rememberScrollState()).padding(16.dp, insetTop, 16.dp, insetBottom), Arrangement.spacedBy(20.dp), Alignment.CenterHorizontally, body,
    )
    val layout = LocalPageLayout.current
    when {
        second == null || layout == PageLayout.Single -> Box(Modifier.fillMaxSize(), Alignment.TopCenter) {
            pane(Modifier.widthIn(max = 560.dp).fillMaxSize(), top, bottom) { header(); first(); second?.invoke(this) }
        }
        layout is PageLayout.SideBySide -> Row(Modifier.fillMaxSize()) {
            pane(Modifier.width(layout.first).fillMaxHeight(), top, bottom) { header(); first() }
            Spacer(Modifier.width(layout.hinge))
            pane(Modifier.weight(1f).fillMaxHeight(), top + 20.dp, bottom, second)
        }
        layout is PageLayout.Tabletop -> Column(Modifier.fillMaxSize()) {
            pane(Modifier.fillMaxWidth().height(layout.top), top, 12.dp) { header(); first() }
            Spacer(Modifier.height(layout.hinge))
            pane(Modifier.weight(1f).fillMaxWidth(), 16.dp, bottom, second)
        }
    }
}

/** The main drawing of a page with its figures below. On a half-folded table both fit above the hinge, side by side. */
@Composable
fun Hero(drawing: @Composable (Modifier) -> Unit, figures: @Composable () -> Unit) {
    val layout = LocalPageLayout.current
    if (layout is PageLayout.Tabletop) {
        val room = layout.top - WindowInsets.safeDrawing.asPaddingValues().calculateTopPadding() - 116.dp
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(28.dp), Alignment.CenterVertically) {
            drawing(Modifier.size(room.coerceAtLeast(180.dp)))
            Box(Modifier.weight(1f)) { figures() }
        }
    } else { drawing(Modifier.fillMaxWidth()); figures() }
}

/** A panel that comes up from the bottom. Tap outside or go back to close it. */
@Composable
fun BoxScope.Sheet(open: Boolean, onClose: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    BackHandler(open, onClose)
    AnimatedVisibility(open, Modifier.matchParentSize(), enter = fadeIn(tween(200)), exit = fadeOut(tween(220))) {
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = .55f)).clickable(remember { MutableInteractionSource() }, null, onClickLabel = stringResource(R.string.close), onClick = onClose))
    }
    AnimatedVisibility(
        open, Modifier.align(Alignment.BottomCenter), enter = slideInVertically(spring(dampingRatio = .82f, stiffness = 320f)) { it }, exit = slideOutVertically(tween(240)) { it },
    ) {
        Column(
            Modifier.widthIn(max = 520.dp).fillMaxWidth().clip(RoundedCornerShape(topStart = 34.dp, topEnd = 34.dp)).background(halo.surface)
                .clickable(remember { MutableInteractionSource() }, null) {}.verticalScroll(rememberScrollState()).imePadding().navigationBarsPadding().padding(22.dp, 12.dp, 22.dp, 22.dp),
            Arrangement.spacedBy(18.dp), Alignment.CenterHorizontally,
        ) { Box(Modifier.size(44.dp, 5.dp).clip(CircleShape).background(halo.muted.copy(alpha = .5f))); content() }
    }
}
