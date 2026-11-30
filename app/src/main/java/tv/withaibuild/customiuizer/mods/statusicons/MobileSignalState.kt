package tv.withaibuild.customiuizer.mods.statusicons

import tv.withaibuild.customiuizer.mods.utils.XposedHelpers

internal const val MOBILE_VIEW_CLASS = "com.android.systemui.statusbar.StatusBarMobileView"
internal const val MOBILE_ICON_STATE_CLASS = "com.android.systemui.statusbar.phone.StatusBarSignalPolicy\$MobileIconState"

/** MobileIconState fields shared by the two dual-SIM presentations on the target ROM. */
internal class MobileDataIndicators(stateClass: Class<*>) {
    private val connected = XposedHelpers.findField(stateClass, "dataConnected")
    private val fields = arrayOf(
        XposedHelpers.findField(stateClass, "showName"),
        XposedHelpers.findField(stateClass, "activityIn"),
        XposedHelpers.findField(stateClass, "activityOut"),
        connected,
    )

    fun copyIfConnected(source: Any, target: Any) {
        if (connected.getBoolean(source)) {
            for (field in fields) field.set(target, field.get(source))
        }
    }
}
