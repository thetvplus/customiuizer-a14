package tv.withaibuild.customiuizer.mods.statusicons

import android.annotation.SuppressLint
import android.content.Context
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import android.widget.Space
import android.widget.TextView

/** Spacing belongs between occupied slots in the same lane. */
@SuppressLint("AppCompatCustomView") // Inflated programmatically with the native SystemUI theme.
internal class BatteryReadingText(context: Context) : TextView(context) {
    private var neighborStart = 0
    private var neighborEnd = 0
    var notificationHost: ViewGroup? = null
    private var notificationWidth = 0
    private var requestedSize = 0f
    private var minimumSize = 0f

    fun fitToLane(requested: Float, minimum: Float) {
        requestedSize = requested
        minimumSize = minOf(requested, minimum)
    }

    fun setNeighborSpacing(start: Int, end: Int) {
        neighborStart = start
        neighborEnd = end
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val start = if (neighborStart > 0 && hasNeighbor(-1)) neighborStart else 0
        val end = if (neighborEnd > 0 && hasNeighbor(1)) neighborEnd else 0
        if (paddingStart != start || paddingEnd != end) setPaddingRelative(start, paddingTop, end, paddingBottom)
        val available = MeasureSpec.getSize(widthMeasureSpec)
        val reserved = if (notificationWidth > 0 && MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.AT_MOST)
            MeasureSpec.makeMeasureSpec((available - notificationWidth).coerceAtLeast(0), MeasureSpec.AT_MOST)
        else widthMeasureSpec
        if (requestedSize > 0f) fitText(reserved, heightMeasureSpec)
        super.onMeasure(reserved, heightMeasureSpec)
    }

    private fun fitText(widthSpec: Int, heightSpec: Int) {
        val currentSize = textSize
        var size = requestedSize
        if (MeasureSpec.getMode(widthSpec) != MeasureSpec.UNSPECIFIED && text.isNotEmpty()) {
            val width = MeasureSpec.getSize(widthSpec) - compoundPaddingLeft - compoundPaddingRight
            val wanted = paint.measureText(text, 0, text.length)
            if (wanted > 0f) size = (currentSize * (width - 1) / wanted).coerceIn(minimumSize, requestedSize)
        }
        if (MeasureSpec.getMode(heightSpec) != MeasureSpec.UNSPECIFIED) {
            val height = MeasureSpec.getSize(heightSpec) - compoundPaddingTop - compoundPaddingBottom
            val lineHeight = paint.descent() - paint.ascent()
            if (lineHeight > 0f) size = minOf(size, currentSize * height / lineHeight)
        }
        size = size.coerceAtLeast(1f)
        if (kotlin.math.abs(size - currentSize) >= .5f) setTextSize(TypedValue.COMPLEX_UNIT_PX, size)
    }

    fun refreshNotificationWidth() {
        val next = notificationHost?.let { firstNotificationWidth(it, 5) } ?: 0
        if (notificationWidth == next) return
        notificationWidth = next
        forceLayout()
        (parent as? View)?.forceLayout()
    }

    private fun firstNotificationWidth(view: View, depth: Int): Int {
        if (view.visibility != VISIBLE || depth == 0) return 0
        if (view is android.widget.ImageView) {
            return view.layoutParams?.width?.takeIf { it > 0 } ?: view.measuredWidth
        }
        if (view !is ViewGroup) return 0
        for (index in 0 until view.childCount) {
            val width = firstNotificationWidth(view.getChildAt(index), depth - 1)
            if (width > 0) return width
        }
        return 0
    }

    private fun hasNeighbor(step: Int): Boolean {
        var child = parent as? View ?: return false
        repeat(3) {
            val group = child.parent as? ViewGroup ?: return false
            var i = group.indexOfChild(child) + step
            while (i in 0 until group.childCount) {
                val candidate = group.getChildAt(i)
                if (candidate is Space && candidate.visibility == VISIBLE) return false
                if (hasContent(candidate, 3)) return true
                i += step
            }
            if (group.tag == LANE || group.tag == "mStatusBarLeftContainer") return false
            child = group
        }
        return false
    }

    private fun hasContent(view: View, depth: Int): Boolean {
        if (view.visibility != VISIBLE || view.alpha <= 0f || view is Space) return false
        if (view is TextView) return view.text.isNotEmpty()
        if (view !is ViewGroup || depth == 0) return true
        for (index in 0 until view.childCount) {
            if (hasContent(view.getChildAt(index), depth - 1)) return true
        }
        return false
    }

    companion object {
        const val LANE = "status_bar_row_lane"
    }
}
