package tv.withaibuild.customiuizer.mods

import android.content.Context
import android.content.Intent
import android.content.pm.ResolveInfo
import android.os.BadParcelableException
import android.util.Pair
import android.view.View
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModuleInterface.PackageReadyParam
import io.github.libxposed.api.XposedModuleInterface.SystemServerStartingParam
import miui.securityspace.XSpaceUserHandle.USER_XSPACE
import tv.withaibuild.customiuizer.MainModule
import tv.withaibuild.customiuizer.mods.utils.HookerClassHelper.MethodHook
import tv.withaibuild.customiuizer.mods.utils.ModuleHelper
import tv.withaibuild.customiuizer.mods.utils.XposedHelpers
import tv.withaibuild.customiuizer.mods.openwith.OpenWithMimeFlags
import tv.withaibuild.customiuizer.utils.HookUtils
import tv.withaibuild.customiuizer.mods.utils.FatalErrors

/**
 * Share sheet and open-with chooser hooks.
 * Filters entries out of the system share sheet and the open-with dialog, in both
 * the activity and the resolver-service variants.
 */
object SystemShareMenuHooks {

    @Volatile
    private var cleanShareApps: Set<String> = emptySet()

    @Volatile
    private var cleanOpenWithApps: Set<String> = emptySet()

    private var shareMenuObserverRegistered = false

    private fun refreshShareMenuSnapshot() {
        val prefs = MainModule.mPrefs
        cleanShareApps = HashSet(prefs.getStringSet("system_cleanshare_apps"))
        cleanOpenWithApps = HashSet(prefs.getStringSet("system_cleanopenwith_apps"))
    }

    private fun installShareMenuSnapshot() {
        refreshShareMenuSnapshot()
        if (shareMenuObserverRegistered) return
        shareMenuObserverRegistered = true
        ModuleHelper.observePreferenceChange(object : ModuleHelper.PreferenceObserver {
            override fun onChange(key: String?) = ModuleHelper.guarded {
                if (key == null || key == "system_cleanshare_apps" || key == "system_cleanopenwith_apps") {
                    refreshShareMenuSnapshot()
                }
            }
        })
    }

    @JvmStatic
    fun CleanShareMenuHook(lpparam: PackageReadyParam) {
        installShareMenuSnapshot()
        ModuleHelper.hookAllMethods("miui.securityspace.XSpaceResolverActivityHelper.ResolverActivityRunner", lpparam.classLoader, "run", object : MethodHook() {
            override fun intercept(chain: XposedInterface.Chain): Any? {
                var result: Any?
                var throwable: Throwable? = null
                try {
                    result = chain.proceed()
                } catch (t: Throwable) {
                    throwable = t
                    result = null
                }
                if (throwable != null) return XposedHelpers.throwOrReturn(throwable, result)
                try {
                    val thisObject = chain.thisObject

                    val mOriginalIntent = XposedHelpers.getObjectField(thisObject, "mOriginalIntent") as Intent?
                    if (mOriginalIntent == null) { return XposedHelpers.throwOrReturn(throwable, result) }
                    val action = mOriginalIntent.action
                    if (action == null) { return XposedHelpers.throwOrReturn(throwable, result) }
                    if (action != Intent.ACTION_SEND && action != Intent.ACTION_SENDTO && action != Intent.ACTION_SEND_MULTIPLE) { return XposedHelpers.throwOrReturn(throwable, result) }
                    if (mOriginalIntent.dataString != null && mOriginalIntent.dataString!!.contains(":")) { return XposedHelpers.throwOrReturn(throwable, result) }

                    val mContext = XposedHelpers.getObjectField(thisObject, "mContext") as Context
                    val mAimPackageName = XposedHelpers.getObjectField(thisObject, "mAimPackageName") as String?
                    if (mAimPackageName == null) { return XposedHelpers.throwOrReturn(throwable, result) }
                    val selectedApps = cleanShareApps
                    val mRootView = XposedHelpers.getObjectField(thisObject, "mRootView") as View
                    val appResId1 = HookUtils.getResId(mContext.resources, "app1", "id", "android.miui")
                    val appResId2 = HookUtils.getResId(mContext.resources, "app2", "id", "android.miui")
                    val removeOriginal = selectedApps.contains(mAimPackageName) || selectedApps.contains(mAimPackageName + "|0")
                    val removeDual = selectedApps.contains("$mAimPackageName|$USER_XSPACE")
                    val originalApp = mRootView.findViewById<View>(appResId1)
                    val dualApp = mRootView.findViewById<View>(appResId2)
                    if (removeOriginal) dualApp?.performClick()
                    else if (removeDual) originalApp?.performClick()

                } catch (t: Throwable) {
                    FatalErrors.unwrapAndRethrowIfFatal(t)
                    XposedHelpers.log(t)
                }
                return XposedHelpers.throwOrReturn(throwable, result)
            }
        })
    }

    @JvmStatic
    fun CleanShareMenuServiceHook(lpparam: SystemServerStartingParam) {
        installShareMenuSnapshot()
        ModuleHelper.hookAllMethods("com.android.server.pm.ComputerEngine", lpparam.classLoader,
            "queryIntentActivitiesInternal", cleanMenuServiceHook(false))
    }

    private fun hideMimeType(mimeFlags: Int, mimeType: String?): Boolean {
        var dataType = OpenWithMimeFlags.OTHERS
        if (mimeType != null) {
            if (mimeType.startsWith("image/")) dataType = OpenWithMimeFlags.IMAGE
            else if (mimeType.startsWith("audio/")) dataType = OpenWithMimeFlags.AUDIO
            else if (mimeType.startsWith("video/")) dataType = OpenWithMimeFlags.VIDEO
            else if (mimeType.startsWith("text/") ||
                mimeType.startsWith("application/pdf") ||
                mimeType.startsWith("application/msword") ||
                mimeType.startsWith("application/vnd.ms-") ||
                mimeType.startsWith("application/vnd.openxmlformats-")) dataType = OpenWithMimeFlags.DOCUMENT
            else if (mimeType.startsWith("application/vnd.android.package-archive") ||
                mimeType.startsWith("application/zip") ||
                mimeType.startsWith("application/x-zip") ||
                mimeType.startsWith("application/octet-stream") ||
                mimeType.startsWith("application/rar") ||
                mimeType.startsWith("application/x-rar") ||
                mimeType.startsWith("application/x-tar") ||
                mimeType.startsWith("application/x-bzip") ||
                mimeType.startsWith("application/gzip") ||
                mimeType.startsWith("application/x-lz") ||
                mimeType.startsWith("application/x-compress") ||
                mimeType.startsWith("application/x-7z") ||
                mimeType.startsWith("application/java-archive")) dataType = OpenWithMimeFlags.ARCHIVE
            else if (mimeType.startsWith("link/")) dataType = OpenWithMimeFlags.LINK
        }
        return (mimeFlags and dataType) == dataType
    }

    private fun getContentType(context: Context, intent: Intent): String? {
        val scheme = intent.scheme
        val linkSchemes = scheme == "http" || scheme == "https" || scheme == "vnd.youtube"
        var mimeType = intent.type
        if (mimeType == null && linkSchemes) mimeType = "link/*"
        if (mimeType == null && intent.data != null) try {
            mimeType = context.contentResolver.getType(intent.data!!)
        } catch (t: Throwable) { FatalErrors.unwrapAndRethrowIfFatal(t) }
        return mimeType
    }

    private fun openWithRemoval(pkg: String, selected: Set<String>, mime: String?): Pair<Boolean, Boolean> {
        val primary = "$pkg|0"
        val dual = "$pkg|$USER_XSPACE"
        val removePrimary = (pkg in selected || primary in selected) &&
            hideMimeType(MainModule.mPrefs.getInt("system_cleanopenwith_apps_$primary", OpenWithMimeFlags.ALL), mime)
        val removeDual = dual in selected &&
            hideMimeType(MainModule.mPrefs.getInt("system_cleanopenwith_apps_$dual", OpenWithMimeFlags.ALL), mime)
        return Pair(removePrimary, removeDual)
    }

    @JvmStatic
    fun CleanOpenWithMenuHook(lpparam: PackageReadyParam) {
        installShareMenuSnapshot()
        ModuleHelper.hookAllMethods("miui.securityspace.XSpaceResolverActivityHelper.ResolverActivityRunner", lpparam.classLoader, "run", object : MethodHook() {
            override fun intercept(chain: XposedInterface.Chain): Any? {
                var result: Any?
                var throwable: Throwable? = null
                try {
                    result = chain.proceed()
                } catch (t: Throwable) {
                    throwable = t
                    result = null
                }
                if (throwable != null) return XposedHelpers.throwOrReturn(throwable, result)
                try {
                    val thisObject = chain.thisObject

                    val mOriginalIntent = XposedHelpers.getObjectField(thisObject, "mOriginalIntent") as Intent?
                    if (mOriginalIntent == null) { return XposedHelpers.throwOrReturn(throwable, result) }
                    val action = mOriginalIntent.action
                    if (action != Intent.ACTION_VIEW) { return XposedHelpers.throwOrReturn(throwable, result) }
                    val mContext = XposedHelpers.getObjectField(thisObject, "mContext") as Context
                    val mAimPackageName = XposedHelpers.getObjectField(thisObject, "mAimPackageName") as String?
                    if (mAimPackageName == null) { return XposedHelpers.throwOrReturn(throwable, result) }
                    val selectedApps = cleanOpenWithApps
                    val mimeType = getContentType(mContext, mOriginalIntent)
                    val isRemove = openWithRemoval(mAimPackageName, selectedApps, mimeType)

                    val mRootView = XposedHelpers.getObjectField(thisObject, "mRootView") as View
                    val appResId1 = HookUtils.getResId(mContext.resources, "app1", "id", "android.miui")
                    val appResId2 = HookUtils.getResId(mContext.resources, "app2", "id", "android.miui")
                    val originalApp = mRootView.findViewById<View>(appResId1)
                    val dualApp = mRootView.findViewById<View>(appResId2)
                    if (isRemove.first) dualApp?.performClick()
                    else if (isRemove.second) originalApp?.performClick()

                } catch (t: Throwable) {
                    FatalErrors.unwrapAndRethrowIfFatal(t)
                    XposedHelpers.log(t)
                }
                return XposedHelpers.throwOrReturn(throwable, result)
            }
        })
    }

    @JvmStatic
    fun CleanOpenWithMenuServiceHook(lpparam: SystemServerStartingParam) {
        installShareMenuSnapshot()
        ModuleHelper.hookAllMethods("com.android.server.pm.ComputerEngine", lpparam.classLoader,
            "queryIntentActivitiesInternal", cleanMenuServiceHook(true))
    }

    internal fun cleanMenuServiceHook(openWith: Boolean) = object : MethodHook() {
        override fun intercept(chain: XposedInterface.Chain): Any? {
            val result = chain.proceed()
            val selected = if (openWith) cleanOpenWithApps else cleanShareApps
            if (selected.isEmpty()) return result
            return try {
                if (chain.executable.parameterCount < 6) return result
                val intent = chain.getArg(0) as? Intent ?: return result
                if (openWith) {
                    if (intent.action != Intent.ACTION_VIEW) return result
                    val scheme = intent.scheme
                    if (intent.type == null && scheme != "http" && scheme != "https" && scheme != "vnd.youtube") return result
                } else {
                    if (intent.action != Intent.ACTION_SEND && intent.action != Intent.ACTION_SENDTO && intent.action != Intent.ACTION_SEND_MULTIPLE) return result
                    if (intent.dataString?.contains(":") == true) return result
                }
                if (intent.getBooleanExtra("CustoMIUIzer", false)) return result
                @Suppress("UNCHECKED_CAST")
                val resolved = result as? kotlin.collections.List<ResolveInfo> ?: return result
                if (resolved.isEmpty()) return result
                val context = XposedHelpers.getObjectField(chain.thisObject, "mContext") as Context
                val mime = if (openWith) getContentType(context, intent) else null
                filterResolvedActivities(resolved, { pkg ->
                    if (openWith) openWithRemoval(pkg, selected, mime)
                    else Pair(pkg in selected || "$pkg|0" in selected, "$pkg|$USER_XSPACE" in selected)
                }, { pkg ->
                    try { XposedHelpers.callMethod(context.packageManager, "getPackageInfoAsUser", pkg, 0, USER_XSPACE) != null }
                    catch (t: Throwable) { FatalErrors.unwrapAndRethrowIfFatal(t); false }
                })
            } catch (t: Throwable) {
                FatalErrors.unwrapAndRethrowIfFatal(t)
                if (t !is BadParcelableException) XposedHelpers.log(t)
                result
            }
        }
    }

    internal fun filterResolvedActivities(
        resolved: kotlin.collections.List<ResolveInfo>,
        selection: (String) -> Pair<Boolean, Boolean>,
        hasDual: (String) -> Boolean,
    ): kotlin.collections.List<ResolveInfo> {
        val decisions = HashMap<String, Boolean>()
        var filtered: ArrayList<ResolveInfo>? = null
        for ((index, item) in resolved.withIndex()) {
            val pkg = item.activityInfo?.packageName
            val remove = pkg != null && decisions.getOrPut(pkg) {
                val selected = selection(pkg)
                selected.first && (selected.second || !hasDual(pkg))
            }
            if (remove && filtered == null) filtered = ArrayList<ResolveInfo>(resolved.size).apply {
                addAll(resolved.subList(0, index))
            }
            if (!remove) filtered?.add(item)
        }
        return filtered ?: resolved
    }

}
