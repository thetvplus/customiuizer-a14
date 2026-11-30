package tv.withaibuild.customiuizer.mods.utils

import android.app.Application
import android.content.Context
import io.github.libxposed.api.XposedModuleInterface

object ContextResolver {
    private const val ACTIVITY_THREAD = "android.app.ActivityThread"

    @JvmStatic
    fun findContext(lpparam: XposedModuleInterface.PackageReadyParam?): Context? = try {
        val loader = lpparam?.classLoader
        val activityThread = XposedHelpers.findClass(ACTIVITY_THREAD, loader)
        val app = XposedHelpers.callStaticMethod(activityThread, "currentApplication") as? Application
        app ?: run {
            // During early startup the system context is resolved through the default loader.
            val systemThread = if (loader == null) activityThread else XposedHelpers.findClass(ACTIVITY_THREAD, null)
            XposedHelpers.callStaticMethod(systemThread, "currentActivityThread")?.let {
                XposedHelpers.callMethod(it, "getSystemContext") as? Context
            }
        }
    } catch (t: Throwable) {
        FatalErrors.unwrapAndRethrowIfFatal(t)
        null
    }
}
