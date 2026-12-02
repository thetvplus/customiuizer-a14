package tv.withaibuild.customiuizer.mods.statusicons

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.view.View
import tv.withaibuild.customiuizer.utils.G4RoundRectGeometry
import tv.withaibuild.customiuizer.utils.PrefMap
import java.lang.ref.WeakReference
import kotlin.math.roundToInt

internal enum class IosBatteryState(val key: String) {
    NORMAL("normal"), FULL("full"), LOW("low"), SAVER("saver"), CHARGING("charging"), QUICK("quick");

    companion object {
        fun resolve(level: Int, saver: Boolean, low: Boolean, charging: Boolean, quick: Boolean) = when {
            saver -> SAVER
            low -> LOW
            charging && quick -> QUICK
            charging -> CHARGING
            level == 100 -> FULL
            else -> NORMAL
        }
    }
}

internal data class IosBatteryPalette(private val colors: List<Int>) {
    fun color(state: IosBatteryState, foreground: Int): Int {
        val configured = colors[state.ordinal]
        if (configured != Color.TRANSPARENT) return configured
        val lightInk = Color.luminance(foreground) > .5f
        return when (state) {
            IosBatteryState.NORMAL -> foreground
            IosBatteryState.FULL -> colors[IosBatteryState.NORMAL.ordinal].takeIf { it != 0 } ?: foreground
            IosBatteryState.LOW -> if (lightInk) 0xffff453a.toInt() else 0xffff3b30.toInt()
            IosBatteryState.SAVER -> if (lightInk) 0xffffd60a.toInt() else 0xffffcc00.toInt()
            IosBatteryState.CHARGING, IosBatteryState.QUICK ->
                if (lightInk) 0xff30d158.toInt() else 0xff34c759.toInt()
        }
    }

    companion object {
        private const val PREFIX = "system_statusbar_ios_battery_color_"
        val keys = IosBatteryState.entries.map { PREFIX + it.key }
        fun read(prefs: PrefMap) = IosBatteryPalette(keys.map { prefs.getInt(it, Color.TRANSPARENT) })
    }
}

/** Preserve native semantics and allocation while exactly one view paints the glyphs. */
internal class BatteryChildren {
    private val number = Child(View.INVISIBLE)
    private val charging = Child(View.GONE)
    private var chargingStyle = -1

    fun number(view: View?) = number.set(view)

    fun charging(view: View?, style: Int) {
        if (chargingStyle != style || view == null) charging.release(restore = false)
        chargingStyle = style
        charging.set(view)
    }

    fun release(style: Int, isCharging: Boolean, legacy: Boolean) {
        number.release(restore = style == 1)
        charging.release(restore = isCharging && if (chargingStyle == 1) style == 1 || style == 2
            else !legacy && (style == 0 || style == 3))
    }

    private class Child(private val hidden: Int) {
        private var ref: WeakReference<View>? = null
        private var native = View.VISIBLE

        fun set(view: View?) {
            if (ref?.get() !== view) {
                release(restore = true)
                if (view == null) return
                ref = WeakReference(view)
                native = view.visibility
            }
            if (view != null && view.visibility != hidden) {
                native = view.visibility
                if (native == View.VISIBLE) view.visibility = hidden
            }
        }

        fun release(restore: Boolean) {
            ref?.get()?.let { if (restore && it.visibility == hidden) it.visibility = native }
            ref = null
        }
    }
}

/** Unit paths are cached. Only glyph changes rebuild the knockout path. */
internal class IosBatteryInk {
    val children = BatteryChildren()
    var active = false
    private val track = Paint(Paint.ANTI_ALIAS_FLAG)
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val outline = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val symbol = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 10f }
    private val condensed = Typeface.create("sans-serif-condensed", Typeface.BOLD)
    private val frame = Path().apply { G4RoundRectGeometry.build(this, BODY_WIDTH, HEIGHT, 3.5f) }
    private val rim = Path().apply { G4RoundRectGeometry.build(this, BODY_WIDTH - 1f, HEIGHT - 1f, 3f); offset(.5f, .5f) }
    private val pin = Path().apply {
        addRoundRect(BODY_WIDTH + 1f, 3.5f, WIDTH, 8f, .625f, .625f, Path.Direction.CW)
    }
    private val glyph = Path()
    private val number = Path()
    private val bounds = RectF()
    private val matrix = Matrix()
    private var level = -1
    private var inline = false
    private var bolt = false
    private var rtl = false

    fun update(level: Int, foreground: Int, state: IosBatteryState, palette: IosBatteryPalette,
        inline: Boolean = false, bolt: Boolean = false, rtl: Boolean = false,
    ) {
        fill.color = palette.color(state, foreground)
        track.color = withOpacity(foreground, .28f)
        outline.color = withOpacity(foreground, .42f)
        symbol.color = foreground
        if (this.level == level && this.inline == inline && this.bolt == bolt && this.rtl == rtl) return
        this.level = level
        this.inline = inline
        this.bolt = bolt
        this.rtl = rtl
        glyph.rewind()
        if (inline) {
            val label = level.toString()
            number.rewind()
            symbol.typeface = if (bolt) condensed else Typeface.DEFAULT_BOLD
            symbol.getTextPath(label, 0, label.length, 0f, 0f, number)
            number.computeBounds(bounds, true)
            if (!bounds.isEmpty) {
                val scale = minOf((if (bolt) 13.3f else 16.5f) / bounds.width(), 8.25f / bounds.height())
                matrix.setTranslate(-bounds.centerX(), -bounds.centerY())
                matrix.postScale(if (rtl) -scale else scale, scale)
                matrix.postTranslate(BODY_WIDTH / 2f - if (bolt) 2.6f else 0f, HEIGHT / 2f)
                number.transform(matrix, glyph)
            }
        }
        if (bolt) addBolt(if (inline) 17.35f else BODY_WIDTH / 2f)
    }

    private fun addBolt(center: Float) {
        glyph.moveTo(center + .45f, 1.9f)
        glyph.lineTo(center - 2.1f, 6.1f)
        glyph.lineTo(center - .18f, 6.1f)
        glyph.lineTo(center - .72f, 9.65f)
        glyph.lineTo(center + 2.2f, 5.05f)
        glyph.lineTo(center + .35f, 5.05f)
        glyph.close()
    }

    fun draw(canvas: Canvas, view: View): Boolean {
        if (!active) return false
        val width = view.width - view.paddingLeft - view.paddingRight
        val height = view.height - view.paddingTop - view.paddingBottom
        if (width <= 0 || height <= 0) return false
        val scale = minOf(width / WIDTH, height / HEIGHT, view.resources.displayMetrics.density)
        val saved = canvas.save()
        try {
            canvas.translate(view.paddingLeft + (width - WIDTH * scale) * .5f,
                view.paddingTop + (height - HEIGHT * scale) * .5f)
            canvas.scale(scale, scale)
            if (rtl) {
                canvas.translate(WIDTH, 0f)
                canvas.scale(-1f, 1f)
            }
            canvas.drawPath(pin, track)
            if (!inline) {
                outline.strokeWidth = scale.roundToInt().coerceAtLeast(1) / scale
                canvas.drawPath(rim, outline)
            }
            val inset = if (inline) 0f else 2f
            val edge = inset + (BODY_WIDTH - 2f * inset) * level / 100f
            val filled = canvas.save()
            try {
                canvas.clipRect(inset, inset, edge, HEIGHT - inset)
                if (!glyph.isEmpty) canvas.clipOutPath(glyph)
                if (inline) canvas.drawPath(frame, fill)
                else canvas.drawRoundRect(inset, inset, edge, HEIGHT - inset,
                    minOf(1.55f, (edge - inset) * .5f), 1.55f, fill)
            } finally { canvas.restoreToCount(filled) }
            val remaining = canvas.save()
            try {
                canvas.clipRect(edge, 0f, BODY_WIDTH, HEIGHT)
                if (inline) canvas.drawPath(frame, track)
                if (!glyph.isEmpty) canvas.drawPath(glyph, symbol)
            } finally { canvas.restoreToCount(remaining) }
        } finally { canvas.restoreToCount(saved) }
        return true
    }

    private fun withOpacity(color: Int, opacity: Float) =
        (color and 0xffffff) or ((Color.alpha(color) * opacity).roundToInt() shl 24)

    companion object {
        // Compact UIKitCore profile in 22G100 and 24B156. The ROM view caps the drawn size.
        private const val BODY_WIDTH = 22f
        private const val WIDTH = 24.25f
        private const val HEIGHT = 11.5f
    }
}
