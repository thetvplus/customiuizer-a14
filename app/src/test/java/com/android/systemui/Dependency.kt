package com.android.systemui

import com.android.systemui.controlcenter.phone.ControlPanelWindowManager
import com.android.systemui.statusbar.policy.BluetoothController
import com.android.systemui.statusbar.policy.FlashlightController

object Dependency {
    var controlPanelWindowManager: ControlPanelWindowManager? = null
    var flashlight: FlashlightController? = null
    var bluetooth: BluetoothController? = null

    @JvmStatic fun get(type: Class<*>): Any? =
        controlPanelWindowManager?.takeIf(type::isInstance) ?: flashlight?.takeIf(type::isInstance)
            ?: bluetooth?.takeIf(type::isInstance)
}
