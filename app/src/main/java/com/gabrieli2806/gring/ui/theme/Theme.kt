package com.gabrieli2806.gring.ui.theme

import android.content.Context
import android.os.Build
import android.provider.Settings
import androidx.annotation.StringRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.gabrieli2806.gring.R
import com.gabrieli2806.gring.settings.AppSettings
import com.gabrieli2806.gring.settings.ThemeMode
import com.gabrieli2806.gring.shared.ColorMath
import com.gabrieli2806.gring.shared.Stage

/** The colours of the "Halo" design. The accent is the person's choice; data colours never change with it. */
@Immutable
data class HaloColors(
    val dark: Boolean,
    val bg: Color, val surface: Color, val raised: Color, val ink: Color, val muted: Color,
    val accent: Color, val onAccent: Color,
    val sleep: Color, val heart: Color, val activity: Color, val oxygen: Color, val danger: Color,
    val deep: Color, val light: Color, val rem: Color, val awake: Color,
    /** The accent as chosen, before it is adjusted for reading; the ring is painted with it. */
    val pure: Color = accent,
) {
    fun stage(s: Stage) = when (s) { Stage.DEEP -> deep; Stage.LIGHT -> light; Stage.REM -> rem; Stage.AWAKE -> awake }

    /** Brushed metal in the accent colour, for sweep gradients. */
    val metal: List<Color> = listOf(
        lerp(pure, Color.Black, .42f), lerp(pure, Color.White, .45f), pure, lerp(pure, Color.Black, .5f),
        lerp(pure, Color.Black, .08f), lerp(pure, Color.White, .7f), lerp(pure, Color.Black, .42f),
    )
}

private val DarkBase = HaloColors(
    dark = true, bg = Color(0xFF0E0D0B), surface = Color(0xFF1B1916), raised = Color(0xFF292621), ink = Color(0xFFF6F1E7), muted = Color(0xFFB0A797),
    accent = Color(0xFFE6C47C), onAccent = Color(0xFF14110A),
    sleep = Color(0xFF7A6CF0), heart = Color(0xFFE8487F), activity = Color(0xFFC98F00), oxygen = Color(0xFF1F9E9A), danger = Color(0xFFFF8A7A),
    deep = Color(0xFF5A4BD8), light = Color(0xFF8F84F5), rem = Color(0xFFBDB5FF), awake = Color(0xFFEADFC9),
)
private val LightBase = HaloColors(
    dark = false, bg = Color(0xFFFBF7EE), surface = Color(0xFFF0E9DA), raised = Color(0xFFE2D8C3), ink = Color(0xFF1D1A14), muted = Color(0xFF665E50),
    accent = Color(0xFF7D5B12), onAccent = Color(0xFFFFFBF2),
    sleep = Color(0xFF5B4BD6), heart = Color(0xFFC2185B), activity = Color(0xFFA87900), oxygen = Color(0xFF00857A), danger = Color(0xFFA32012),
    deep = Color(0xFF3E2FB5), light = Color(0xFF7C6EE6), rem = Color(0xFFA99FF2), awake = Color(0xFF8B7B58),
)

data class AccentPreset(val id: String, val argb: Int, @StringRes val label: Int)

object Accents {
    const val SYSTEM = "system"
    val presets = listOf(
        AccentPreset("gold", 0xFFE6C47C.toInt(), R.string.accent_gold),
        AccentPreset("silver", 0xFFD3D8DE.toInt(), R.string.accent_silver),
        AccentPreset("rose", 0xFFEBB0A2.toInt(), R.string.accent_rose),
        AccentPreset("coral", 0xFFFF9071.toInt(), R.string.accent_coral),
        AccentPreset("sky", 0xFF7FC4F5.toInt(), R.string.accent_sky),
        AccentPreset("mint", 0xFF7FD8B4.toInt(), R.string.accent_mint),
        AccentPreset("lilac", 0xFFC5B2F6.toInt(), R.string.accent_lilac),
    )
    val systemAvailable = Build.VERSION.SDK_INT >= 31

    fun argb(context: Context, accent: String): Int {
        presets.firstOrNull { it.id == accent }?.let { return it.argb }
        if (accent == SYSTEM && Build.VERSION.SDK_INT >= 31) return context.getColor(android.R.color.system_accent1_200)
        if (accent.startsWith("#")) accent.drop(1).toIntOrNull(16)?.let { return it or (0xFF shl 24) }
        return presets.first().argb
    }

    fun custom(argb: Int) = "#%06X".format(argb and 0xFFFFFF)
}

@OptIn(ExperimentalTextApi::class)
private fun geologica(w: Int) = Font(R.font.geologica, FontWeight(w), variationSettings = FontVariation.Settings(FontVariation.weight(w)))
private val Geologica = FontFamily(geologica(200), geologica(300), geologica(400), geologica(500), geologica(600))

object Type {
    private fun s(size: Int, w: Int, lh: Double = 1.35, ls: Double = 0.0) =
        TextStyle(fontFamily = Geologica, fontWeight = FontWeight(w), fontSize = size.sp, lineHeight = (size * lh).sp, letterSpacing = ls.em)
    val giant = s(84, 200, 1.0, -.05)
    val hero = s(64, 200, 1.0, -.04)
    val figure = s(30, 300, 1.15, -.01)
    val value = s(23, 300, 1.2)
    val title = s(30, 500, 1.12, -.02)
    val heading = s(18, 500, 1.3)
    val body = s(15, 400, 1.42)
    val strong = s(15, 500, 1.4)
    val small = s(13, 400, 1.35)
    val tab = s(13, 500, 1.2)
}

/** The colours outside Compose, for the widget. */
fun haloColors(context: Context, accent: String, dark: Boolean): HaloColors {
    val base = if (dark) DarkBase else LightBase
    val chosen = Accents.argb(context, accent)
    val a = ColorMath.legible(chosen, base.raised.toArgb())
    return base.copy(accent = Color(a), pure = Color(chosen), onAccent = Color(ColorMath.onColor(a)))
}

val LocalHalo = compositionLocalOf { DarkBase }
val LocalReduceMotion = staticCompositionLocalOf { false }
val LocalHaptics = staticCompositionLocalOf { true }

val halo: HaloColors @Composable get() = LocalHalo.current

@Composable
fun GRingTheme(settings: AppSettings, content: @Composable () -> Unit) {
    val context = LocalContext.current
    val dark = when (settings.themeMode) { ThemeMode.SYSTEM -> isSystemInDarkTheme(); ThemeMode.LIGHT -> false; ThemeMode.DARK -> true }
    val base = if (dark) DarkBase else LightBase
    val chosen = remember(settings.accent, dark) { Accents.argb(context, settings.accent) }
    val target = remember(chosen, dark) { ColorMath.legible(chosen, base.raised.toArgb()) }
    val pure by animateColorAsState(Color(chosen), tween(450), label = "pure")
    val accent by animateColorAsState(Color(target), tween(450), label = "accent")
    val colors = remember(base, accent, pure) { base.copy(accent = accent, pure = pure, onAccent = Color(ColorMath.onColor(accent.toArgb()))) }
    val reduce = remember { Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f }
    CompositionLocalProvider(LocalHalo provides colors, LocalReduceMotion provides reduce, LocalHaptics provides settings.haptics, content = content)
}
