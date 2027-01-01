package tv.withaibuild.customiuizer.mods

import android.app.Activity
import android.os.Bundle
import tv.withaibuild.customiuizer.mods.utils.FeatureInstallResult
import tv.withaibuild.customiuizer.mods.utils.HookerClassHelper.AfterHookCallback
import tv.withaibuild.customiuizer.mods.utils.HookerClassHelper.MethodHook
import tv.withaibuild.customiuizer.mods.utils.ModuleHelper
import tv.withaibuild.customiuizer.mods.utils.XposedHelpers
import tv.withaibuild.customiuizer.utils.PrefMap

/** Keep Security Center's confirmation and result handling. Never fabricate a parsed package. */
internal object AdbInstallFailureHooks {
    const val KEY = "various_adb_install_guard"
    private const val INSTALLER = "com.miui.permcenter.install.AdbInstallActivity"
    private const val ALERT = "com.miui.common.base.AlertActivity"

    fun install(loader: ClassLoader, prefs: PrefMap): FeatureInstallResult {
        val target = XposedHelpers.findClassIfExists(INSTALLER, loader) ?: return FeatureInstallResult.FAILED_PERMANENT
        val owner = target.superclass
        if (owner?.name != ALERT || !Activity::class.java.isAssignableFrom(owner)) return FeatureInstallResult.FAILED_PERMANENT
        val create = XposedHelpers.findMethodExactIfExists(owner, "onCreate", Bundle::class.java)
            ?: return FeatureInstallResult.FAILED_PERMANENT
        return if (ModuleHelper.hookMethod(create, afterCreate(target, prefs)) != null) FeatureInstallResult.INSTALLED
            else FeatureInstallResult.FAILED_PERMANENT
    }

    internal fun afterCreate(target: Class<*>, prefs: PrefMap) = object : MethodHook() {
        override fun after(callback: AfterHookCallback) {
            val error = callback.getThrowable() as? IllegalArgumentException ?: return
            if (error.message != "Unknown authority guard") return
            val page = callback.getThisObject() as? Activity ?: return
            if (page.javaClass !== target || !prefs.getBoolean(KEY) || page.isDestroyed) return
            // The URI overload delegates to the authority overload. Require a direct installer caller.
            val frames = error.stackTrace
            val caller = frames.indexOfFirst { it.className != "android.content.ContentResolver" || it.methodName != "call" }
            if (caller <= 0 || frames[caller].className != target.name) return
            val method = frames[caller].methodName
            if (method != "j0" && method != "k0") return
            // The native handler and reply channel are already initialized. End onCreate here so
            // the dialog builder cannot run. onDestroy reports the unchanged cancellation result.
            if (!page.isFinishing) page.finish()
            if (page.isFinishing) callback.setResult(null)
        }
    }
}
