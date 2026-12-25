package com.gabrieli2806.gring.shared

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/** Colours are ARGB ints, so any accent the person picks stays readable in both themes. */
object ColorMath {
    private const val INK_DARK = 0xFF14110A.toInt()
    private const val INK_LIGHT = 0xFFFFFBF2.toInt()

    fun rgb(r: Int, g: Int, b: Int): Int = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    private fun channel(c: Int, shift: Int) = (c shr shift) and 0xFF

    fun luminance(c: Int): Double {
        fun lin(v: Int): Double { val s = v / 255.0; return if (s <= 0.04045) s / 12.92 else ((s + 0.055) / 1.055).pow(2.4) }
        return 0.2126 * lin(channel(c, 16)) + 0.7152 * lin(channel(c, 8)) + 0.0722 * lin(channel(c, 0))
    }

    fun contrast(a: Int, b: Int): Double {
        val x = luminance(a); val y = luminance(b)
        return (max(x, y) + 0.05) / (min(x, y) + 0.05)
    }

    fun mix(a: Int, b: Int, t: Float): Int {
        fun m(s: Int) = (channel(a, s) + (channel(b, s) - channel(a, s)) * t).roundToInt().coerceIn(0, 255)
        return rgb(m(16), m(8), m(0))
    }

    /**
     * Darkens or lightens [color] in small steps until it reaches [minimum] contrast on [background].
     * It keeps the hue, and adds saturation when it darkens, so a pastel does not turn grey.
     */
    fun legible(color: Int, background: Int, minimum: Double = 4.5): Int {
        if (contrast(color, background) >= minimum) return color
        val (h, s, l) = toHsl(color)
        val darken = luminance(background) > 0.4
        val sat = if (darken && s > 0.2f) max(s, 0.62f) else s
        var t = 0.02f
        while (t <= 1f) {
            val c = hsl(h, sat, if (darken) l * (1 - t) else l + (1 - l) * t)
            if (contrast(c, background) >= minimum) return c
            t += 0.02f
        }
        return if (darken) INK_DARK else INK_LIGHT
    }

    private fun toHsl(c: Int): Triple<Float, Float, Float> {
        val r = channel(c, 16) / 255f; val g = channel(c, 8) / 255f; val b = channel(c, 0) / 255f
        val hi = maxOf(r, g, b); val lo = minOf(r, g, b); val d = hi - lo; val l = (hi + lo) / 2
        if (d == 0f) return Triple(0f, 0f, l)
        val h = when (hi) { r -> ((g - b) / d + 6) % 6; g -> (b - r) / d + 2; else -> (r - g) / d + 4 } * 60
        return Triple(h, (d / (1 - abs(2 * l - 1))).coerceIn(0f, 1f), l)
    }

    fun onColor(color: Int): Int = if (contrast(INK_DARK, color) >= contrast(INK_LIGHT, color)) INK_DARK else INK_LIGHT

    /** Hue in degrees; saturation and lightness from 0 to 1. */
    fun hsl(hue: Float, saturation: Float = 0.62f, lightness: Float = 0.68f): Int {
        val h = ((hue % 360f) + 360f) % 360f
        val c = (1 - abs(2 * lightness - 1)) * saturation
        val x = c * (1 - abs((h / 60f) % 2 - 1))
        val m = lightness - c / 2
        val (r, g, b) = when ((h / 60f).toInt()) {
            0 -> Triple(c, x, 0f); 1 -> Triple(x, c, 0f); 2 -> Triple(0f, c, x)
            3 -> Triple(0f, x, c); 4 -> Triple(x, 0f, c); else -> Triple(c, 0f, x)
        }
        fun to(v: Float) = ((v + m) * 255).roundToInt().coerceIn(0, 255)
        return rgb(to(r), to(g), to(b))
    }
}
