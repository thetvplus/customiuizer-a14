package tv.withaibuild.customiuizer.mods

import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModuleInterface.SystemServerStartingParam
import tv.withaibuild.customiuizer.mods.utils.HookerClassHelper
import tv.withaibuild.customiuizer.mods.utils.HookerClassHelper.MethodHook
import tv.withaibuild.customiuizer.mods.utils.ModuleHelper
import tv.withaibuild.customiuizer.mods.utils.XposedHelpers

/** System-server controls for log access and package versions. */
object SystemSecurityHooks {

    @JvmStatic
    fun NoAccessDeviceLogsRequest(lpparam: SystemServerStartingParam) {
        ModuleHelper.hookAllMethods("com.android.server.logcat.LogcatManagerService", lpparam.classLoader,
            "onLogAccessRequested", noAccessDeviceLogsRequestHook())
    }

    internal fun noAccessDeviceLogsRequestHook() = object : MethodHook() {
        override fun intercept(chain: XposedInterface.Chain): Any? {
            val declined = ModuleHelper.guarded(false) {
                XposedHelpers.callMethod(chain.thisObject, "declineRequest", chain.getArg(0))
                true
            }
            return if (declined) null else chain.proceed()
        }
    }

    @JvmStatic
    fun NoVersionCheckHook(lpparam: SystemServerStartingParam) {
        ModuleHelper.hookAllMethods("com.android.server.pm.PackageManagerServiceUtils", lpparam.classLoader, "checkDowngrade", HookerClassHelper.DO_NOTHING)
    }
}
