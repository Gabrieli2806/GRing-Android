package com.gabrieli2806.gring

import android.app.Activity
import android.app.UiModeManager
import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.Composable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.window.layout.FoldingFeature
import androidx.window.layout.WindowInfoTracker
import com.gabrieli2806.gring.settings.Language
import com.gabrieli2806.gring.settings.ThemeMode
import com.gabrieli2806.gring.ui.AppRoot
import com.gabrieli2806.gring.ui.Loading
import com.gabrieli2806.gring.ui.Sub
import com.gabrieli2806.gring.ui.theme.GRingTheme
import com.gabrieli2806.gring.ui.theme.halo

class MainActivity : ComponentActivity() {
    private val vm: AppViewModel by viewModels()
    /** A page that a notification or Health Connect asked for. */
    private val page = mutableStateOf<Sub?>(null)

    private fun read(intent: Intent?) {
        page.value = when {
            intent?.action == AppWidgetManager.ACTION_APPWIDGET_CONFIGURE -> {
                // The widget is good as it is, whatever the person does next.
                setResult(RESULT_OK, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)))
                Sub.WIDGET
            }
            intent?.action?.contains("PERMISSION") == true -> Sub.HEALTH
            else -> Sub.entries.firstOrNull { it.name == intent?.getStringExtra(PAGE) } ?: return
        }
    }

    override fun attachBaseContext(base: Context) { super.attachBaseContext(base); Language.override(base)?.let(::applyOverrideConfiguration) }
    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); read(intent) }
    override fun onResume() { super.onResume(); vm.resumed() }

    companion object { const val PAGE = "page" }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) read(intent)
        setContent {
            val settings by vm.settings.collectAsStateWithLifecycle()
            val snapshot by vm.snapshot.collectAsStateWithLifecycle()
            val snap = snapshot
            settings?.let { s ->
                LaunchedEffect(s.themeMode) { applyNightMode(s.themeMode) }
                GRingTheme(s) {
                    val dark = halo.dark
                    LaunchedEffect(dark) {
                        val clear = android.graphics.Color.TRANSPARENT
                        val style = if (dark) SystemBarStyle.dark(clear) else SystemBarStyle.light(clear, clear)
                        enableEdgeToEdge(style, style)
                    }
                    if (snap == null) Loading() else AppRoot(vm, snap, s, rememberFold(), page.value) { page.value = null }
                }
            }
        }
    }
}

/** Tells Android about the theme, so the launch screen matches it next time. */
private fun Activity.applyNightMode(mode: ThemeMode) {
    if (Build.VERSION.SDK_INT < 31) return
    getSystemService(UiModeManager::class.java).setApplicationNightMode(
        when (mode) { ThemeMode.SYSTEM -> UiModeManager.MODE_NIGHT_AUTO; ThemeMode.LIGHT -> UiModeManager.MODE_NIGHT_NO; ThemeMode.DARK -> UiModeManager.MODE_NIGHT_YES },
    )
}

@Composable
private fun rememberFold(): FoldingFeature? {
    val activity = LocalActivity.current ?: return null
    val fold by produceState<FoldingFeature?>(null, activity) {
        WindowInfoTracker.getOrCreate(activity).windowLayoutInfo(activity).collect { info ->
            value = info.displayFeatures.filterIsInstance<FoldingFeature>().firstOrNull()
        }
    }
    return fold
}
