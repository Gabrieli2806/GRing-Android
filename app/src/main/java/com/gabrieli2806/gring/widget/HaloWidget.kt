package com.gabrieli2806.gring.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.SweepGradient
import android.os.Bundle
import android.provider.Settings
import android.widget.RemoteViews
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.core.content.edit
import androidx.core.content.res.ResourcesCompat
import com.gabrieli2806.gring.GRingApp
import com.gabrieli2806.gring.MainActivity
import com.gabrieli2806.gring.R
import com.gabrieli2806.gring.settings.AppSettings
import com.gabrieli2806.gring.settings.Language
import com.gabrieli2806.gring.settings.ThemeMode
import com.gabrieli2806.gring.settings.WidgetValue
import com.gabrieli2806.gring.shared.OxygenShift
import com.gabrieli2806.gring.shared.Scores
import com.gabrieli2806.gring.shared.Snapshot
import com.gabrieli2806.gring.ui.theme.Accents
import com.gabrieli2806.gring.ui.theme.HaloColors
import com.gabrieli2806.gring.ui.theme.haloColors
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.text.NumberFormat
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.min

/** Readings also get old by themselves, like yesterday's temperature, so no picture stays for more than six hours. */
internal fun stillGood(drawn: String?, at: Long, key: String, now: Long): Boolean = drawn == key && now - at in 0 until 6 * 3_600_000L

/** The day in one picture: a ring for each score, and the figures beside it when there is room. */
class HaloWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = later(context) { if (!upToDate(it)) it.refresh() }
    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle) = later(context) { if (it.health.snapshot.value == null) it.refresh() else update(it) }

    private fun later(context: Context, work: suspend (GRingApp) -> Unit) {
        val app = context.applicationContext as GRingApp
        val pending = goAsync()
        app.scope.launch { try { work(app) } finally { pending.finish() } }
    }

    companion object {
        suspend fun update(app: GRingApp) {
            val manager = AppWidgetManager.getInstance(app) ?: return
            val ids = manager.getAppWidgetIds(ComponentName(app, HaloWidget::class.java))
            if (ids.isEmpty()) return
            val snap = app.health.snapshot.value ?: return
            val s = app.settings.settings.first()
            val c = Language.wrap(app); val battery = app.ring.state.value.battery
            val key = key(app, manager, ids, s, app.health.readFrom, snap.day.date)
            for (id in ids) {
                val o = manager.getAppWidgetOptions(id)
                val w = o.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH).takeIf { it > 0 } ?: 250
                val h = o.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT).takeIf { it > 0 } ?: 110
                val views = RemoteViews(app.packageName, R.layout.widget)
                views.setImageViewBitmap(R.id.widget, draw(c, snap, s, battery, w, h))
                views.setContentDescription(R.id.widget, describe(c, snap, s, battery))
                views.setOnClickPendingIntent(R.id.widget, PendingIntent.getActivity(app, 0, Intent(app, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
                manager.updateAppWidget(id, views)
            }
            app.getSharedPreferences("widget", Context.MODE_PRIVATE).edit { putString("drawn", key); putLong("drawn_at", System.currentTimeMillis()) }
        }

        /** Whether the pictures on the home screen are the ones that would be drawn now. Reads nothing of the ring's data. */
        private suspend fun upToDate(app: GRingApp): Boolean {
            val manager = AppWidgetManager.getInstance(app) ?: return true
            val prefs = app.getSharedPreferences("widget", Context.MODE_PRIVATE)
            val now = key(app, manager, manager.getAppWidgetIds(ComponentName(app, HaloWidget::class.java)), app.settings.settings.first(), app.health.stamp(), LocalDate.now())
            return stillGood(prefs.getString("drawn", null), prefs.getLong("drawn_at", 0), now, System.currentTimeMillis())
        }

        /** All that a picture depends on. Android forgets the pictures when it starts and when GRing is updated, so that counts too. */
        private fun key(app: GRingApp, manager: AppWidgetManager, ids: IntArray, s: AppSettings, data: String, day: LocalDate): String {
            val c = Language.wrap(app).resources.configuration; val ring = app.ring.state.value
            val sizes = ids.sorted().map { id -> val o = manager.getAppWidgetOptions(id); "$id:${o.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH)}x${o.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT)}" }
            return listOf(
                data, day, ZoneId.systemDefault(), ring.kind, ring.known, ring.battery, s.profile, s.stepGoal, s.widget, s.fahrenheit, s.themeMode, Accents.argb(app, s.accent),
                c.locales[0], c.uiMode and Configuration.UI_MODE_NIGHT_MASK, c.densityDpi, sizes,
                Settings.Global.getInt(app.contentResolver, Settings.Global.BOOT_COUNT, 0), app.packageManager.getPackageInfo(app.packageName, 0).lastUpdateTime,
            ).joinToString("|")
        }

        fun name(v: WidgetValue) = when (v) {
            WidgetValue.TEMPERATURE -> R.string.temperature; WidgetValue.PULSE -> R.string.tab_heart; WidgetValue.STEPS -> R.string.steps; WidgetValue.SLEEP -> R.string.tab_sleep
            WidgetValue.RESTING_HR -> R.string.resting; WidgetValue.HRV -> R.string.hrv; WidgetValue.OXYGEN -> R.string.spo2; WidgetValue.BREATHING -> R.string.breathing
            WidgetValue.CALORIES -> R.string.active_calories; WidgetValue.BATTERY -> R.string.battery
        }

        fun color(v: WidgetValue, h: HaloColors) = when (v) {
            WidgetValue.SLEEP -> h.sleep
            WidgetValue.PULSE, WidgetValue.RESTING_HR, WidgetValue.HRV -> h.heart
            WidgetValue.STEPS, WidgetValue.CALORIES -> h.activity
            WidgetValue.TEMPERATURE, WidgetValue.OXYGEN, WidgetValue.BREATHING -> h.oxygen
            WidgetValue.BATTERY -> h.accent
        }

        /** The value with its unit, or a dash when the ring has not sent it. */
        fun text(c: Context, v: WidgetValue, snap: Snapshot, s: AppSettings, battery: Int?): String {
            val night = snap.lastNight
            fun number(n: Number, digits: Int = 0) = NumberFormat.getNumberInstance(c.resources.configuration.locales[0]).apply { minimumFractionDigits = digits; maximumFractionDigits = digits }.format(n)
            return when (v) {
                WidgetValue.TEMPERATURE -> snap.lastTempC?.let { if (s.fahrenheit) number(it * 1.8 + 32, 1) + " °F" else number(it, 1) + " °C" }
                WidgetValue.PULSE -> snap.lastBpm?.let { "$it ${c.getString(R.string.bpm)}" }
                WidgetValue.STEPS -> number(snap.day.steps)
                WidgetValue.SLEEP -> night?.let { c.getString(R.string.duration_hm, it.asleepMin / 60, it.asleepMin % 60) }
                WidgetValue.RESTING_HR -> night?.restingHr?.let { "$it ${c.getString(R.string.bpm)}" }
                WidgetValue.HRV -> night?.hrvMs?.let { "$it ${c.getString(R.string.ms)}" }
                WidgetValue.OXYGEN -> night?.spo2?.let { "$it %" } ?: night?.oxygenShift?.let { c.getString(when (it) { OxygenShift.LOWER -> R.string.oxygen_lower; OxygenShift.USUAL -> R.string.oxygen_usual; OxygenShift.HIGHER -> R.string.oxygen_higher }) }
                WidgetValue.BREATHING -> night?.breathsPerMin?.let { number(it, 1) + c.getString(R.string.per_min) }
                WidgetValue.CALORIES -> number(snap.day.activeKcal) + " kcal"
                WidgetValue.BATTERY -> battery?.let { "$it %" }
            } ?: "–"
        }

        private fun describe(c: Context, snap: Snapshot, s: AppSettings, battery: Int?) =
            (listOf(if (snap.sample) c.getString(R.string.sample_data) else "", "${c.getString(R.string.recovery)} ${Scores.recovery(snap.nights) ?: "–"}") + s.widget.map { "${c.getString(name(it))} ${text(c, it, snap, s, battery)}" })
                .filter { it.isNotEmpty() }.joinToString(", ")

        fun draw(c: Context, snap: Snapshot, s: AppSettings, battery: Int?, wDp: Int, hDp: Int): Bitmap {
            val night = c.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
            val h = haloColors(c, s.accent, when (s.themeMode) { ThemeMode.SYSTEM -> night; ThemeMode.DARK -> true; ThemeMode.LIGHT -> false })
            // Sharp on any screen without going near the size limit of a widget's picture.
            val d = min(c.resources.displayMetrics.density, 1100f / wDp)
            val w = wDp * d; val t = hDp * d
            val bmp = Bitmap.createBitmap(w.toInt().coerceAtLeast(1), t.toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
            val cv = Canvas(bmp)
            val p = Paint(Paint.ANTI_ALIAS_FLAG)
            val font = ResourcesCompat.getFont(c, R.font.geologica)
            fun text(x: Float, y: Float, str: String, size: Float, weight: Int, color: Color, align: Paint.Align = Paint.Align.LEFT, room: Float = Float.MAX_VALUE) {
                p.reset(); p.isAntiAlias = true; p.typeface = font; p.fontVariationSettings = "'wght' $weight"; p.textSize = size; p.color = color.toArgb(); p.textAlign = align
                val wide = p.measureText(str); if (wide > room) p.textSize = size * room / wide
                cv.drawText(str, x, y, p)
            }
            p.color = h.surface.toArgb()
            cv.drawRoundRect(0f, 0f, w, t, 26 * d, 26 * d, p)

            val wide = w > t * 1.45f
            val pad = 12 * d
            val side = min(t, if (wide) w * .5f else w) - 2 * pad
            val mx = if (wide) pad + side / 2 else w / 2; val my = t / 2
            fun ring(r: Float, stroke: Float, color: Color, part: Float) {
                p.reset(); p.isAntiAlias = true; p.style = Paint.Style.STROKE; p.strokeWidth = stroke; p.strokeCap = Paint.Cap.ROUND
                p.color = h.raised.toArgb(); cv.drawCircle(mx, my, r, p)
                if (part > 0) { p.color = color.toArgb(); cv.drawArc(RectF(mx - r, my - r, mx + r, my + r), -90f, 360 * part.coerceAtMost(1f), false, p) }
            }
            val r0 = side / 2; val band = side * .055f
            p.reset(); p.isAntiAlias = true; p.style = Paint.Style.STROKE; p.strokeWidth = band; p.shader = SweepGradient(mx, my, h.metal.map { it.toArgb() }.toIntArray(), null)
            cv.drawCircle(mx, my, r0 - band / 2, p)
            val stroke = side * .058f
            val scores = listOf(h.sleep to snap.lastNight?.let { Scores.sleep(it) }, h.heart to Scores.heart(snap.nights), h.activity to Scores.activity(snap.day, s.stepGoal))
            scores.forEachIndexed { i, (col, v) -> ring(r0 - band - stroke * (1.05f + i * 1.45f), stroke, col, (v ?: 0) / 100f) }
            val recovery = Scores.recovery(snap.nights)?.toString() ?: "–"
            text(mx, my + side * .075f, recovery, side * .2f, 300, h.ink, Paint.Align.CENTER)

            if (wide) {
                val x = pad + side + 16 * d; val room = w - x - pad
                val rows = s.widget.map { Triple(color(it, h), c.getString(name(it)), text(c, it, snap, s, battery)) }
                val line = min((t - 2 * pad) / 3, 52 * d); val top = my - line * 1.5f - if (snap.sample && t - 2 * pad - 3 * line > 16 * d) 8 * d else 0f
                val note = snap.sample && t - 2 * pad - 3 * line > 16 * d
                rows.forEachIndexed { i, (col, name, v) ->
                    val y = top + line * i
                    p.reset(); p.isAntiAlias = true; p.color = col.toArgb(); cv.drawRoundRect(x, y + line * .16f, x + 4 * d, y + line * .84f, 2 * d, 2 * d, p)
                    text(x + 12 * d, y + line * .4f, if (snap.sample && !note && i == 0) c.getString(R.string.sample_data) else name, min(12 * d, line * .32f), 400, h.muted, room = room - 12 * d)
                    text(x + 12 * d, y + line * .84f, v, min(19 * d, line * .46f), 400, h.ink, room = room - 12 * d)
                }
                if (note) text(x, t - pad, c.getString(R.string.sample_data), 11 * d, 400, h.muted, room = room)
            } else if (snap.sample) text(mx, t - 5 * d, c.getString(R.string.sample_data), 9 * d, 400, h.muted, Paint.Align.CENTER, w - 2 * pad)
            return bmp
        }
    }
}
