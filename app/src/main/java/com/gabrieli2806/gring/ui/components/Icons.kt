package com.gabrieli2806.gring.ui.components

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.dp

/** GRing's own line icons, on a 24 dp grid with a 1.8 dp stroke. */
object Icons {
    private fun icon(name: String, vararg paths: String, fill: String? = null): ImageVector =
        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).apply {
            for (p in paths) addPath(
                PathParser().parsePathString(p).toNodes(), stroke = SolidColor(Color.White), strokeLineWidth = 1.8f,
                strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round,
            )
            fill?.let { addPath(PathParser().parsePathString(it).toNodes(), fill = SolidColor(Color.White)) }
        }.build()

    val Today = icon("today", "M14.8 5A7.6 7.6 0 1 0 19 9.2", fill = "M18 3.6A2.3 2.3 0 1 1 17.99 3.6Z")
    val Sleep = icon("sleep", "M19.5 14.2A8 8 0 0 1 9.8 4.5A8 8 0 1 0 19.5 14.2Z")
    val Heart = icon("heart", "M12 19.5C6 15.4 3.5 12.3 3.5 9A4.4 4.4 0 0 1 12 7.2A4.4 4.4 0 0 1 20.5 9C20.5 12.3 18 15.4 12 19.5Z")
    val Activity = icon("activity", "M5.5 18.5V13M12 18.5V5.5M18.5 18.5V9.5")
    val Menu = icon("menu", "M4.5 4.5H10V10H4.5ZM14 4.5H19.5V10H14ZM4.5 14H10V19.5H4.5ZM16.75 14A2.75 2.75 0 1 1 16.74 14Z")
    val Trends = icon("trends", "M4 16.5L9 11L13 14.5L20 7M15.5 7H20V11.5")
    val Pressure = icon("pressure", "M3.5 12.5H7L9.5 6L13.5 18L16 12.5H20.5")
    val Link = icon("link", "M9.5 14.5L14.5 9.5M11 7L13 5A4.2 4.2 0 0 1 19 11L17 13M13 17L11 19A4.2 4.2 0 0 1 5 13L7 11")
    val Ring = icon("ring", "M12 4A8 8 0 1 1 11.99 4ZM12 7.5A4.5 4.5 0 1 1 11.99 7.5Z")
    val Settings = icon("settings", "M4 7H12M18 7H20M4 17H6M12 17H20M15 4.5A2.5 2.5 0 1 1 14.99 4.5ZM9 14.5A2.5 2.5 0 1 1 8.99 14.5Z")
    val Back = icon("back", "M14.5 5.5L8 12L14.5 18.5")
    val Next = icon("next", "M9.5 6L15.5 12L9.5 18")
    val Check = icon("check", "M5.5 12.5L10 17L18.5 7.5")
    val Plus = icon("plus", "M12 5V19M5 12H19")
    val Minus = icon("minus", "M5 12H19")
    val Trash = icon("trash", "M5 7.5H19M9.5 7V5H14.5V7M7 7.5L8 19.5H16L17 7.5")
    val Palette = icon("palette", "M12 4A8 8 0 1 0 12 20C13.6 20 13.8 18.8 13.2 17.8C12.4 16.4 13.2 15 14.8 15H17C18.8 15 20 13.8 20 12A8 8 0 0 0 12 4ZM8.2 11.5V11.4M11 8V7.9M15 8.6V8.5")
    val Open = icon("open", "M8 16L16.5 7.5M9.5 7.5H16.5V14.5")
}
