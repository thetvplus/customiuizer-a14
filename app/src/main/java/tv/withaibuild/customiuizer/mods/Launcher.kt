package tv.withaibuild.customiuizer.mods

import android.annotation.SuppressLint
import android.app.Activity
import android.app.job.JobParameters
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.net.Uri
import android.os.Bundle
import android.os.UserHandle
import android.view.MotionEvent
import android.view.View
import android.view.Window
import java.util.HashMap
import io.github.libxposed.api.XposedModuleInterface.PackageReadyParam
import io.github.libxposed.api.XposedInterface
import miui.security.SecurityManager
import tv.withaibuild.customiuizer.MainModule
import tv.withaibuild.customiuizer.mods.utils.FatalErrors
import tv.withaibuild.customiuizer.mods.utils.HookerClassHelper
import tv.withaibuild.customiuizer.mods.utils.HookerClassHelper.AfterHookCallback
import tv.withaibuild.customiuizer.mods.utils.HookerClassHelper.BeforeHookCallback
import tv.withaibuild.customiuizer.mods.utils.HookerClassHelper.MethodHook
import tv.withaibuild.customiuizer.mods.utils.ModuleHelper
import tv.withaibuild.customiuizer.mods.utils.XposedHelpers
import tv.withaibuild.customiuizer.mods.utils.feature.LauncherDisableLogFeature
import tv.withaibuild.customiuizer.mods.utils.feature.LauncherFixAnimFeature
import tv.withaibuild.customiuizer.mods.utils.feature.LauncherFixAppInfoLaunchFeature
import tv.withaibuild.customiuizer.utils.Helpers
import tv.withaibuild.customiuizer.utils.PrefMap

/** One process observer shared by the package-ready and post-attach launcher hooks. */
internal object LauncherCompatibility : ModuleHelper.PreferenceObserver {
    @Volatile var disableLog = false
        private set
    @Volatile var fixAnim = false
        private set
    @Volatile var fixLaunch = false
        private set

    fun observe() {
        ModuleHelper.observePreferenceChange(this)
        onChange(null)
    }

    @Synchronized
    override fun onChange(key: String?) {
        if (key == null || key == "launcher_disable_log") disableLog = LauncherDisableLogFeature.evaluateEnabled(MainModule.mPrefs)
        if (key == null || key == "launcher_fixanim") fixAnim = LauncherFixAnimFeature.evaluateEnabled(MainModule.mPrefs)
        if (key == null || key == "launcher_fixlaunch") fixLaunch = LauncherFixAppInfoLaunchFeature.evaluateEnabled(MainModule.mPrefs)
    }
}

/** Only the synchronous reset call owns this window; early returns and exceptions release it. */
internal class RecentsBlurScope {
    private val current = ThreadLocal<Window>()
    fun matches(window: Window?): Boolean = window != null && current.get() === window
    fun <T> withWindow(window: Window?, block: () -> T): T {
        val previous = current.get()
        if (window == null) current.remove() else current.set(window)
        return try { block() } finally {
            if (previous == null) current.remove() else current.set(previous)
        }
    }
}

/**
 * Launcher hooks that belong to no larger surface.
 *
 * Gestures, icons and labels, folders, workspace layout and animations live in their
 * own `Launcher*Hooks` objects. What is left here is the recents screen, the navigation
 * bar, and [setupLauncher], the entry point MainModule calls once the Launcher
 * application object is ready.
 */
object Launcher {

    private const val MIUI_HOME_PACKAGE = "com.miui.home"
    private const val PREF_RECENTS_BLUR = "system_recents_blur"
    private const val PREF_HIDE_FROM_RECENTS = "system_hidefromrecents_apps"

    /**
     * Recents blur ratio is read from gesture and `fastBlur` callbacks. Snapshot it so those
     * paths do not hit the preference map, and so a 0% recents value cannot leak into folder
     * blur through a leftover static flag.
     */
    @Volatile
    private var recentsBlurRatio = 1f

    @Volatile
    private var recentsBlurOverrideEnabled = false

    @Volatile
    private var recentsBlurSessionActive = false

    @Volatile
    private var recentsBlurObserverRegistered = false

    @Volatile
    private var hideFromRecentsApps: Set<String> = emptySet()

    @JvmStatic
    fun HideNavBarHook(lpparam: PackageReadyParam) {
        val showNavBar = booleanArrayOf(true)
        ModuleHelper.findAndHookMethod("com.miui.home.recents.NavStubView", lpparam.classLoader, "onSystemUiFlagsChanged", Int::class.javaPrimitiveType!!, object : MethodHook() {
            override fun intercept(chain: XposedInterface.Chain): Any? {
                var result: Any? = null
                var throwable: Throwable? = null
                val args = XposedHelpers.getArgsArray(chain)
                try {

                    val flags = args[0] as Int
                    val newState = (flags and 2) == 0
                    if (newState != showNavBar[0]) {
                        showNavBar[0] = newState
                    }
                    args[0] = flags and -3

                    result = chain.proceed(args)
                } catch (t: Throwable) {
                    throwable = t
                    result = null
                }
                return XposedHelpers.throwOrReturn(throwable, result)
            }
        })
        ModuleHelper.findAndHookMethod("com.miui.home.recents.views.RecentsContainer", lpparam.classLoader, "showLandscapeOverviewGestureView", Boolean::class.javaPrimitiveType!!, HookerClassHelper.returnConstant(true))
        ModuleHelper.findAndHookMethod("com.miui.home.recents.NavStubView", lpparam.classLoader, "isImmersive", object : MethodHook() {
            override fun intercept(chain: XposedInterface.Chain): Any? {
                var skipped = false
                var result: Any? = null
                var throwable: Throwable? = null
                try {

                    skipped = true
                    result = !showNavBar[0]
                    throwable = null

                    if (skipped) { return XposedHelpers.throwOrReturn(throwable, result) }
                    result = chain.proceed()
                } catch (t: Throwable) {
                    throwable = t
                    result = null
                }
                return XposedHelpers.throwOrReturn(throwable, result)
            }
        })
        ModuleHelper.findAndHookMethod("com.miui.home.recents.NavStubView", lpparam.classLoader, "onPointerEvent", MotionEvent::class.java, object : MethodHook() {
            override fun intercept(chain: XposedInterface.Chain): Any? {
                var result: Any? = null
                var throwable: Throwable? = null
                val thisObject = chain.getThisObject()
                try {

                    val mIsInFsMode = XposedHelpers.getBooleanField(thisObject, "mIsInFsMode")
                    if (!mIsInFsMode) {
                        val motionEvent = chain.getArg(0) as MotionEvent
                        if (motionEvent.action == 0) {
                            XposedHelpers.setObjectField(thisObject, "mHideGestureLine", true)
                        }
                    }

                    result = chain.proceed()
                } catch (t: Throwable) {
                    throwable = t
                    result = null
                }
                return XposedHelpers.throwOrReturn(throwable, result)
            }
        })
        ModuleHelper.findAndHookMethod("com.miui.home.recents.NavStubView", lpparam.classLoader, "updateScreenSize", object : MethodHook() {
            override fun intercept(chain: XposedInterface.Chain): Any? {
                var result: Any? = null
                var throwable: Throwable? = null
                val thisObject = chain.getThisObject()
                try {

                    XposedHelpers.setObjectField(thisObject, "mHideGestureLine", false)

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
    fun FixAppInfoLaunchHook(lpparam: PackageReadyParam) {
        val userId = UserHandle::class.java.getDeclaredMethod("getIdentifier").apply { isAccessible = true }
        LauncherCompatibility.observe()
        ModuleHelper.findAndHookMethod("com.miui.home.launcher.shortcuts.ShortcutMenuManager", lpparam.classLoader,
            "startAppDetailsActivity", "com.miui.home.launcher.shortcuts.ShortcutMenuItem", View::class.java, object : MethodHook() {
            override fun intercept(chain: XposedInterface.Chain): Any? {
                if (!LauncherCompatibility.fixLaunch) return chain.proceed()
                val handled = ModuleHelper.guarded(false) {
                    val item = chain.getArg(0) ?: return@guarded false
                    val view = chain.getArg(1) as? View ?: return@guarded false
                    val component = XposedHelpers.callMethod(item, "getComponentName") as? ComponentName ?: return@guarded false
                    val user = XposedHelpers.callMethod(item, "getUserHandle") as? UserHandle ?: return@guarded false
                    ModuleHelper.openAppInfo(view.context, component.packageName, userId.invoke(user) as Int)
                }
                return if (handled) null else chain.proceed()
            }
        })
    }

    @JvmStatic
    @SuppressLint("SourceLockedOrientationActivity")
    fun ReverseLauncherPortraitHook(lpparam: PackageReadyParam) {
        ModuleHelper.findAndHookMethod("com.miui.home.launcher.Launcher", lpparam.classLoader, "onCreate", Bundle::class.java, object : MethodHook() {
            override fun intercept(chain: XposedInterface.Chain): Any? {
                var result: Any? = null
                var throwable: Throwable? = null
                try {
                    result = chain.proceed()
                } catch (t: Throwable) {
                    throwable = t
                    result = null
                }
                try {
                    val thisObject = chain.getThisObject()

                    val act = thisObject as Activity
                    act.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT

                } catch (t: Throwable) {
                    XposedHelpers.log(t)
                }
                return XposedHelpers.throwOrReturn(throwable, result)
            }
        })
    }

    @JvmStatic
    fun HideFromRecentsHook(lpparam: PackageReadyParam) {
        installRecentsBlurSnapshot()
        val ActivityManagerWrapper = XposedHelpers.findClassIfExists("com.android.systemui.shared.recents.system.ActivityManagerWrapper", lpparam.classLoader)
        val TaskInfoCompat = XposedHelpers.findClassIfExists("com.android.systemui.shared.recents.model.GroupedRecentTaskInfoCompat", lpparam.classLoader)
        if (TaskInfoCompat == null) {
            XposedHelpers.log("HideFromRecentsHook", "hook failed")
            return
        }
        if (ActivityManagerWrapper == null) return
        ModuleHelper.findAndHookMethod(ActivityManagerWrapper, "needRemoveTask", TaskInfoCompat, hideFromRecentsResultHook())
    }

    internal fun hideFromRecentsResultHook() = object : MethodHook() {
        override fun intercept(chain: XposedInterface.Chain): Any? {
            val result = chain.proceed()
            val selected = hideFromRecentsApps
            if (result != false || selected.isEmpty()) return result
            return try {
                val group = chain.getArg(0) ?: return result
                val task = XposedHelpers.getObjectField(group, "mMainTaskInfo") ?: return result
                val top = XposedHelpers.getObjectField(task, "topActivity") as? ComponentName
                val component = top ?: (XposedHelpers.getObjectField(task, "baseIntent") as? Intent)?.component
                if (component?.packageName in selected) true else result
            } catch (t: Throwable) {
                FatalErrors.unwrapAndRethrowIfFatal(t)
                XposedHelpers.log(t)
                result
            }
        }
    }

    /**
     * Launcher-window recents blur. This does not write `disable_window_blurs` or change the
     * system_server window-blur policy. System-Other disable-window-blurs remains independent.
     */
    @JvmStatic
    fun RecentsBlurRatioHook(lpparam: PackageReadyParam) {
        val utilsClass = XposedHelpers.findClassIfExists("com.miui.home.launcher.common.BlurUtils", lpparam.classLoader)
        if (utilsClass == null) {
            XposedHelpers.log("RecentsBlurRatioHook", "Cannot find blur utility class")
            return
        }
        installRecentsBlurSnapshot()

        ModuleHelper.hookAllMethods(utilsClass, "fastBlurWhenEnterRecents", object : MethodHook() {
            override fun intercept(chain: XposedInterface.Chain): Any? {
                var skipped = false
                var result: Any? = null
                var throwable: Throwable? = null
                val args = chain.args
                try {
                    recentsBlurSessionActive = true
                    val mIsFromFsGesture = XposedHelpers.getBooleanField(args[1], "mIsFromFsGesture")
                    if (shouldSkipOriginalEnterRecents(mIsFromFsGesture, recentsBlurRatio)) {
                        val launcher = args[0] as Activity
                        XposedHelpers.callStaticMethod(utilsClass, "fastBlur", recentsBlurRatio, launcher.window, args[2])
                        skipped = true
                        result = null
                        throwable = null
                    }

                    if (skipped) { return XposedHelpers.throwOrReturn(throwable, result) }
                    result = chain.proceed()
                } catch (t: Throwable) {
                    FatalErrors.rethrowIfFatal(t)
                    throwable = t
                    result = null
                }
                return XposedHelpers.throwOrReturn(throwable, result)
            }
        })
        val endRecentsBlurSession = object : MethodHook() {
            override fun intercept(chain: XposedInterface.Chain): Any? {
                recentsBlurSessionActive = false
                var result: Any? = null
                var throwable: Throwable? = null
                try {
                    result = chain.proceed()
                } catch (t: Throwable) {
                    FatalErrors.rethrowIfFatal(t)
                    throwable = t
                    result = null
                }
                return XposedHelpers.throwOrReturn(throwable, result)
            }
        }
        ModuleHelper.hookAllMethodsSilently(utilsClass, "fastBlurWhenExitRecents", endRecentsBlurSession)
        ModuleHelper.hookAllMethodsSilently(
            "com.miui.home.recents.OverviewState",
            lpparam.classLoader,
            "onStateDisabled",
            endRecentsBlurSession
        )

        val resetScope = RecentsBlurScope()
        val markCustomRatio = object : MethodHook() {
            override fun intercept(chain: XposedInterface.Chain): Any? {
                val window = (chain.getArg(0) as? Activity)?.window
                return resetScope.withWindow(window) { chain.proceed() }
            }
        }
        ModuleHelper.hookAllMethods(utilsClass, "fastBlurWhenGestureResetTaskView", markCustomRatio)
        ModuleHelper.hookAllMethodsSilently(utilsClass, "fastBlurWhenUseCompleteRecentsBlur", object : MethodHook() {
            override fun intercept(chain: XposedInterface.Chain): Any? {
                // The native method may post a lambda, or do no blur work at all. Scale
                // its captured progress, never leave a marker for an unrelated fastBlur.
                val requested = chain.getArg(1) as? Float ?: return chain.proceed()
                val applied = resolveCompleteRecentsBlurRatio(requested, recentsBlurOverrideEnabled,
                    LauncherFolderHooks.isFolderActiveForBlur(chain.getArg(0)), recentsBlurRatio)
                if (applied == requested) return chain.proceed()
                val args = XposedHelpers.getArgsArray(chain)
                args[1] = applied
                return chain.proceed(args)
            }
        })

        ModuleHelper.hookAllMethods(utilsClass, "fastBlur", object : MethodHook() {
            override fun intercept(chain: XposedInterface.Chain): Any? {
                var result: Any? = null
                var throwable: Throwable? = null
                try {
                    val pendingCustom = resetScope.matches(chain.getArg(1) as? Window)
                    val requested = chain.getArg(0) as? Float
                    if (requested != null) {
                        val host = launcherFromFastBlurWindow(chain)
                        val applied = resolveRecentsFastBlurRatio(
                            requested,
                            recentsBlurOverrideEnabled,
                            recentsBlurSessionActive,
                            LauncherFolderHooks.isFolderActiveForBlur(host),
                            recentsBlurRatio,
                            pendingCustom
                        )
                        if (applied != requested) {
                            val args = XposedHelpers.getArgsArray(chain)
                            args[0] = applied
                            return XposedHelpers.proceedOrThrow(chain, args, null)
                        }
                    }
                    result = chain.proceed()
                } catch (t: Throwable) {
                    FatalErrors.rethrowIfFatal(t)
                    throwable = t
                    result = null
                }
                return XposedHelpers.throwOrReturn(throwable, result)
            }
        })
    }

    private fun refreshRecentsBlurPreferences() {
        val percent = MainModule.mPrefs.getInt(PREF_RECENTS_BLUR, 100)
        recentsBlurRatio = resolveRecentsBlurRatio(percent)
        recentsBlurOverrideEnabled = resolveRecentsBlurOverrideEnabled(percent)
        hideFromRecentsApps = HashSet(MainModule.mPrefs.getStringSet(PREF_HIDE_FROM_RECENTS))
    }

    @JvmStatic
    internal fun installRecentsBlurSnapshot() {
        refreshRecentsBlurPreferences()
        if (recentsBlurObserverRegistered) return
        recentsBlurObserverRegistered = true
        ModuleHelper.observePreferenceChange(object : ModuleHelper.PreferenceObserver {
            override fun onChange(key: String?) = ModuleHelper.guarded {
                if (key == null || key == PREF_RECENTS_BLUR || key == PREF_HIDE_FROM_RECENTS) {
                    refreshRecentsBlurPreferences()
                }
            }
        })
    }

    private fun launcherFromFastBlurWindow(chain: XposedInterface.Chain): Any? {
        return try {
            (chain.getArg(1) as? Window)?.context
        } catch (t: Throwable) {
            FatalErrors.rethrowIfFatal(t)
            null
        }
    }

    @JvmStatic
    internal fun resolveRecentsBlurRatio(percent: Int): Float = percent.coerceIn(0, 100) / 100f

    @JvmStatic
    internal fun resolveRecentsBlurOverrideEnabled(percent: Int): Boolean = percent < 100

    @JvmStatic
    internal fun shouldSkipOriginalEnterRecents(fromFsGesture: Boolean, blurRatio: Float): Boolean =
        !fromFsGesture || blurRatio == 0f

    @JvmStatic
    internal fun resolveRecentsFastBlurRatio(
        requested: Float,
        recentsOverride: Boolean,
        recentsSessionActive: Boolean,
        folderActive: Boolean,
        recentsRatio: Float,
        pendingCustomRatio: Boolean
    ): Float {
        if (folderActive || requested <= 0f) return requested
        if (!recentsOverride) return requested
        if (pendingCustomRatio) return recentsRatio
        if (recentsSessionActive && recentsRatio == 0f) return recentsRatio
        return requested
    }

    internal fun resolveCompleteRecentsBlurRatio(requested: Float, override: Boolean,
        folderActive: Boolean, ratio: Float): Float =
        if (override && !folderActive && requested > 0f) requested * ratio else requested

    @JvmStatic
    fun HideStatusBarInRecentsHook(lpparam: PackageReadyParam) {
        ModuleHelper.findAndHookMethod("com.miui.home.launcher.common.DeviceLevelUtils", lpparam.classLoader, "isHideStatusBarWhenEnterRecents", HookerClassHelper.returnConstant(true))
        ModuleHelper.findAndHookMethod("com.miui.home.launcher.DeviceConfig", lpparam.classLoader, "keepStatusBarShowingForBetterPerformance", HookerClassHelper.returnConstant(false))
    }

    @JvmStatic
    fun isRecentsHideAppNameEnabled(prefs: PrefMap): Boolean {
        if (prefs.getBoolean("system_recents_card_style")) return true
        return prefs.getStringAsInt("system_recents_card_style", 0) == 1
    }

    @JvmStatic
    fun RecentsHideAppNameHook(lpparam: PackageReadyParam) {
        ModuleHelper.findAndHookMethod(
            "com.miui.home.recents.views.TaskView",
            lpparam.classLoader,
            "onFinishInflate",
            object : MethodHook() {
                override fun after(callback: AfterHookCallback) {
                    if (callback.getThrowable() != null) return
                    val taskView = callback.getThisObject() as? View ?: return
                    try {
                        val resources = taskView.resources
                        val titleId = resources.getIdentifier("title", "id", MIUI_HOME_PACKAGE)
                        if (titleId != 0) taskView.findViewById<View>(titleId)?.visibility = View.GONE
                    } catch (t: Throwable) {
                        tv.withaibuild.customiuizer.mods.utils.FatalErrors.unwrapAndRethrowIfFatal(t)
                        XposedHelpers.log("RecentsHideAppName", t)
                    }
                }
            }
        )
    }

    @JvmStatic
    fun DisableLauncherLogHook(lpparam: PackageReadyParam) {
        LauncherCompatibility.observe()
        val suppress = object : MethodHook(XposedInterface.PRIORITY_HIGHEST) {
            override fun intercept(chain: XposedInterface.Chain): Any? =
                if (LauncherCompatibility.disableLog) false else chain.proceed()
        }
        ModuleHelper.findAndHookMethod("com.miui.home.launcher.AnalyticalDataCollectorJobService", lpparam.classLoader,
            "onStartJob", JobParameters::class.java, suppress)
        ModuleHelper.findAndHookMethod("com.miui.home.launcher.AnalyticalDataCollector", lpparam.classLoader,
            "canTrackLaunchAppEvent", suppress)
        // OneTrack reads this final flag during init. Only a launcher restart can restore its native setup.
        val oneTrack = XposedHelpers.findClassIfExists("com.miui.home.launcher.common.OneTrackInterfaceUtils", lpparam.classLoader) ?: return
        if (LauncherCompatibility.disableLog && XposedHelpers.getStaticObjectField(oneTrack, "IS_ENABLE") == true) {
            XposedHelpers.setStaticBooleanField(oneTrack, "IS_ENABLE", false)
        }
    }

    @JvmStatic
    fun setupLauncher(lpparam: PackageReadyParam) {
        ModuleHelper.findAndHookMethod("com.miui.home.launcher.Launcher", lpparam.classLoader, "registerBroadcastReceivers", object : MethodHook() {
            override fun intercept(chain: XposedInterface.Chain): Any? {
                var result: Any? = null
                var throwable: Throwable? = null
                try {
                    result = chain.proceed()
                } catch (t: Throwable) {
                    throwable = t
                    result = null
                }
                try {
                    val thisObject = chain.getThisObject()

                    val act = thisObject as Activity
                    val intentFilter = IntentFilter()
                    intentFilter.addAction(GlobalActions.EVENT_PREFIX + "FETCHAPPCONFIG")

                    val fetchAppConfigReceiver = ModuleHelper.registerOwnedReceiver(
                        act,
                        act,
                        "fetchAppConfigReceiver",
                        intentFilter,
                        Context.RECEIVER_EXPORTED,
                        GlobalActions.BROADCAST_PERMISSION
                    ) { receiver, _, context, intent ->
                        ModuleHelper.guarded {
                            if (intent.action == null) {
                                if (receiver.isOrderedBroadcast) receiver.setResultCode(GlobalActions.ACTION_FAILED)
                            } else if (ModuleHelper.isTrustedBroadcast(receiver, Helpers.modulePkg, rejectionResultCode = GlobalActions.ACTION_FAILED)) {
                                if ((GlobalActions.EVENT_PREFIX + "FETCHAPPCONFIG") == intent.action) {
                                    val pushIntent = Intent(GlobalActions.EVENT_PREFIX + "PUSHAPPCONFIG")
                                    pushIntent.setPackage(Helpers.modulePkg)
                                    val datatype = intent.getStringExtra("DATATYPE")
                                    pushIntent.putExtra("DATATYPE", datatype)
                                    if ("privacy" == datatype) {
                                        @Suppress("WrongConstant")
                                        val mSecurityManager = context.getSystemService("security") as SecurityManager
                                        val privacyAppsMap = HashMap<Int, MutableList<String>>()
                                        privacyAppsMap[0] = mSecurityManager.getAllPrivacyApps(0) as MutableList<String>
                                        privacyAppsMap[999] = mSecurityManager.getAllPrivacyApps(999) as MutableList<String>
                                        pushIntent.putExtra("privacyAppsMap", privacyAppsMap)
                                        ModuleHelper.sendBroadcastWithIdentity(context, pushIntent)
                                    } else if ("privacy_change" == datatype) {
                                        val userId = intent.getIntExtra("userId", 0)
                                        val pkgName = intent.getStringExtra("app")
                                        val privacy = intent.getBooleanExtra("privacy", false)
                                        @Suppress("WrongConstant")
                                        val mSecurityManager = context.getSystemService("security") as SecurityManager
                                        if (pkgName != null) mSecurityManager.setPrivacyApp(pkgName, userId, privacy)
                                        context.contentResolver.notifyChange(Uri.parse("content://com.miui.securitycenter.provider/update_privacyapps_icon"), null)
                                    }
                                }
                                if (receiver.isOrderedBroadcast) receiver.setResultCode(GlobalActions.ACTION_HANDLED)
                            }
                        }
                    }

                } catch (t: Throwable) {
                    XposedHelpers.log(t)
                }
                return XposedHelpers.throwOrReturn(throwable, result)
            }
        })

        ModuleHelper.findAndHookMethod("com.miui.home.launcher.Launcher", lpparam.classLoader, "onDestroy", object : MethodHook() {
            override fun intercept(chain: XposedInterface.Chain): Any? {
                var result: Any? = null
                var throwable: Throwable? = null
                try {
                    val act = chain.getThisObject() as Activity
                    ModuleHelper.unregisterOwnedReceiver(act, "secretCodeReceiver")
                    ModuleHelper.unregisterOwnedReceiver(act, "fetchAppConfigReceiver")
                    result = chain.proceed()
                } catch (t: Throwable) {
                    throwable = t
                    result = null
                }
                return XposedHelpers.throwOrReturn(throwable, result)
            }
        })
    }
}
