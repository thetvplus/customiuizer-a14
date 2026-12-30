package com.android.systemui

import com.android.systemui.controlcenter.phone.ControlPanelWindowManager
import com.android.systemui.statusbar.policy.FlashlightController

object Dependency {
    var controlPanelWindowManager: ControlPanelWindowManager? = null
    var flashlight: FlashlightController? = null

    @JvmStatic fun get(type: Class<*>): Any? =
        controlPanelWindowManager?.takeIf(type::isInstance) ?: flashlight?.takeIf(type::isInstance)
}
