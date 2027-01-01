package com.android.systemui

import com.android.systemui.controlcenter.phone.ControlPanelWindowManager
import com.android.systemui.statusbar.policy.BluetoothController
import com.android.systemui.statusbar.policy.FlashlightController
import com.android.systemui.statusbar.policy.HotspotController
import com.android.systemui.statusbar.policy.LocationController
import com.android.systemui.statusbar.policy.ZenModeController

object Dependency {
    var controlPanelWindowManager: ControlPanelWindowManager? = null
    var flashlight: FlashlightController? = null
    var bluetooth: BluetoothController? = null
    var hotspot: HotspotController? = null
    var location: LocationController? = null
    var zen: ZenModeController? = null

    @JvmStatic fun get(type: Class<*>): Any? =
        controlPanelWindowManager?.takeIf(type::isInstance) ?: flashlight?.takeIf(type::isInstance)
            ?: bluetooth?.takeIf(type::isInstance)
            ?: hotspot?.takeIf(type::isInstance) ?: location?.takeIf(type::isInstance)
            ?: zen?.takeIf(type::isInstance)
}
