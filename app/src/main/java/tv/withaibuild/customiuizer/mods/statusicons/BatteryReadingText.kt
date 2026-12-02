package tv.withaibuild.customiuizer.mods.statusicons

import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.widget.Space
import android.widget.TextView

/** Spacing belongs between occupied slots in the same lane. */
internal class BatteryReadingText(context: Context) : TextView(context) {
    private var neighborStart = 0
    private var neighborEnd = 0

    fun setNeighborSpacing(start: Int, end: Int) {
        neighborStart = start
        neighborEnd = end
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val start = if (neighborStart > 0 && hasNeighbor(-1)) neighborStart else 0
        val end = if (neighborEnd > 0 && hasNeighbor(1)) neighborEnd else 0
        if (paddingStart != start || paddingEnd != end) setPaddingRelative(start, paddingTop, end, paddingBottom)
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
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
