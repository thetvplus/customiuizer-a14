package tv.withaibuild.customiuizer.installers

import io.github.libxposed.api.XposedModuleInterface.PackageReadyParam
import tv.withaibuild.customiuizer.mods.PermissionControllerHooks
import tv.withaibuild.customiuizer.utils.PrefMap

object PermissionControllerInstaller {
    @JvmStatic
    fun install(lpparam: PackageReadyParam, prefs: PrefMap) {
        if (prefs.getBoolean(PermissionControllerHooks.BLOCK_NOTIFICATIONS) ||
            prefs.getBoolean(PermissionControllerHooks.BLOCK_LOCATION)
        ) PermissionControllerHooks.install(lpparam)
    }
}
