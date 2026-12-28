package com.gabrieli2806.gring.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.window.layout.FoldingFeature
import com.gabrieli2806.gring.AppViewModel
import com.gabrieli2806.gring.settings.AppSettings
import com.gabrieli2806.gring.settings.SettingsRepository
import com.gabrieli2806.gring.shared.RingKind
import com.gabrieli2806.gring.shared.Snapshot
import com.gabrieli2806.gring.ui.components.*
import com.gabrieli2806.gring.ui.screens.*
import com.gabrieli2806.gring.ui.theme.halo

typealias Edit = (suspend SettingsRepository.() -> Unit) -> Unit

/** Pages opened from the menu or from another page. */
enum class Sub { TRENDS, PRESSURE, HEALTH, RING, SETTINGS, WIDGET, PC, AIR, SHUTTER, SCROLL, FIND, TOUCH }

private data class Place(val tab: Tab, val sub: Sub?)

/** Only seen when there is a lot of history to read. */
@Composable
fun Loading() {
    var slow by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { kotlinx.coroutines.delay(250); slow = true }
    Box(Modifier.fillMaxSize().background(halo.bg), Alignment.Center) { AnimatedVisibility(slow, enter = fadeIn(tween(300))) { RingArt(220.dp, searching = true) } }
}

@Composable
fun AppRoot(vm: AppViewModel, snap: Snapshot, settings: AppSettings, fold: FoldingFeature?, page: Sub?, onPage: () -> Unit) {
    val edit: Edit = vm::edit
    val ring by vm.ring.collectAsStateWithLifecycle()
    val rings by vm.rings.collectAsStateWithLifecycle()
    val link by vm.link.collectAsStateWithLifecycle()
    val pc by vm.pc.collectAsStateWithLifecycle()
    val notice by vm.notice.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableStateOf(Tab.TODAY) }
    var sub by rememberSaveable { mutableStateOf<Sub?>(null) }
    /** The widget's page opens from the menu and from Settings, and goes back to where it came from. */
    var fromSettings by rememberSaveable { mutableStateOf(false) }
    /** The person said that theirs is an Oura Ring, which is set up in its own way. */
    var setup by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(page) { if (page != null) { sub = page; onPage() } }
    BackHandler(sub != null || tab != Tab.TODAY) { if (sub == Sub.WIDGET && fromSettings) sub = Sub.SETTINGS else if (sub == Sub.FIND) sub = Sub.RING else if (sub != null) sub = null else tab = Tab.TODAY }

    BoxWithConstraints(Modifier.fillMaxSize().background(halo.bg)) {
        val density = LocalDensity.current
        // A rail would squeeze the left half next to the hinge, and would cross it on a table: there the dock is better.
        val split = fold != null && (fold.orientation == FoldingFeature.Orientation.VERTICAL && maxWidth < 840.dp || fold.orientation == FoldingFeature.Orientation.HORIZONTAL && fold.state == FoldingFeature.State.HALF_OPENED)
        val rail = maxWidth >= 600.dp && !split
        val start = WindowInsets.safeDrawing.asPaddingValues().calculateStartPadding(androidx.compose.ui.platform.LocalLayoutDirection.current)
        val railSpace = if (rail) start + 96.dp else 0.dp
        val layout = with(density) {
            when {
                fold != null && fold.orientation == FoldingFeature.Orientation.HORIZONTAL && fold.state == FoldingFeature.State.HALF_OPENED ->
                    PageLayout.Tabletop(fold.bounds.top.toDp(), fold.bounds.height().toDp())
                maxWidth >= 600.dp && fold != null && fold.orientation == FoldingFeature.Orientation.VERTICAL ->
                    PageLayout.SideBySide(fold.bounds.left.toDp() - railSpace, fold.bounds.width().toDp())
                maxWidth >= 700.dp -> PageLayout.SideBySide((maxWidth - railSpace) / 2, 0.dp)
                else -> PageLayout.Single
            }
        }
        CompositionLocalProvider(LocalPageLayout provides layout, LocalDockSpace provides if (rail) 0.dp else 86.dp) {
            AnimatedContent(
                Place(tab, sub), Modifier.fillMaxSize().padding(start = railSpace),
                transitionSpec = {
                    val deeper = targetState.sub != null && initialState.sub == null
                    val out = targetState.sub == null && initialState.sub != null
                    when {
                        deeper -> (slideInHorizontally(tween(420, easing = HaloEase)) { it / 3 } + fadeIn(tween(260))) togetherWith (scaleOut(tween(420, easing = HaloEase), .94f) + fadeOut(tween(200)))
                        out -> (scaleIn(tween(420, easing = HaloEase), .94f) + fadeIn(tween(260))) togetherWith (slideOutHorizontally(tween(300)) { it / 3 } + fadeOut(tween(200)))
                        else -> {
                            val d = if (targetState.tab.ordinal >= initialState.tab.ordinal) 1 else -1
                            (slideInHorizontally(tween(420, easing = HaloEase)) { d * it / 7 } + fadeIn(tween(240, 50))) togetherWith (slideOutHorizontally(tween(260)) { -d * it / 9 } + fadeOut(tween(130)))
                        }
                    } using null
                },
                label = "place",
            ) { place ->
                val back = { sub = null }
                when (place.sub) {
                    null -> when (place.tab) {
                        Tab.TODAY -> TodayScreen(snap, settings, ring, onTab = { tab = it }, onRing = { sub = Sub.RING })
                        Tab.SLEEP -> SleepScreen(snap, settings, ring) { sub = Sub.RING }
                        Tab.HEART -> HeartScreen(snap, settings, ring, vm, onPressure = { sub = Sub.PRESSURE })
                        Tab.ACTIVITY -> ActivityScreen(snap, settings)
                        Tab.MENU -> MenuScreen(snap, settings, ring, rings, link, pc, vm, onOpen = { fromSettings = false; setup = false; sub = it })
                    }
                    Sub.TRENDS -> TrendsScreen(snap, settings, back)
                    Sub.PRESSURE -> PressureScreen(snap, settings, ring, vm, back)
                    Sub.HEALTH -> HealthScreen(snap, settings, link, vm, back)
                    Sub.RING -> RingScreen(ring, rings, vm, setup, onSetup = { setup = true }, onFind = { sub = Sub.FIND }, onTouch = { sub = Sub.TOUCH }, back)
                    Sub.FIND -> FindRingScreen(vm, onChosen = { setup = it == RingKind.OURA; sub = Sub.RING }) { sub = Sub.RING }
                    Sub.TOUCH -> TouchScreen(ring, vm, onRing = { sub = Sub.RING }, back)
                    Sub.SETTINGS -> SettingsScreen(snap, settings, vm, { fromSettings = true; sub = Sub.WIDGET }, back)
                    Sub.PC -> PcScreen(ring, pc, vm, onRing = { sub = Sub.RING }, back)
                    Sub.AIR -> AirScreen(ring, vm, onRing = { sub = Sub.RING }, back)
                    Sub.SHUTTER -> ShutterScreen(ring, vm, onRing = { sub = Sub.RING }, back)
                    Sub.SCROLL -> ScrollScreen(ring, vm, onRing = { sub = Sub.RING }, back)
                    Sub.WIDGET -> WidgetScreen(snap, settings, ring, vm) { sub = if (fromSettings) Sub.SETTINGS else null }
                }
            }
        }
        Notice(notice, vm::noticeSeen)
        val choose: (Tab) -> Unit = { sub = null; tab = it }
        if (rail) Box(Modifier.fillMaxHeight().padding(start = start + 16.dp), Alignment.Center) { NavRail(tab, onSelect = choose) }
        else AnimatedVisibility(sub == null, Modifier.align(Alignment.BottomCenter), enter = slideInVertically(tween(420, easing = HaloEase)) { it } + fadeIn(), exit = slideOutVertically(tween(260)) { it } + fadeOut()) {
            Box(Modifier.fillMaxWidth().background(Brush.verticalGradient(0f to Color.Transparent, .55f to halo.bg.copy(alpha = .92f), 1f to halo.bg)).navigationBarsPadding().padding(14.dp, 26.dp, 14.dp, 12.dp), Alignment.Center) {
                NavDock(tab, onSelect = choose)
            }
        }
    }
}
