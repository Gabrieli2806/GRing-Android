package com.gabrieli2806.gring

import android.app.Application
import android.content.Context
import android.content.res.Configuration
import androidx.core.content.edit
import com.gabrieli2806.gring.data.EventLog
import com.gabrieli2806.gring.data.HealthSource
import com.gabrieli2806.gring.health.HealthExporter
import com.gabrieli2806.gring.pc.GPulse
import com.gabrieli2806.gring.ring.BatteryStep
import com.gabrieli2806.gring.ring.Rings
import com.gabrieli2806.gring.ring.SyncWorker
import com.gabrieli2806.gring.ring.batteryStep
import com.gabrieli2806.gring.settings.SettingsRepository
import com.gabrieli2806.gring.shared.Pattern
import com.gabrieli2806.gring.widget.HaloWidget
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.io.File

class GRingApp : Application() {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val settings by lazy { SettingsRepository(this) }
    val log by lazy { EventLog(File(filesDir, "log")) }
    val ring by lazy { Rings(this, scope, log) }
    val health by lazy { HealthSource(cacheDir, log) { ring.device.store } }
    val air by lazy { com.gabrieli2806.gring.air.AirMouse(this) }
    val gpulse by lazy { GPulse(this) }
    val exporter by lazy { HealthExporter(this, log) { ring.state.value } }

    override fun onCreate() {
        super.onCreate()
        scope.launch {
            // Android starts the app every half hour for the widget alone. Nothing is read then until somebody needs it.
            var changed = false
            // The profile changes calories and distance, and the ring in use decides which data there is, or that it is a sample.
            combine(settings.settings.map { it.profile }.distinctUntilChanged(), ring.state.map { it.kind to it.known }.distinctUntilChanged(), ::Pair).collect { (profile, using) ->
                val known = using.second
                if (changed || health.snapshot.value != null) { health.refresh(profile, known); HaloWidget.update(this@GRingApp) }
                changed = true
                SyncWorker.schedule(this@GRingApp, known)
            }
        }
        // The widget shows the goal, the colours and the values the person picked.
        scope.launch { settings.settings.map { listOf(it.accent, it.stepGoal, it.themeMode, it.widget, it.fahrenheit) }.distinctUntilChanged().collect { HaloWidget.update(this@GRingApp) } }
    }

    /** The language or the dark mode changed. */
    override fun onConfigurationChanged(newConfig: Configuration) { super.onConfigurationChanged(newConfig); scope.launch { HaloWidget.update(this@GRingApp) } }

    suspend fun refresh() { health.refresh(settings.settings.first().profile, ring.state.value.known); HaloWidget.update(this) }

    /** New data is in: read it, share it and look at the pattern. */
    suspend fun afterSync() {
        lookAtBattery()
        refresh()
        val s = settings.settings.first()
        val snap = health.snapshot.value ?: return
        exporter.export(snap, health.signals, s)
        val prefs = getSharedPreferences("pattern", Context.MODE_PRIVATE)
        // At most one notice a week.
        if (s.pressurePattern && snap.pattern.state == Pattern.State.CHANGED && System.currentTimeMillis() - prefs.getLong("told", 0) > 7 * 86_400_000L) {
            SyncWorker.alertPattern(this)
            prefs.edit { putLong("told", System.currentTimeMillis()) }
        }
    }

    /** One notice each time the ring runs low. */
    private fun lookAtBattery() {
        val prefs = getSharedPreferences("battery", Context.MODE_PRIVATE); val percent = ring.state.value.battery
        when (batteryStep(percent, prefs.getBoolean("told", false))) {
            BatteryStep.TELL -> if (SyncWorker.alertBattery(this, percent!!)) prefs.edit { putBoolean("told", true) }
            BatteryStep.FORGET -> prefs.edit { remove("told") }
            BatteryStep.NOTHING -> {}
        }
    }
}
