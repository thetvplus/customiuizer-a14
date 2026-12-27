package tv.withaibuild.customiuizer.ui

import android.content.Context
import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.interaction.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import tv.withaibuild.customiuizer.R

// Local UI preference, deliberately outside the module's shared settings and backups.
internal fun Context.settingsAppearance() = getSharedPreferences("settings_appearance", Context.MODE_PRIVATE)
internal var Context.vintageSelected: Boolean
    get() = try {
        settingsAppearance().getString("style", null) == "vintage"
    } catch (_: ClassCastException) {
        false
    }
    set(enabled) {
        settingsAppearance().edit().putString("style", if (enabled) "vintage" else "default").apply()
    }

internal val LocalVintage = staticCompositionLocalOf<Vintage?> { null }

@Immutable
internal class Vintage(
    val colors: ColorScheme, val dark: Boolean, val key: Color, val well: Color,
    val light: Color, val shade: Color, val edge: Color,
) {
    val title = if (dark) Color(0xff353b3b) else Color(0xff5c605e)
    val ink get() = colors.onSurface
    val signal = Color(0xfff48436)
    val indication: IndicationNodeFactory = KeyFeedback(edge, light, colors.primary)
    private val square = RoundedCornerShape(0.dp)
    val shapes = Shapes(square, square, square, square, square)
    val type = settingsTypography.let { base ->
        base.copy(
            headlineSmall = base.headlineSmall.copy(fontSize = 19.sp, lineHeight = 25.sp, fontWeight = FontWeight.Bold),
            titleLarge = base.titleLarge.copy(fontSize = 19.sp, lineHeight = 25.sp, fontWeight = FontWeight.Bold),
            titleMedium = base.titleMedium.copy(fontSize = 17.sp, lineHeight = 23.sp, fontWeight = FontWeight.SemiBold),
            bodyLarge = base.bodyLarge.copy(fontSize = 16.sp, lineHeight = 22.sp, letterSpacing = 0.sp, fontWeight = FontWeight.SemiBold),
            bodyMedium = base.bodyMedium.copy(fontSize = 14.sp, lineHeight = 20.sp, letterSpacing = 0.sp),
            labelLarge = base.labelLarge.copy(fontWeight = FontWeight.Bold, letterSpacing = .25.sp),
            labelMedium = base.labelMedium.copy(fontSize = 13.sp, lineHeight = 18.sp, fontWeight = FontWeight.Bold),
        )
    }
}

internal fun Context.vintagePalette(): Vintage {
    val dark = resources.configuration.isNightModeActive
    fun colorResource(id: Int) = Color(getColor(id))
    val desk = colorResource(R.color.vintage_desk)
    val panel = colorResource(R.color.vintage_panel)
    val key = colorResource(R.color.vintage_key)
    val well = colorResource(R.color.vintage_well)
    val light = colorResource(R.color.vintage_light)
    val shade = colorResource(R.color.vintage_shade)
    val edge = colorResource(R.color.vintage_edge)
    val ink = colorResource(R.color.vintage_ink)
    val muted = colorResource(R.color.vintage_muted)
    val accent = colorResource(R.color.vintage_accent)
    val base = if (dark) darkColorScheme() else lightColorScheme()
    val selection = if (dark) Color(0xff275052) else Color(0xffbed9d6)
    return Vintage(base.copy(
        primary = accent, onPrimary = well, secondary = accent, onSecondary = well,
        primaryContainer = selection, secondaryContainer = selection,
        onPrimaryContainer = ink, onSecondaryContainer = ink,
        background = desk, onBackground = ink, surface = panel, surfaceTint = accent,
        surfaceContainerLowest = well, surfaceContainerLow = panel, surfaceContainer = panel,
        surfaceContainerHigh = panel, surfaceContainerHighest = key, surfaceVariant = key,
        onSurface = ink, onSurfaceVariant = muted, outline = muted, outlineVariant = shade,
    ), dark, key, well, light, shade, edge)
}

// Physical light comes from the upper left, independent of text direction.
// Align every edge to device pixels, including fractional display densities.
internal fun DrawScope.relief(light: Color, shade: Color, inset: Float = 0f, top: Boolean = true, bottom: Boolean = true) {
    val line = 1.dp.roundToPx().coerceAtLeast(1).toFloat()
    val y = if (top) inset else 0f
    val h = size.height - y - if (bottom) inset else 0f
    val w = size.width - inset * 2
    if (w < line * 2 || h < line * 2) return
    drawRect(light, Offset(inset, y), Size(line, h))
    if (top) drawRect(light, Offset(inset, y), Size(w, line))
    drawRect(shade, Offset(inset + w - line, y), Size(line, h))
    if (bottom) drawRect(shade, Offset(inset, y + h - line), Size(w, line))
}

internal fun Modifier.bevel(v: Vintage?, recessed: Boolean = false, top: Boolean = true, bottom: Boolean = true) =
    if (v == null) this else drawWithContent {
        drawContent()
        if (recessed) relief(v.edge, v.light, top = top, bottom = bottom)
        else relief(v.light, v.shade, top = top, bottom = bottom)
    }

// Foundation creates these nodes lazily for clickable/selectable/toggleable.
// Only the affected control redraws. No animation clock runs while held.
private data class KeyFeedback(val edge: Color, val light: Color, val focus: Color) : IndicationNodeFactory {
    override fun create(interactionSource: InteractionSource): DelegatableNode = object : Modifier.Node(), DrawModifierNode {
        private var press: PressInteraction.Press? = null
        private var focused = false

        override fun onAttach() {
            // A lazy indication can be attached by the very press it needs to observe.
            coroutineScope.launch(start = CoroutineStart.UNDISPATCHED) {
                interactionSource.interactions.collect {
                    when (it) {
                        is PressInteraction.Press -> press = it
                        is PressInteraction.Release -> if (press === it.press) press = null else return@collect
                        is PressInteraction.Cancel -> if (press === it.press) press = null else return@collect
                        is FocusInteraction.Focus -> focused = true
                        is FocusInteraction.Unfocus -> focused = false
                        else -> return@collect
                    }
                    invalidateDraw()
                }
            }
        }

        override fun onDetach() { press = null; focused = false }

        override fun ContentDrawScope.draw() {
            if (press == null) drawContent() else {
                val d = 1.dp.roundToPx().toFloat()
                clipRect { translate(d, d) { this@draw.drawContent() } }
                drawRect(Color.Black.copy(alpha = .09f))
                relief(edge, light)
            }
            if (focused) relief(focus, focus, 2.dp.roundToPx().toFloat())
        }
    }
}
