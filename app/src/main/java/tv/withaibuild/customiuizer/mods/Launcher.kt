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
import java.lang.ref.WeakReference
import java.lang.reflect.Field
import java.lang.reflect.Modifier
import java.util.HashMap
import io.github.libxposed.api.XposedModuleInterface.PackageReadyParam
import io.github.libxposed.api.XposedInterface
import miui.security.SecurityManager
import tv.withaibuild.customiuizer.MainModule
import tv.withaibuild.customiuizer.mods.utils.FeatureInstallResult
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
    inline fun <T> withWindow(window: Window?, block: () -> T): T {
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
    private var zeroBlurWindow: WeakReference<Window>? = null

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
    fun RecentsBlurRatioHook(lpparam: PackageReadyParam): FeatureInstallResult {
        val loader = lpparam.classLoader
        val blur = LauncherBlur.resolve(loader) ?: return FeatureInstallResult.FAILED_PERMANENT
        val state = XposedHelpers.findClassIfExists("com.miui.home.launcher.LauncherState", loader)
            ?: return FeatureInstallResult.FAILED_PERMANENT
        val gesture = XposedHelpers.findFieldIfExists(state, "mIsFromFsGesture")
            ?: return FeatureInstallResult.FAILED_PERMANENT
        if (gesture.type != java.lang.Boolean.TYPE || Modifier.isStatic(gesture.modifiers)) {
            return FeatureInstallResult.FAILED_PERMANENT
        }
        val resetScope = RecentsBlurScope()
        if (ModuleHelper.hookMethod(blur.endpoint, recentsFastBlurHook(blur, resetScope)) == null) {
            return FeatureInstallResult.FAILED_TRANSIENT
        }
        installRecentsBlurSnapshot()
        val exit = ModuleHelper.findAndHookMethod(blur.utils, "fastBlurWhenExitRecents",
            blur.launcher, state, java.lang.Boolean.TYPE, EndRecentsBlur)
        val stateExit = ModuleHelper.findAndHookMethodSilently("com.miui.home.recents.OverviewState",
            loader, "onExitState", blur.launcher, EndRecentsBlur)
        ModuleHelper.findAndHookMethod(blur.utils, "fastBlurWhenEnterRecents",
            blur.launcher, state, java.lang.Boolean.TYPE, enterRecentsBlurHook(blur, gesture, exit != null || stateExit))
        ModuleHelper.findAndHookMethod(blur.utils, "fastBlurWhenGestureResetTaskView",
            blur.launcher, java.lang.Boolean.TYPE, object : MethodHook() {
                override fun intercept(chain: XposedInterface.Chain): Any? {
                    if (recentsBlurRatio >= 1f) return chain.proceed()
                    val window = (chain.getArg(0) as? Activity)?.window
                    return resetScope.withWindow(window) { chain.proceed() }
                }
            })
        ModuleHelper.findAndHookMethodSilently(blur.utils, "fastBlurWhenUseCompleteRecentsBlur",
            blur.launcher, java.lang.Float.TYPE, java.lang.Boolean.TYPE, object : MethodHook() {
                override fun intercept(chain: XposedInterface.Chain): Any? {
                    // Scale captured progress before the native lambda is posted.
                    val ratio = recentsBlurRatio
                    if (ratio >= 1f) return chain.proceed()
                    val requested = chain.getArg(1) as Float
                    if (requested <= 0f) return chain.proceed()
                    val active = blur.isFolderActiveForBlur(chain.getArg(0)) ?: return chain.proceed()
                    val applied = resolveCompleteRecentsBlurRatio(requested, active, ratio)
                    if (applied == requested) return chain.proceed()
                    val args = XposedHelpers.getArgsArray(chain)
                    args[1] = applied
                    return chain.proceed(args)
                }
            })
        return FeatureInstallResult.INSTALLED
    }

    internal fun enterRecentsBlurHook(blur: LauncherBlur, gesture: Field, hasExit: Boolean) = object : MethodHook() {
        override fun intercept(chain: XposedInterface.Chain): Any? {
            val ratio = recentsBlurRatio
            if (ratio >= 1f) return chain.proceed()
            val state = chain.getArg(1) ?: return chain.proceed()
            if (!shouldSkipOriginalEnterRecents(gesture.getBoolean(state), ratio)) return chain.proceed()
            val window = (chain.getArg(0) as? Activity)?.window ?: return chain.proceed()
            // A native blur may synchronously exit or start another transition.
            val session = if (hasExit && ratio == 0f) WeakReference(window) else null
            zeroBlurWindow = session
            try {
                blur.apply(ratio, window, chain.getArg(2) as Boolean)
            } catch (t: Throwable) {
                if (zeroBlurWindow === session) zeroBlurWindow = null
                throw t
            }
            return null
        }
    }

    internal object EndRecentsBlur : MethodHook() {
        override fun intercept(chain: XposedInterface.Chain): Any? {
            val owner = zeroBlurWindow?.get()
            if (owner != null && (chain.getArg(0) as? Activity)?.window === owner) zeroBlurWindow = null
            return chain.proceed()
        }
    }

    internal fun recentsFastBlurHook(blur: LauncherBlur, resetScope: RecentsBlurScope) = object : MethodHook() {
        override fun intercept(chain: XposedInterface.Chain): Any? {
            val ratio = recentsBlurRatio
            if (ratio >= 1f) return chain.proceed()
            val requested = chain.getArg(0) as Float
            if (requested <= 0f || requested == ratio) return chain.proceed()
            val window = chain.getArg(1) as? Window ?: return chain.proceed()
            val session = zeroBlurWindow?.get() === window
            val reset = resetScope.matches(window)
            if (!session && !reset) return chain.proceed()
            val active = blur.isFolderActiveForBlur(window.context) ?: return chain.proceed()
            val applied = resolveRecentsFastBlurRatio(requested, session, active, ratio, reset)
            if (applied == requested) return chain.proceed()
            val args = XposedHelpers.getArgsArray(chain)
            args[0] = applied
            return chain.proceed(args)
        }
    }

    internal fun refreshRecentsBlurPreferences(key: String? = null) {
        if (key == null || key == PREF_RECENTS_BLUR) {
            recentsBlurRatio = resolveRecentsBlurRatio(MainModule.mPrefs.getInt(PREF_RECENTS_BLUR, 100))
            if (recentsBlurRatio != 0f) zeroBlurWindow = null
        }
        if (key == null || key == PREF_HIDE_FROM_RECENTS) {
            hideFromRecentsApps = HashSet(MainModule.mPrefs.getStringSet(PREF_HIDE_FROM_RECENTS))
        }
    }

    @JvmStatic
    internal fun installRecentsBlurSnapshot() {
        refreshRecentsBlurPreferences()
        if (recentsBlurObserverRegistered) return
        recentsBlurObserverRegistered = true
        ModuleHelper.observePreferenceChange(object : ModuleHelper.PreferenceObserver {
            override fun onChange(key: String?) = ModuleHelper.guarded { refreshRecentsBlurPreferences(key) }
        })
    }

    @JvmStatic
    internal fun resolveRecentsBlurRatio(percent: Int): Float = percent.coerceIn(0, 100) / 100f

    @JvmStatic
    internal fun shouldSkipOriginalEnterRecents(fromFsGesture: Boolean, blurRatio: Float): Boolean =
        !fromFsGesture || blurRatio == 0f

    @JvmStatic
    internal fun resolveRecentsFastBlurRatio(
        requested: Float,
        recentsSessionActive: Boolean,
        folderActive: Boolean,
        recentsRatio: Float,
        pendingCustomRatio: Boolean
    ): Float {
        if (folderActive || requested <= 0f) return requested
        if (recentsRatio >= 1f) return requested
        if (pendingCustomRatio) return recentsRatio
        if (recentsSessionActive && recentsRatio == 0f) return recentsRatio
        return requested
    }

    internal fun resolveCompleteRecentsBlurRatio(requested: Float, folderActive: Boolean, ratio: Float): Float =
        if (ratio < 1f && !folderActive && requested > 0f) requested * ratio else requested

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
