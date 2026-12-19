package tv.withaibuild.customiuizer.mods

import io.github.libxposed.api.XposedInterface
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import tv.withaibuild.customiuizer.mods.utils.FeatureInstallResult
import tv.withaibuild.customiuizer.mods.utils.HookerClassHelper.MethodHook
import tv.withaibuild.customiuizer.mods.utils.PreparedHookBatch
import tv.withaibuild.customiuizer.mods.utils.XposedHelpers
import tv.withaibuild.customiuizer.utils.PrefMap

internal object BatteryOptimizationHooks {
    private const val PACKAGE = "com.miui.powerkeeper"

    fun install(loader: ClassLoader, prefs: PrefMap, process: String?): FeatureInstallResult {
        if (process != PACKAGE) return FeatureInstallResult.SKIPPED
        return PreparedHookBatch().install(prepare(
            XposedHelpers.findClass("$PACKAGE.DeviceIdlePolicyHelper", loader),
            XposedHelpers.findClass("$PACKAGE.millet.MilletPolicy", loader),
            XposedHelpers.findClass("$PACKAGE.statemachine.ForceDozeController", loader), prefs,
        ))
    }

    internal fun prepare(idle: Class<*>, sleep: Class<*>, doze: Class<*>, prefs: PrefMap): List<Pair<Method, MethodHook>> {
        // Both UID batches run inside onHandleMessage. Leave its queue cleanup intact and
        // skip the package lookups before either batch can rewrite the user's allowlist.
        val batches = XposedHelpers.findMethodsByExactParameters(idle, Void.TYPE, Array<Int>::class.java)
        check(batches.size == 2 && batches.all { Modifier.isPublic(it.modifiers) && !Modifier.isStatic(it.modifiers) })
        val sleepList = sleep.getDeclaredMethod("dealSleepModeWhiteList", List::class.java, Boolean::class.javaPrimitiveType)
        // Prevent temporary removals at entry. The original exit path must always be able
        // to restore an outstanding change and reset mBlackAppApplied.
        val enter = doze.getDeclaredMethod("removeWhiteListAppsIfEnterForceIdle")
        check(sleepList.returnType == Void.TYPE && !Modifier.isStatic(sleepList.modifiers))
        check(enter.returnType == Void.TYPE && !Modifier.isStatic(enter.modifiers))
        val preserve = object : MethodHook() {
            override fun intercept(chain: XposedInterface.Chain): Any? {
                if (prefs.getBoolean("various_persist_batteryoptimization")) return null
                return chain.proceed()
            }
        }
        return listOf(batches[0] to preserve, batches[1] to preserve, sleepList to preserve, enter to preserve)
    }
}
