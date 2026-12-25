package com.gabrieli2806.gring.settings

import android.app.Activity
import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.os.LocaleList
import androidx.core.content.edit
import java.util.Locale

/** The app's own language. Android 13 keeps it and shows it in its settings; before that, GRing does. */
object Language {
    /** Empty follows the phone. */
    val TAGS = listOf("", "en", "es")
    private const val KEY = "language"

    private fun prefs(c: Context) = c.getSharedPreferences("language", Context.MODE_PRIVATE)

    fun current(c: Context): String {
        val tag = if (Build.VERSION.SDK_INT >= 33) c.getSystemService(LocaleManager::class.java).applicationLocales.let { if (it.isEmpty) "" else it[0].language } else prefs(c).getString(KEY, "").orEmpty()
        return tag.takeIf { it in TAGS }.orEmpty()
    }

    fun set(activity: Activity, tag: String) {
        if (tag == current(activity)) return
        // Android restarts the screen by itself from 13 on.
        if (Build.VERSION.SDK_INT >= 33) activity.getSystemService(LocaleManager::class.java).applicationLocales = LocaleList.forLanguageTags(tag)
        else { prefs(activity).edit(commit = true) { putString(KEY, tag) }; activity.recreate() }
    }

    /** Only the language, so that text size, dark mode and the fold keep following the phone. Null when there is nothing to change. */
    fun override(c: Context): Configuration? {
        if (Build.VERSION.SDK_INT >= 33) return null
        val tag = current(c).ifEmpty { return null }
        return Configuration().apply { fontScale = 0f; setLocale(Locale.forLanguageTag(tag)) }
    }

    /** For text outside the screens: the widget and the notifications. */
    fun wrap(c: Context): Context = override(c)?.let(c::createConfigurationContext) ?: c
}
