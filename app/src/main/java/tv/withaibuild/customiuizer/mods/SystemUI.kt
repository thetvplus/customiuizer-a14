package tv.withaibuild.customiuizer.mods

import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModuleInterface.PackageReadyParam
import tv.withaibuild.customiuizer.mods.utils.HookerClassHelper.MethodHook
import tv.withaibuild.customiuizer.mods.utils.ModuleHelper
import tv.withaibuild.customiuizer.mods.utils.XposedHelpers
import java.lang.reflect.Modifier

/**
 * SystemUI hooks that belong to no larger surface.
 *
 * The status bar, control centre, lock screen, notification shade and screenshot
 * hooks live in their own `SystemUI*Hooks` objects. What remains here is the power
 * menu and the charge animation; neither surface shares runtime state.
 */
object SystemUI {
    @JvmStatic
    fun ExtendedPowerMenuHook(lpparam: PackageReadyParam) {
        ExtendedPowerMenu.install(lpparam.classLoader)
    }

    @JvmStatic
    fun NoLightUpOnChargeHook(lpparam: PackageReadyParam) {
        SystemDisplayHooks.installDisplaySnapshot()
        // shouldShowChargeAnim() also gates unplug and sleep cleanup. Leave those paths intact.
        val show = XposedHelpers.findMethodExact(
            "com.miui.charge.MiuiChargeController", lpparam.classLoader, "showChargeAnimation", Integer.TYPE
        )
        require(!Modifier.isStatic(show.modifiers) && show.returnType == Void.TYPE)
        checkNotNull(ModuleHelper.hookMethod(show, chargeAnimationHook()))
    }

    internal fun chargeAnimationHook() = object : MethodHook() {
        override fun intercept(chain: XposedInterface.Chain): Any? {
            return if (SystemDisplayHooks.hideChargeAnimation) null else chain.proceed()
        }
    }
}
