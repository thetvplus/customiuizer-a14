package tv.withaibuild.customiuizer.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.inset
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import tv.withaibuild.customiuizer.R

@Composable
internal fun SettingsChoiceDialog(title: String, selected: Boolean, onSelect: (Boolean) -> Unit, dismiss: () -> Unit) {
    SettingsDialog(onDismissRequest = dismiss, title = { Text(title) },
        text = {
            Column(Modifier.selectableGroup().verticalScroll(rememberScrollState())) {
                for (vintage in listOf(false, true)) {
                    Row(Modifier.fillMaxWidth().testTag(if (vintage) "style.vintage" else "style.default")
                        .selectable(selected == vintage, role = Role.RadioButton, onClick = { onSelect(vintage) })
                        .heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically) {
                        SettingsRadio(selected == vintage)
                        Text(stringResource(if (vintage) R.string.appearance_vintage else R.string.appearance_default),
                            Modifier.padding(start = 12.dp), style = MaterialTheme.typography.bodyLarge)
                    }
                }
            }
        }, confirmButton = {},
        dismissButton = { SettingsButton(onClick = dismiss) { Text(stringResource(android.R.string.cancel)) } })
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SettingsDialog(onDismissRequest: () -> Unit, title: @Composable () -> Unit,
    text: @Composable () -> Unit, confirmButton: @Composable () -> Unit,
    dismissButton: (@Composable () -> Unit)? = null,
    textContentColor: Color = AlertDialogDefaults.textContentColor,
) {
    val v = LocalVintage.current
    if (v == null) AlertDialog(onDismissRequest, confirmButton, dismissButton = dismissButton,
        title = title, text = text, textContentColor = textContentColor)
    else BasicAlertDialog(onDismissRequest) {
        VintageForm(v, title, text, dismissButton, confirmButton)
    }
}

@Composable
internal fun VintageForm(
    v: Vintage,
    title: @Composable () -> Unit,
    content: @Composable () -> Unit,
    cancel: (@Composable () -> Unit)?,
    confirm: @Composable () -> Unit,
    input: Boolean = false,
) {
    // Lists scroll within the frame. With an IME, the whole form must scroll.
    val frame = Modifier.fillMaxWidth().background(v.colors.surface).bevel(v).padding(3.dp)
    Column(if (input) frame.verticalScroll(rememberScrollState()) else frame) {
        Row(Modifier.fillMaxWidth().background(v.title).padding(horizontal = 12.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Spacer(Modifier.size(7.dp).background(v.signal))
            CompositionLocalProvider(LocalContentColor provides Color.White) {
                ProvideTextStyle(v.type.titleMedium, title)
            }
        }
        val body = if (input) Modifier else Modifier.weight(1f, fill = false)
        Box(body.fillMaxWidth().padding(10.dp).background(v.well).bevel(v, recessed = true)
            .padding(horizontal = 12.dp, vertical = 6.dp)) {
            CompositionLocalProvider(LocalContentColor provides v.ink) {
                ProvideTextStyle(v.type.bodyMedium, content)
            }
        }
        FlowRow(Modifier.align(Alignment.End).padding(start = 10.dp, end = 10.dp, bottom = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
            cancel?.invoke()
            confirm()
        }
    }
}

@Composable
internal fun SettingsButton(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true,
    selected: Boolean? = null, content: @Composable RowScope.() -> Unit,
) {
    val v = LocalVintage.current
    if (v == null) {
        TextButton(onClick, modifier, enabled, content = content)
        return
    }
    val key = if (selected == null) modifier.clickable(enabled, role = Role.Button, onClick = onClick)
        else modifier.selectable(selected, enabled, role = Role.RadioButton, onClick = onClick)
    Row(key.sizeIn(minHeight = 48.dp, minWidth = 72.dp).padding(vertical = 5.dp)
        .background(if (selected == true) v.colors.primaryContainer else v.key).bevel(v, recessed = selected == true)
        .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
        CompositionLocalProvider(LocalContentColor provides if (enabled) v.ink else v.colors.onSurfaceVariant) {
            ProvideTextStyle(v.type.labelLarge) { content() }
        }
    }
}

@Composable
internal fun SettingsRadio(selected: Boolean, enabled: Boolean = true) {
    val v = LocalVintage.current
    if (v == null) RadioButton(selected, onClick = null, enabled = enabled)
    else Canvas(Modifier.size(22.dp)) {
        val u = 1.dp.toPx()
        // A recessed socket, lit from above. Keep the state legible without color.
        drawCircle(v.light)
        drawCircle(v.shade, 10*u, center - Offset(.6f*u, .6f*u))
        drawCircle(v.edge, 9*u)
        drawCircle(if (enabled) v.well else v.key, 8*u)
        if (selected) drawCircle(if (enabled) v.colors.primary else v.colors.onSurfaceVariant, 5.5f*u)
    }
}

@Composable
internal fun SettingsCheck(checked: Boolean, enabled: Boolean = true) {
    val v = LocalVintage.current
    if (v == null) Checkbox(checked, null, enabled = enabled)
    else Canvas(Modifier.size(22.dp)) {
        val u = 1.dp.roundToPx().toFloat()
        val accent = if (enabled) v.colors.primary else v.colors.onSurfaceVariant
        drawRect(if (checked) accent else if (enabled) v.well else v.key)
        relief(v.shade, v.light)
        relief(v.edge, if (checked) accent else v.shade, inset = u)
        if (checked) {
            val mark = if (enabled) v.colors.onPrimary else v.colors.surface
            val corner = Offset(size.width * .425f, size.height * .69f)
            val stroke = 2.7.dp.toPx()
            drawLine(mark, Offset(size.width * .22f, center.y), corner, stroke)
            drawCircle(mark, stroke / 2, corner)
            drawLine(mark, corner, Offset(size.width * .79f, size.height * .29f), stroke)
        }
    }
}

private fun DrawScope.grip(v: Vintage) {
    drawRect(v.key)
    relief(v.light, v.shade)
    val u = 1.dp.toPx()
    for (i in -1..1) {
        val x = center.x + i * 4 * u
        drawRect(v.shade, Offset(x - u, center.y - 5 * u), Size(u, 10 * u))
        drawRect(v.light, Offset(x, center.y - 5 * u), Size(u, 10 * u))
    }
}

@Composable
internal fun VintageSliderThumb(v: Vintage) {
    Canvas(Modifier.size(24.dp, 30.dp)) {
        drawRect(v.edge)
        inset(1.dp.toPx()) { grip(v) }
        drawRect(v.signal, Offset(center.x - 1.dp.toPx(), 1.dp.toPx()), Size(2.dp.toPx(), 5.dp.toPx()))
    }
}

@Composable
@OptIn(ExperimentalMaterial3Api::class)
internal fun VintageSliderTrack(v: Vintage, state: SliderState, valueRange: ClosedFloatingPointRange<Float>) {
    Canvas(Modifier.fillMaxWidth().height(28.dp)) {
        val u = 1.dp.toPx()
        val pos = valueRange.let { ((state.value - it.start) / (it.endInclusive - it.start)).coerceIn(0f, 1f) }
        val range = size.width * pos
        val start = if (layoutDirection == LayoutDirection.Rtl) size.width - range else 0f
        inset(0f, 11 * u) {
            drawRect(v.edge)
            drawRect(v.colors.primary, Offset(start, 0f), Size(range, size.height))
            relief(v.edge, v.light)
        }
        for (i in 0..20) drawRect(v.colors.onSurfaceVariant, Offset(i * (size.width - u) / 20, 20 * u),
            Size(u, if (i % 5 == 0) 6 * u else 3 * u))
    }
}

@Composable
internal fun VintageSwitch(v: Vintage, checked: Boolean) {
    val position = animateFloatAsState(if (checked) 1f else 0f, tween(105), label = "switch travel")
    Canvas(Modifier.size(54.dp, 28.dp)) {
        val u = 1.dp.toPx()
        drawRect(Color(0xff24282a))
        relief(v.edge, v.light)
        val rtl = layoutDirection == LayoutDirection.Rtl
        val x = if (rtl == checked) 40 * u else 14 * u
        if (checked) drawRect(v.signal, Offset(x - 1.5f * u, 8 * u), Size(3 * u, 12 * u))
        else drawCircle(Color(0xffc3c6c4), 4 * u, Offset(x, center.y), style = Stroke(1.5f * u))
        val progress = if (rtl) 1f - position.value else position.value
        val left = (2 + 24 * progress) * u
        inset(left, 2 * u, size.width - left - 26 * u, 2 * u) { grip(v) }
    }
}

internal fun isMainDirectory(key: String?) = when (key) {
    "pref_key_system", "pref_key_launcher", "pref_key_controls", "pref_key_various" -> true
    else -> false
}

// Small original pictograms for the four primary directories. The fine strokes
// stay vector-based at all densities. No icon bitmap or font is loaded.
@Composable
internal fun VintageDirectoryIcon(key: String?, v: Vintage) {
    Canvas(Modifier.size(38.dp)) {
        val body = Color(0xffc7cbc9)
        val black = Color(0xff242729)
        val shine = Color(0xfffafaf4)
        val steel = Color(0xff717d80)
        scale(size.width / 36f, pivot = Offset.Zero) {
            fun block(c: Color, x: Int, y: Int, w: Int, h: Int) =
                drawRect(c, Offset(x.toFloat(), y.toFloat()), Size(w.toFloat(), h.toFloat()))
            fun plate(x: Int, y: Int, w: Int, h: Int) {
                block(black, x, y, w, h)
                block(steel, x + 1, y + 1, w - 2, h - 2)
                block(shine, x + 1, y + 1, w - 4, h - 4)
                block(body, x + 2, y + 2, w - 5, h - 5)
            }
            when (key) {
                "pref_key_system" -> {
                    for (i in 8..26 step 4) { block(black, i, 3, 2, 30); block(black, 3, i, 30, 2) }
                    plate(6, 6, 24, 24)
                    block(black, 10, 10, 15, 15); block(steel, 11, 11, 13, 1)
                    block(v.signal, 12, 20, 3, 3)
                }
                "pref_key_launcher" -> {
                    plate(7, 26, 22, 6); plate(2, 4, 32, 23)
                    block(black, 6, 8, 23, 15); block(Color(0xff476d71), 7, 9, 21, 13)
                    block(shine, 10, 11, 13, 9); block(black, 10, 11, 13, 2)
                    block(v.signal, 24, 24, 4, 1)
                }
                "pref_key_controls" -> {
                    plate(3, 3, 30, 30)
                    for (i in 0..2) {
                        val x = 9 + i * 8
                        val y = when (i) { 0 -> 14; 1 -> 8; else -> 19 }
                        block(black, x, 7, 2, 21); block(shine, x + 2, 7, 1, 21)
                        block(black, x - 2, y, 6, 7); block(if (i == 1) v.signal else shine, x - 1, y + 1, 4, 4)
                    }
                }
                else -> {
                    block(black, 11, 5, 14, 7); block(v.colors.surface, 14, 7, 8, 4)
                    plate(2, 10, 32, 20); block(black, 3, 18, 30, 2)
                    block(shine, 4, 20, 27, 1); block(black, 14, 16, 8, 7)
                    block(v.signal, 15, 17, 6, 4)
                }
            }
        }
    }
}
