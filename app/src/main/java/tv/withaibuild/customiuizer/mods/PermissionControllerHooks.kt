package tv.withaibuild.customiuizer.mods

import io.github.libxposed.api.XposedModuleInterface.PackageReadyParam
import tv.withaibuild.customiuizer.MainModule
import tv.withaibuild.customiuizer.mods.utils.FatalErrors
import tv.withaibuild.customiuizer.mods.utils.HookerClassHelper.BeforeHookCallback
import tv.withaibuild.customiuizer.mods.utils.HookerClassHelper.MethodHook
import tv.withaibuild.customiuizer.mods.utils.ModuleHelper
import tv.withaibuild.customiuizer.mods.utils.PermissionPromptPolicy
import tv.withaibuild.customiuizer.mods.utils.XposedHelpers

object PermissionControllerHooks : ModuleHelper.PreferenceObserver {
    internal const val BLOCK_NOTIFICATIONS = "various_block_notification_permission_prompts"
    internal const val BLOCK_LOCATION = "various_block_location_permission_prompts"
    private const val ACTIVITY =
        "com.android.permissioncontroller.permission.ui.GrantPermissionsActivity"

    private data class Policy(val notifications: Boolean, val location: Boolean)
    @Volatile private var policy: Policy? = null

    @Synchronized
    override fun onChange(key: String?) {
        if (key != null && key != BLOCK_NOTIFICATIONS && key != BLOCK_LOCATION) return
        val values = MainModule.mPrefs.getAll()
        val notifications = values[BLOCK_NOTIFICATIONS] == true
        val location = values[BLOCK_LOCATION] == true
        policy = if (notifications || location) Policy(notifications, location) else null
    }

    @JvmStatic
    fun install(lpparam: PackageReadyParam) {
        ModuleHelper.observePreferenceChange(this)
        onChange(null)
        ModuleHelper.hookAllMethods(
            ACTIVITY,
            lpparam.classLoader,
            "onRequestInfoLoad",
            object : MethodHook() {
                override fun before(callback: BeforeHookCallback) {
                    val current = policy ?: return
                    try {
                        val activity = callback.getThisObject() ?: return
                        val requested = XposedHelpers.getObjectField(
                            activity,
                            "mRequestedPermissions",
                        ) as? Collection<*> ?: return
                        if (!PermissionPromptPolicy.shouldSuppress(
                                requested,
                                current.notifications,
                                current.location,
                            )
                        ) return

                        if (current !== policy) return
                        XposedHelpers.callMethod(activity, "setResultAndFinish")
                        callback.returnAndSkip(null)
                    } catch (t: Throwable) {
                        FatalErrors.unwrapAndRethrowIfFatal(t)
                        XposedHelpers.log("Permission prompt suppression failed: ${t.javaClass.simpleName}")
                    }
                }
            },
        )
    }
}
