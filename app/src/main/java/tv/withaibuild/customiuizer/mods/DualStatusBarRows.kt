package tv.withaibuild.customiuizer.mods

import android.content.Context
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import tv.withaibuild.customiuizer.utils.PrefMap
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
        val minimum = (MIN_ROW_DP * density).roundToInt()
        return Rows(
            (native + ((common + upper) * density).roundToInt()).coerceAtLeast(maxOf(minimum, safeTop)),
            lowerHeight(density),
            (gap * density).roundToInt(),
        )
    }

    // The system publishes the total. Subtract the same lower-row and spacing budget
    // to preserve the ROM-sized upper row, including its single native top padding.
    fun split(available: Int, density: Float, nativeTopPadding: Int, safeTop: Int): Rows {
        val spacing = (gap * density).roundToInt().coerceAtMost((available - 2).coerceAtLeast(0))
        val rowSpace = (available - spacing).coerceAtLeast(0)
        if (rowSpace < 2) return Rows(rowSpace, 0, spacing)
        val minimum = (MIN_ROW_DP * density).roundToInt()
        val minimumUpper = maxOf(1, safeTop, minimum - nativeTopPadding).coerceAtMost(rowSpace - 1)
        val lowerHeight = lowerHeight(density).coerceIn(1, rowSpace - minimumUpper)
        return Rows(rowSpace - lowerHeight, lowerHeight, spacing)
    }

    private fun lowerHeight(density: Float): Int =
        ((LOWER_ROW_DP + common + lower).coerceAtLeast(MIN_ROW_DP) * density).roundToInt().coerceAtLeast(1)

    companion object {
        private const val LOWER_ROW_DP = 21
        private const val MIN_ROW_DP = 16

        const val COMMON_PREF = "system_statusbar_dualrows_height"
        const val UPPER_PREF = "system_statusbar_dualrows_upper_height"
        const val LOWER_PREF = "system_statusbar_dualrows_lower_height"
        const val GAP_PREF = "system_statusbar_dualrows_gap"

        fun read(prefs: PrefMap) = DualStatusBarHeight(
            prefs.getInt(COMMON_PREF, 12).coerceIn(0, 24) - 12,
            prefs.getInt(UPPER_PREF, 12).coerceIn(0, 24) - 12,
            prefs.getInt(LOWER_PREF, 12).coerceIn(0, 24) - 12,
            prefs.getInt(GAP_PREF, 0).coerceIn(0, 12),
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
    private val upperStart: View,
    private val upperEnd: View,
    private val cutoutSpace: View?,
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
        alignUpperCutout(MeasureSpec.getSize(widthMeasureSpec))
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    private fun alignUpperCutout(width: Int) {
        val space = cutoutSpace ?: return
        if (space.parent !== upper || space.visibility != VISIBLE) return
        val bounds = rootWindowInsets?.displayCutout?.boundingRectTop ?: return
        val host = parent as? View ?: return
        val start = host.paddingLeft + (layoutParams as LayoutParams).leftMargin + paddingLeft
        val leftWidth = bounds.left - start
        val rightWidth = start + width - paddingLeft - paddingRight - bounds.right
        if (bounds.isEmpty || leftWidth <= 0 || rightWidth <= 0) return

        val leading = upperStart.layoutParams as LinearLayout.LayoutParams
        val trailing = upperEnd.layoutParams as LinearLayout.LayoutParams
        if (leading.width != 0 || trailing.width != 0 || leading.weight <= 0f || trailing.weight <= 0f) return
        val rtl = upper.layoutDirection == View.LAYOUT_DIRECTION_RTL
        val first = if (rtl) trailing else leading
        val last = if (rtl) leading else trailing
        val spacer = space.layoutParams as LinearLayout.LayoutParams
        val totalWeight = first.weight + last.weight
        val weight = totalWeight * leftWidth / (leftWidth + rightWidth)
        if (spacer.width != bounds.width() || first.weight != weight) {
            spacer.width = bounds.width()
            first.weight = weight
            last.weight = totalWeight - weight
            upper.forceLayout()
        }
    }

    private fun applyVerticalPadding(row: LinearLayout, top: Int, bottom: Int) {
        if (row.paddingTop != top || row.paddingBottom != bottom) {
            row.setPaddingRelative(row.paddingStart, top, row.paddingEnd, bottom)
        }
    }

}
