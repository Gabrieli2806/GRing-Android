package com.gabrieli2806.gring.ui.screens

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.gabrieli2806.gring.AppViewModel
import com.gabrieli2806.gring.R
import com.gabrieli2806.gring.ring.RingState
import com.gabrieli2806.gring.settings.AppSettings
import com.gabrieli2806.gring.settings.WidgetValue
import com.gabrieli2806.gring.shared.Snapshot
import com.gabrieli2806.gring.ui.components.*
import com.gabrieli2806.gring.ui.theme.*
import com.gabrieli2806.gring.widget.HaloWidget

/** The widget as it will look, and what each of its lines shows. */
@Composable
fun WidgetScreen(snap: Snapshot, s: AppSettings, ring: RingState, vm: AppViewModel, onBack: () -> Unit) {
    val c = halo
    val context = LocalContext.current
    val config = LocalConfiguration.current
    val tick = rememberTick()
    val widgets = remember { AppWidgetManager.getInstance(context) }
    var line by rememberSaveable { mutableIntStateOf(0) }
    Page(stringResource(R.string.widget), stringResource(R.string.widget_page_detail), onBack, second = {
        Panel(Modifier.enter(2), PaddingValues(20.dp, 16.dp)) {
            Heading(stringResource(R.string.widget_lines), Modifier.padding(bottom = 12.dp))
            Segments(s.widget.indices.map { stringResource(R.string.widget_line, it + 1) }, line) { line = it }
            Spacer(Modifier.height(6.dp))
            WidgetValue.entries.forEachIndexed { i, v ->
                if (i > 0) Rule()
                val on = s.widget[line] == v
                Row(
                    Modifier.fillMaxWidth().selectable(on, remember { MutableInteractionSource() }, null, role = Role.RadioButton) { tick(true); vm.edit { setWidgetLine(s.widget, line, v) } }.heightIn(min = 54.dp).padding(vertical = 8.dp),
                    Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
                ) {
                    Box(Modifier.size(10.dp).clip(CircleShape).background(HaloWidget.color(v, c)))
                    T(stringResource(HaloWidget.name(v)), Modifier.weight(1f), if (on) Type.strong else Type.body)
                    T(HaloWidget.text(context, v, snap, s, ring.battery), style = Type.small, color = c.muted, maxLines = 1)
                    Box(Modifier.size(22.dp)) { if (on) Glyph(Icons.Check, c.accent, 22.dp) }
                }
            }
        }
    }) {
        val picture = remember(snap, s, ring.battery, config) { HaloWidget.draw(context, snap, s, ring.battery, 320, 150).asImageBitmap() }
        Image(picture, stringResource(R.string.widget_preview), Modifier.enter(1).fillMaxWidth().aspectRatio(320f / 150f))
        T(stringResource(R.string.widget_hint), Modifier.padding(horizontal = 6.dp), Type.small, c.muted)
        if (widgets.isRequestPinAppWidgetSupported) MainButton(stringResource(R.string.widget_add)) { widgets.requestPinAppWidget(ComponentName(context, HaloWidget::class.java), null, null) }
    }
}
