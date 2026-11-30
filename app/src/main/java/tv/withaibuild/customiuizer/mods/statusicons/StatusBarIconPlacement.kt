package tv.withaibuild.customiuizer.mods.statusicons

import android.view.View
import tv.withaibuild.customiuizer.mods.utils.XposedHelpers

/** One placement owner per installed StatusBarIconList hook and ROM class loader. */
internal class StatusBarIconPlacement(private val romRight: ArrayList<String>) {
    private val nativeRight = romRight.toSet()

    data class BlockLists(val left: ArrayList<String>, val keyguardRight: List<String>)

    @Volatile var current: BlockLists? = null
        private set

    @Synchronized
    fun update(slots: List<String>, leftIcons: Set<String>?, forceRight: Set<String>, networkSpeedAtRow2: Boolean) {
        val right = LinkedHashSet(nativeRight)
        if (networkSpeedAtRow2) right.add("network_speed")
        right.removeAll(forceRight)
        val keyguard = right.toList()
        val left = ArrayList<String>()
        if (leftIcons != null) {
            for (slot in slots) {
                if (slot in leftIcons) right.add(slot) else left.add(slot)
            }
        }
        // Existing ROM icon managers may still reference this instance.
        romRight.clear()
        romRight.addAll(right)
        current = BlockLists(left, keyguard)
    }
}

internal object LeftStatusBarIconVisibility {
    const val CONTAINER = "leftIconContainer"
    private const val VISIBILITY = "customiuizer_leftIconVisibility"

    fun update(statusBar: View, visible: Boolean) {
        val desired = if (visible) View.VISIBLE else View.INVISIBLE
        if (XposedHelpers.getAdditionalInstanceField(statusBar, VISIBILITY) != desired) {
            XposedHelpers.setAdditionalInstanceField(statusBar, VISIBILITY, desired)
        }
        val container = XposedHelpers.getAdditionalInstanceField(statusBar, CONTAINER) as? View ?: return
        if (container.visibility != desired) container.visibility = desired
    }

    fun bind(statusBar: View, container: View) {
        XposedHelpers.setAdditionalInstanceField(statusBar, CONTAINER, container)
        val desired = XposedHelpers.getAdditionalInstanceField(statusBar, VISIBILITY) as? Int ?: return
        if (container.visibility != desired) container.visibility = desired
    }
}
