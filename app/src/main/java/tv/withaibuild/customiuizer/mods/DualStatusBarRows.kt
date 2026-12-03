package tv.withaibuild.customiuizer.mods

import android.content.Context
import android.graphics.Rect
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import tv.withaibuild.customiuizer.mods.statusicons.BatteryReadingText
import tv.withaibuild.customiuizer.utils.PrefMap
import kotlin.math.roundToInt

internal data class DualStatusBarHeight(
    val common: Int,
    val upper: Int,
    val lower: Int,
    val gap: Int,
    val dimensions: Dimensions? = null,
) {
    data class Dimensions(val upper: Int, val lower: Int, val gap: Int) {
        fun encode() = "$upper,$lower,$gap"

        companion object {
            fun decode(value: String): Dimensions? {
                val fields = value.split(',')
                if (fields.size != 3) return null
                val upper = fields[0].toIntOrNull()?.takeIf { it in 0..MAX_UPPER_DP } ?: return null
                val lower = fields[1].toIntOrNull()?.takeIf { it in MIN_ROW_DP..MAX_LOWER_DP } ?: return null
                val gap = fields[2].toIntOrNull()?.takeIf { it in 0..MAX_GAP_DP } ?: return null
                return Dimensions(upper.takeIf { it >= MIN_ROW_DP } ?: 0, lower, gap)
            }
        }
    }

    data class Rows(val upper: Int, val lower: Int, val gap: Int) {
        val total: Int get() = upper + lower + gap

        fun withTotal(total: Int, minimumUpper: Int): Rows {
            val change = total - this.total
            val rowSpace = total - gap
            val lowerBound = maxOf(minimumUpper, rowSpace - MAX_LOWER_DP)
            val upperBound = minOf(maxOf(MAX_UPPER_DP, minimumUpper), rowSpace - MIN_ROW_DP)
            val newUpper = (upper + change / 2).coerceIn(lowerBound, upperBound)
            return Rows(newUpper, rowSpace - newUpper, gap)
        }
    }

    fun resolve(native: Int, density: Float, safeTop: Int): Rows {
        val minimum = (MIN_ROW_DP * density).roundToInt()
        val explicitUpper = dimensions?.upper?.takeIf { it != 0 }
        return Rows(
            (explicitUpper?.let { (it * density).roundToInt() }
                ?: (native + ((if (dimensions == null) common + upper else 0) * density).roundToInt()))
                .coerceAtLeast(maxOf(minimum, safeTop)),
            lowerHeight(density),
            spacing(density),
        )
    }

    // The system publishes the total. Subtract the same lower-row and spacing budget
    // to preserve the ROM-sized upper row, including its single native top padding.
    fun split(available: Int, density: Float, nativeTopPadding: Int, safeTop: Int): Rows {
        val spacing = spacing(density).coerceAtMost((available - 2).coerceAtLeast(0))
        val rowSpace = (available - spacing).coerceAtLeast(0)
        if (rowSpace < 2) return Rows(rowSpace, 0, spacing)
        val minimum = (MIN_ROW_DP * density).roundToInt()
        val minimumUpper = maxOf(1, safeTop, minimum - nativeTopPadding).coerceAtMost(rowSpace - 1)
        val lowerHeight = lowerHeight(density).coerceIn(1, rowSpace - minimumUpper)
        return Rows(rowSpace - lowerHeight, lowerHeight, spacing)
    }

    private fun lowerHeight(density: Float): Int =
        ((dimensions?.lower ?: (LOWER_ROW_DP + common + lower).coerceAtLeast(MIN_ROW_DP)) * density)
            .roundToInt().coerceAtLeast(1)

    private fun spacing(density: Float) = ((dimensions?.gap ?: gap) * density).roundToInt()

    fun usesNativeUpper() = dimensions?.let { it.upper == 0 } ?: (common + upper == 0)

    companion object {
        const val LOWER_ROW_DP = 21
        const val MIN_ROW_DP = 16
        const val MAX_UPPER_DP = 100
        const val MAX_LOWER_DP = 80
        const val MAX_GAP_DP = 24

        const val COMMON_PREF = "system_statusbar_dualrows_height"
        const val UPPER_PREF = "system_statusbar_dualrows_upper_height"
        const val LOWER_PREF = "system_statusbar_dualrows_lower_height"
        const val GAP_PREF = "system_statusbar_dualrows_gap"
        const val DIMENSIONS_PREF = "system_statusbar_dualrows_dimensions"

        fun isHeightPreference(key: String?) =
            key == DIMENSIONS_PREF || key == COMMON_PREF || key == UPPER_PREF || key == LOWER_PREF || key == GAP_PREF

        fun read(prefs: PrefMap) = DualStatusBarHeight(
            prefs.getInt(COMMON_PREF, 12).coerceIn(0, 24) - 12,
            prefs.getInt(UPPER_PREF, 12).coerceIn(0, 24) - 12,
            prefs.getInt(LOWER_PREF, 12).coerceIn(0, 24) - 12,
            prefs.getInt(GAP_PREF, 0).coerceIn(0, 12),
            Dimensions.decode(prefs.getString(DIMENSIONS_PREF, "")),
        )
    }
}

/**
 * Consumes the same height the native WindowController places in its FRAME providers.
 * The first row retains the ROM's cutout spacer and its native left/right branches.
 */
internal class DualStatusBarRows(
    context: Context,
    private var height: DualStatusBarHeight,
    private val upper: LinearLayout,
    private val lower: LinearLayout,
    private val upperStart: View,
    private val upperEnd: View,
    private val cutoutSpace: View?,
    offsetDp: Float,
) : FrameLayout(context) {
    private var offsetPx = offsetDp * resources.displayMetrics.density
    private var windowHeight = 0
    private var cutoutLeftWidth = -1
    private var cutoutRightWidth = -1
    var readingBesideNotifications: BatteryReadingText? = null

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

    fun updateWindowBounds(window: Int, offset: Float, dimensions: DualStatusBarHeight = height) {
        if (windowHeight == window && offsetPx == offset && height == dimensions) return
        windowHeight = window
        offsetPx = offset
        height = dimensions
        requestLayout()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val measured = MeasureSpec.getSize(heightMeasureSpec)
        val boundedHeight = if (windowHeight > 0) minOf(measured, windowHeight) else measured
        val available = (boundedHeight - paddingTop - paddingBottom).coerceAtLeast(0)
        val density = resources.displayMetrics.density
        val cutout = rootWindowInsets?.displayCutout
        val safeTop = (cutout?.safeInsetTop ?: 0) - paddingTop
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
        readingBesideNotifications?.refreshNotificationWidth()
        val bounds = if (cutoutSpace?.visibility == VISIBLE) cutout?.boundingRectTop else null
        withUpperCutout(MeasureSpec.getSize(widthMeasureSpec), bounds) {
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        }
    }

    internal inline fun withUpperCutout(width: Int, cutout: Rect?, measure: () -> Unit) {
        val space = cutoutSpace
        if (cutout != null && !cutout.isEmpty && space != null && space.parent === upper && space.visibility == VISIBLE &&
            upperStart.parent === upper && upperEnd.parent === upper) {
            val leading = upperStart.layoutParams as LinearLayout.LayoutParams
            val trailing = upperEnd.layoutParams as LinearLayout.LayoutParams
            val start = (parent as View).paddingLeft + (layoutParams as LayoutParams).leftMargin + paddingLeft
            val leftWidth = cutout.left - start
            val rightWidth = start + width - paddingLeft - paddingRight - cutout.right
            if (leftWidth > 0 && rightWidth > 0 && leading.width == 0 && trailing.width == 0 &&
                leading.weight > 0 && trailing.weight > 0) {
                val rtl = upper.layoutDirection == View.LAYOUT_DIRECTION_RTL
                val first = if (rtl) trailing else leading
                val last = if (rtl) leading else trailing
                val spacer = space.layoutParams as LinearLayout.LayoutParams
                val originalWidth = spacer.width
                val firstWeight = first.weight
                val lastWeight = last.weight
                val totalWeight = firstWeight + lastWeight
                if (cutoutLeftWidth != leftWidth || cutoutRightWidth != rightWidth) upper.forceLayout()
                cutoutLeftWidth = leftWidth
                cutoutRightWidth = rightWidth
                try {
                    spacer.width = cutout.width()
                    first.weight = totalWeight * leftWidth / (leftWidth + rightWidth)
                    last.weight = totalWeight - first.weight
                    measure()
                } finally {
                    // The ROM owns these params and can change layout mode without recreating the bar.
                    first.weight = firstWeight
                    last.weight = lastWeight
                    spacer.width = originalWidth
                }
                return
            }
        }
        if (cutoutLeftWidth >= 0) {
            upper.forceLayout()
            cutoutLeftWidth = -1
        }
        measure()
    }

    private fun applyVerticalPadding(row: LinearLayout, top: Int, bottom: Int) {
        if (row.paddingTop != top || row.paddingBottom != bottom) {
            row.setPaddingRelative(row.paddingStart, top, row.paddingEnd, bottom)
        }
    }
}
