package com.gabrieli2806.gring.settings

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.gabrieli2806.gring.shared.Cuff
import com.gabrieli2806.gring.shared.CuffReading
import com.gabrieli2806.gring.shared.Profile
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import java.io.IOException

private val Context.gringDataStore: DataStore<Preferences> by preferencesDataStore(name = "gring_settings")

enum class ThemeMode { SYSTEM, LIGHT, DARK }

/** The groups of data GRing can share through Health Connect. The names are stored: never rename them. */
enum class HealthType { SLEEP, HEART_RATE, RESTING_HR, HRV, SPO2, RESPIRATION, SKIN_TEMP, STEPS, CALORIES, EXERCISE, VO2MAX, CUFF_PRESSURE }

/** What a line of the widget can show. The names are stored: never rename them. */
enum class WidgetValue { TEMPERATURE, PULSE, STEPS, SLEEP, RESTING_HR, HRV, OXYGEN, BREATHING, CALORIES, BATTERY }

data class AppSettings(
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    /** "gold", another preset id, "system" (Android's palette) or "#RRGGBB". */
    val accent: String = DEFAULT_ACCENT,
    val fahrenheit: Boolean = false,
    val miles: Boolean = false,
    val haptics: Boolean = true,
    val stepGoal: Int = DEFAULT_GOAL,
    val healthOff: Set<HealthType> = emptySet(),
    val pressurePattern: Boolean = false,
    val cuff: List<CuffReading> = emptyList(),
    val profile: Profile = Profile(),
    /** The three lines of the widget, from top to bottom. */
    val widget: List<WidgetValue> = DEFAULT_WIDGET,
) {
    companion object {
        const val DEFAULT_ACCENT = "gold"
        val DEFAULT_WIDGET = listOf(WidgetValue.TEMPERATURE, WidgetValue.PULSE, WidgetValue.STEPS)
        const val DEFAULT_GOAL = 9000
        val GOALS = 2000..30000
    }
}

/** Persistent settings stored with DataStore. */
class SettingsRepository(context: Context) {
    private val store = context.applicationContext.gringDataStore

    private object Keys {
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val ACCENT = stringPreferencesKey("accent")
        val FAHRENHEIT = booleanPreferencesKey("fahrenheit")
        val MILES = booleanPreferencesKey("miles")
        val HAPTICS = booleanPreferencesKey("haptics")
        val STEP_GOAL = intPreferencesKey("step_goal")
        val HEALTH_OFF = stringSetPreferencesKey("health_connect_off")
        val PRESSURE = booleanPreferencesKey("pressure_pattern")
        val WEIGHT = intPreferencesKey("weight_kg")
        val HEIGHT = intPreferencesKey("height_cm")
        val BIRTH_YEAR = intPreferencesKey("birth_year")
        val WIDGET = stringPreferencesKey("widget_values")
        val CUFF = stringPreferencesKey("cuff_readings")
    }

    val settings: Flow<AppSettings> = store.data
        .catch { e -> if (e is IOException) emit(emptyPreferences()) else throw e }
        .map { p ->
            AppSettings(
                themeMode = ThemeMode.entries.firstOrNull { it.name == p[Keys.THEME_MODE] } ?: ThemeMode.SYSTEM,
                accent = p[Keys.ACCENT] ?: AppSettings.DEFAULT_ACCENT,
                fahrenheit = p[Keys.FAHRENHEIT] ?: false,
                miles = p[Keys.MILES] ?: false,
                haptics = p[Keys.HAPTICS] ?: true,
                stepGoal = (p[Keys.STEP_GOAL] ?: AppSettings.DEFAULT_GOAL).coerceIn(AppSettings.GOALS),
                healthOff = p[Keys.HEALTH_OFF].orEmpty().mapNotNull { n -> HealthType.entries.firstOrNull { it.name == n } }.toSet(),
                pressurePattern = p[Keys.PRESSURE] ?: false,
                cuff = Cuff.decode(p[Keys.CUFF].orEmpty()).sortedByDescending { it.epochMinute },
                profile = Profile(p[Keys.WEIGHT] ?: Profile().weightKg, p[Keys.HEIGHT] ?: Profile().heightCm, p[Keys.BIRTH_YEAR]),
                widget = p[Keys.WIDGET].orEmpty().split(',').mapNotNull { n -> WidgetValue.entries.firstOrNull { it.name == n } }.distinct().takeIf { it.size == AppSettings.DEFAULT_WIDGET.size } ?: AppSettings.DEFAULT_WIDGET,
            )
        }
        .distinctUntilChanged()

    suspend fun setThemeMode(value: ThemeMode) = store.edit { it[Keys.THEME_MODE] = value.name }
    suspend fun setAccent(value: String) = store.edit { it[Keys.ACCENT] = value }
    suspend fun setFahrenheit(value: Boolean) = store.edit { it[Keys.FAHRENHEIT] = value }
    suspend fun setMiles(value: Boolean) = store.edit { it[Keys.MILES] = value }
    suspend fun setHaptics(value: Boolean) = store.edit { it[Keys.HAPTICS] = value }
    suspend fun setStepGoal(value: Int) = store.edit { it[Keys.STEP_GOAL] = value.coerceIn(AppSettings.GOALS) }
    suspend fun setHealthOff(value: Set<HealthType>) = store.edit { p -> p[Keys.HEALTH_OFF] = value.map { it.name }.toSet() }
    suspend fun setPressurePattern(value: Boolean) = store.edit { it[Keys.PRESSURE] = value }

    /** Puts [value] on a line. If another line had it, the two trade places. */
    suspend fun setWidgetLine(now: List<WidgetValue>, line: Int, value: WidgetValue) = store.edit { p ->
        p[Keys.WIDGET] = now.mapIndexed { i, v -> if (i == line) value else if (v == value) now[line] else v }.joinToString(",") { it.name }
    }

    suspend fun setProfile(value: Profile) = store.edit {
        it[Keys.WEIGHT] = value.weightKg.coerceIn(Profile.WEIGHT); it[Keys.HEIGHT] = value.heightCm.coerceIn(Profile.HEIGHT)
        value.birthYear?.let { y -> it[Keys.BIRTH_YEAR] = y } ?: it.remove(Keys.BIRTH_YEAR)
    }

    suspend fun addCuff(value: CuffReading) = store.edit { it[Keys.CUFF] = Cuff.encode(Cuff.decode(it[Keys.CUFF].orEmpty()) + value) }
    suspend fun removeCuff(value: CuffReading) = store.edit { it[Keys.CUFF] = Cuff.encode(Cuff.decode(it[Keys.CUFF].orEmpty()) - value) }
}
