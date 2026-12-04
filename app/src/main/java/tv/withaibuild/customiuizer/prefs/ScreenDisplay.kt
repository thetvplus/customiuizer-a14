package tv.withaibuild.customiuizer.prefs

import android.util.DisplayMetrics
import tv.withaibuild.customiuizer.mods.GlobalActions

internal object ScreenDisplay {
    const val SET_WIDTH = GlobalActions.ACTION_PREFIX + "SetSmallestWidth"
    const val SET_NETWORK_SPEED = GlobalActions.ACTION_PREFIX + "SetNetworkSpeedVisible"
    const val SHOW_CONTRAST = "com.android.intent.action.SHOW_CONTRAST_DIALOG"
    const val NETWORK_SPEED = "status_bar_show_network_speed"
    const val VALUE = "value"
    const val RESET_WIDTH = 0
    const val MIN_WIDTH = 320

    fun widthDp(shortSidePx: Int, densityDpi: Int): Int =
        (shortSidePx.toLong() * DisplayMetrics.DENSITY_DEFAULT / densityDpi).toInt()

    fun allowedWidths(shortSidePx: Int) = MIN_WIDTH..widthDp(shortSidePx, DisplayMetrics.DENSITY_LOW)

    fun densityForWidth(shortSidePx: Int, widthDp: Int): Int? =
        if (widthDp in allowedWidths(shortSidePx)) (shortSidePx.toLong() * DisplayMetrics.DENSITY_DEFAULT / widthDp).toInt()
        else null
}
