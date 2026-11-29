package tv.withaibuild.customiuizer.mods

import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModuleInterface.SystemServerStartingParam
import tv.withaibuild.customiuizer.mods.utils.FatalErrors
import tv.withaibuild.customiuizer.mods.utils.HookerClassHelper
import tv.withaibuild.customiuizer.mods.utils.HookerClassHelper.MethodHook
import tv.withaibuild.customiuizer.mods.utils.ModuleHelper
import tv.withaibuild.customiuizer.mods.utils.XposedHelpers

/** System-server controls for log access, package versions, window capture and activity starts. */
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

    @JvmStatic
    fun RemoveSecureHook(lpparam: SystemServerStartingParam) {
        ModuleHelper.findAndHookMethod("com.android.server.wm.WindowState", lpparam.classLoader, "isSecureLocked", HookerClassHelper.returnConstant(false))
        ModuleHelper.findAndHookMethod("com.android.server.wm.WindowSurfaceController", lpparam.classLoader, "setSecure", Boolean::class.javaPrimitiveType!!, object : MethodHook() {
            override fun intercept(chain: XposedInterface.Chain): Any? {
                var proceedArgs: Array<Any?>? = null
                try {
                    if (chain.getArg(0) is Boolean) {
                        val args = XposedHelpers.getArgsArray(chain)
                        args[0] = false
                        proceedArgs = args
                    }
                } catch (t: Throwable) {
                    FatalErrors.unwrapAndRethrowIfFatal(t)
                    XposedHelpers.log(t)
                }
                return if (proceedArgs != null) chain.proceed(proceedArgs) else chain.proceed()
            }
        })
        ModuleHelper.hookAllConstructors("com.android.server.wm.WindowSurfaceController", lpparam.classLoader, object : MethodHook() {
            override fun intercept(chain: XposedInterface.Chain): Any? {
                return WindowSurfaceControlArgs.interceptFlags(chain) { flags, _ ->
                    flags and WindowSurfaceControlArgs.FLAG_SECURE.inv()
                }
            }
        })
        ModuleHelper.hookAllMethods("com.android.server.wm.WindowManagerServiceImpl", lpparam.classLoader, "notAllowCaptureDisplay", object : MethodHook() {
            override fun intercept(chain: XposedInterface.Chain): Any? {
                var skipped = false
                var result: Any? = null
                var throwable: Throwable? = null
                try {

                    skipped = true; result = false; throwable = null

                    if (skipped) { return XposedHelpers.throwOrReturn(throwable, result) }
                    result = chain.proceed()
                } catch (t: Throwable) {
                    throwable = t
                    result = null
                }
                return XposedHelpers.throwOrReturn(throwable, result)
            }
        })
    }

    @JvmStatic
    fun RemoveActStartConfirmHook(lpparam: SystemServerStartingParam) {
        ModuleHelper.hookAllMethods("com.miui.server.SecurityManagerService\$LocalService", lpparam.classLoader, "checkAllowStartActivity", HookerClassHelper.returnConstant(true))
    }

}
