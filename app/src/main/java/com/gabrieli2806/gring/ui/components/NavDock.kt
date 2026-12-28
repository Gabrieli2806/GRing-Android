package com.gabrieli2806.gring.ui.components

import androidx.annotation.StringRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.gabrieli2806.gring.R
import com.gabrieli2806.gring.ui.theme.LocalReduceMotion
import com.gabrieli2806.gring.ui.theme.Type
import com.gabrieli2806.gring.ui.theme.halo

enum class Tab(@StringRes val label: Int, val icon: ImageVector) {
    TODAY(R.string.tab_today, Icons.Today), SLEEP(R.string.tab_sleep, Icons.Sleep), HEART(R.string.tab_heart, Icons.Heart),
    ACTIVITY(R.string.tab_activity, Icons.Activity), MENU(R.string.tab_menu, Icons.Menu),
}

private fun <T> glide() = spring<T>(dampingRatio = .74f, stiffness = 380f)

/** The icon jumps a little when its tab is chosen. */
@Composable
private fun TabIcon(tab: Tab, on: Boolean, color: Color) {
    val still = LocalReduceMotion.current
    val pop = remember { Animatable(1f) }
    var seen by remember { mutableStateOf(false) }
    LaunchedEffect(on) {
        if (on && seen && !still) { pop.snapTo(.72f); pop.animateTo(1f, spring(dampingRatio = .38f, stiffness = 420f)) }
        seen = true
    }
    Glyph(tab.icon, color, 24.dp, Modifier.graphicsLayer { scaleX = pop.value; scaleY = pop.value; rotationZ = (1 - pop.value) * -28f })
}

@Composable
private fun Modifier.tab(on: Boolean, name: String, onClick: () -> Unit): Modifier {
    val tick = rememberTick()
    return selectable(on, remember { MutableInteractionSource() }, null, role = Role.Tab) { tick(true); onClick() }.semantics { contentDescription = name }
}

/** Floating dock for phones. Every tab keeps its name in sight, and a pill glides to the chosen one. */
@Composable
fun NavDock(selected: Tab, modifier: Modifier = Modifier, onSelect: (Tab) -> Unit) {
    val c = halo
    val shape = RoundedCornerShape(32.dp)
    BoxWithConstraints(
        modifier.widthIn(max = 460.dp).fillMaxWidth().shadow(if (c.dark) 18.dp else 10.dp, shape).clip(shape).background(c.raised)
            .border(1.dp, c.ink.copy(alpha = .07f), shape).padding(6.dp).height(58.dp),
    ) {
        val unit = maxWidth / Tab.entries.size
        val x by animateDpAsState(unit * selected.ordinal, glide(), label = "dock")
        Box(Modifier.offset { androidx.compose.ui.unit.IntOffset(x.roundToPx(), 0) }.width(unit).fillMaxHeight().clip(RoundedCornerShape(26.dp)).background(c.accent))
        Row(Modifier.fillMaxSize().selectableGroup()) { for (tab in Tab.entries) TabCell(tab, tab == selected, Modifier.weight(1f).fillMaxHeight()) { onSelect(tab) } }
    }
}

@Composable
private fun TabCell(tab: Tab, on: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val c = halo
    val name = stringResource(tab.label)
    val tint by animateColorAsState(if (on) c.onAccent else c.ink, tween(220), label = "tint")
    Column(modifier.tab(on, name, onClick), Arrangement.Center, Alignment.CenterHorizontally) {
        TabIcon(tab, on, tint)
        T(name, Modifier.padding(top = 3.dp).clearAndSetSemantics {}, Type.tab.copy(fontSize = Type.small.fontSize * .88f), tint, maxLines = 1)
    }
}

/** The same menu as a side rail, for an open foldable or a tablet. */
@Composable
fun NavRail(selected: Tab, modifier: Modifier = Modifier, itemHeight: Dp = 66.dp, onSelect: (Tab) -> Unit) {
    val c = halo
    val shape = RoundedCornerShape(30.dp)
    val y by animateDpAsState(itemHeight * selected.ordinal, glide(), label = "rail")
    Box(modifier.width(80.dp).clip(shape).background(c.raised).border(1.dp, c.ink.copy(alpha = .07f), shape).padding(6.dp).height(itemHeight * Tab.entries.size)) {
        Box(Modifier.offset(y = y).fillMaxWidth().height(itemHeight).clip(RoundedCornerShape(24.dp)).background(c.accent))
        Column(Modifier.selectableGroup()) {
            for (tab in Tab.entries) TabCell(tab, tab == selected, Modifier.fillMaxWidth().height(itemHeight)) { onSelect(tab) }
        }
    }
}
