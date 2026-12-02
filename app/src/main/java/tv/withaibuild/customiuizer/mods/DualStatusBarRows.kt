package tv.withaibuild.customiuizer.mods

import android.content.Context
import android.view.Surface
import android.widget.FrameLayout
import android.widget.LinearLayout
import tv.withaibuild.customiuizer.mods.utils.HookerClassHelper.AfterHookCallback
import tv.withaibuild.customiuizer.mods.utils.HookerClassHelper.MethodHook
import tv.withaibuild.customiuizer.utils.PrefMap
import tv.withaibuild.customiuizer.mods.utils.PreparedHookBatch
import tv.withaibuild.customiuizer.mods.utils.XposedHelpers
import kotlin.math.roundToInt

internal data class DualStatusBarHeight(
    val common: Int,
    val upper: Int,
    val lower: Int,
    val gap: Int,
) {
    data class Rows(val upper: Int, val lower: Int, val gap: Int) {
        val total: Int get() = upper + lower + gap
    }

    fun resolve(native: Int, density: Float, safeTop: Int): Rows {
        val minimum = (16 * density).roundToInt()
        return Rows(
            (native + ((common + upper) * density).roundToInt()).coerceAtLeast(maxOf(minimum, safeTop)),
            (native + ((common + lower) * density).roundToInt()).coerceAtLeast(minimum),
            (gap * density).roundToInt(),
        )
    }

    fun split(available: Int, density: Float, nativeTopPadding: Int, safeTop: Int): Rows {
        val spacing = (gap * density).roundToInt().coerceAtMost((available - 2).coerceAtLeast(0))
        val rowSpace = (available - spacing).coerceAtLeast(0)
        if (rowSpace < 2) return Rows(rowSpace, 0, spacing)
        val adjustment = ((common + upper) * density).roundToInt() -
            ((common + lower) * density).roundToInt()
        val minimum = (16 * density).roundToInt().coerceAtLeast(1)
        val minimumUpper = maxOf(1, safeTop, minimum - nativeTopPadding).coerceAtMost(rowSpace - 1)
        val maximumUpper = (rowSpace - minimum).coerceAtLeast(minimumUpper)
        val upperHeight = ((rowSpace + adjustment - nativeTopPadding) / 2)
            .coerceIn(minimumUpper, maximumUpper)
        return Rows(upperHeight, rowSpace - upperHeight, spacing)
    }

    companion object {
        fun read(prefs: PrefMap) = DualStatusBarHeight(
            prefs.getInt("system_statusbar_dualrows_height", 12).coerceIn(0, 24) - 12,
            prefs.getInt("system_statusbar_dualrows_upper_height", 12).coerceIn(0, 24) - 12,
            prefs.getInt("system_statusbar_dualrows_lower_height", 12).coerceIn(0, 24) - 12,
            prefs.getInt("system_statusbar_dualrows_gap", 0).coerceIn(0, 12),
        )
    }
}

/**
 * Consumes the same height the native WindowController places in its FRAME providers.
 * The first row retains the ROM's cutout spacer and its native left/right branches.
 */
internal class DualStatusBarRows(
    context: Context,
    private val height: DualStatusBarHeight,
    private val upper: LinearLayout,
    private val lower: LinearLayout,
    offsetDp: Float,
) : FrameLayout(context) {
    private var offsetPx = offsetDp * resources.displayMetrics.density
    private var windowHeight = 0

    init {
        clipChildren = true
        clipToPadding = true
        upper.clipChildren = true
        upper.clipToPadding = true
        lower.clipChildren = true
        lower.clipToPadding = true
        addView(upper, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        addView(lower, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    }

    fun updateWindowBounds(height: Int, offset: Float) {
        if (windowHeight == height && offsetPx == offset) return
        windowHeight = height
        offsetPx = offset
        requestLayout()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val measured = MeasureSpec.getSize(heightMeasureSpec)
        val boundedHeight = if (windowHeight > 0) minOf(measured, windowHeight) else measured
        val available = (boundedHeight - paddingTop - paddingBottom).coerceAtLeast(0)
        val density = resources.displayMetrics.density
        val safeTop = (rootWindowInsets?.displayCutout?.safeInsetTop ?: 0) - paddingTop
        val rows = height.split(available, density, paddingTop, safeTop)
        (upper.layoutParams as LayoutParams).height = rows.upper
        (lower.layoutParams as LayoutParams).apply {
            height = rows.lower
            topMargin = rows.upper + rows.gap
        }
        // Shift child alignment within the existing row by reserving padding on one edge.
        val maxPadding = minOf(rows.upper, rows.lower) / 3
        val offset = (offsetPx * 2).roundToInt().coerceIn(-maxPadding, maxPadding)
        val top = offset.coerceAtLeast(0)
        val bottom = (-offset).coerceAtLeast(0)
        applyVerticalPadding(upper, top, bottom)
        applyVerticalPadding(lower, top, bottom)
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    private fun applyVerticalPadding(row: LinearLayout, top: Int, bottom: Int) {
        if (row.paddingTop != top || row.paddingBottom != bottom) {
            row.setPaddingRelative(row.paddingStart, top, row.paddingEnd, bottom)
        }
    }

    companion object {
        fun installNativeHeight(loader: ClassLoader, height: DualStatusBarHeight) {
            val utils = XposedHelpers.findClass("com.android.internal.policy.SystemBarUtils", loader)
            val current = utils.getDeclaredMethod("getStatusBarHeight", Context::class.java)
            val rotated = utils.getDeclaredMethod("getStatusBarHeightForRotation", Context::class.java, Int::class.javaPrimitiveType)
            fun hook(rotationAware: Boolean) = object : MethodHook() {
                override fun after(callback: AfterHookCallback) {
                    if (callback.getThrowable() != null) return
                    val native = callback.getResult() as Int
                    if (native <= 0) return
                    val context = callback.getArg(0) as Context
                    val safeTop = if (height.common + height.upper < 0) {
                        val display = context.display
                        val cutout = display.cutout
                        val rotation = if (rotationAware) callback.getArg(1) as Int else display.rotation
                        if (cutout == null) 0 else when ((rotation - display.rotation) and 3) {
                            Surface.ROTATION_90 -> cutout.safeInsetRight
                            Surface.ROTATION_180 -> cutout.safeInsetBottom
                            Surface.ROTATION_270 -> cutout.safeInsetLeft
                            else -> cutout.safeInsetTop
                        }
                    } else 0
                    callback.setResult(height.resolve(native, context.resources.displayMetrics.density, safeTop).total)
                }
            }
            check(PreparedHookBatch().install(listOf(current to hook(false), rotated to hook(true))).isActive)
        }
    }
}
