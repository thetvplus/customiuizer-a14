package tv.withaibuild.customiuizer.mods

import android.app.ActivityOptions
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.os.SystemClock
import android.os.UserHandle
import android.os.Handler
import android.view.View
import android.view.WindowManager
import android.widget.AbsListView
import android.widget.ImageView
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModuleInterface.PackageReadyParam
import io.github.libxposed.api.XposedModuleInterface.SystemServerStartingParam
import tv.withaibuild.customiuizer.MainModule
import tv.withaibuild.customiuizer.mods.utils.FatalErrors
import tv.withaibuild.customiuizer.mods.utils.HookerClassHelper
import tv.withaibuild.customiuizer.mods.utils.HookerClassHelper.MethodHook
import tv.withaibuild.customiuizer.mods.utils.ModuleHelper
import tv.withaibuild.customiuizer.mods.utils.ResourceConstants
import tv.withaibuild.customiuizer.mods.utils.XposedHelpers
import tv.withaibuild.customiuizer.utils.PrefMap
import java.lang.invoke.MethodHandles
import java.lang.ref.WeakReference
import java.util.ArrayList

/**
 * Window, rotation and free-form hooks.
 * Orientation and all-rotations behaviour, the free-form and floating-window
 * blacklists, multi-window entry points, overscroll and overlay suppression.
 */
object SystemWindowHooks {

    internal data class WindowSnapshot(
        val autoRotateState: Int = 0,
        val allowAllRotations: Int = 0,
        val floatApps: Set<String> = emptySet(),
        val floatAppsBlack: Set<String> = emptySet(),
    )

    @Volatile
    internal var windowConfig = WindowSnapshot()

    private var windowObserverRegistered = false

    internal fun refreshWindowSnapshot(prefs: PrefMap) {
        val allowFloat = prefs.getBoolean("system_betterpopups_allowfloat")
        windowConfig = WindowSnapshot(
            autoRotateState = prefs.getInt("qs_autorotate_state", 0),
            allowAllRotations = if (prefs.getStringAsInt("system_allrotations2", 1) == 2) 1 else 0,
            floatApps = if (allowFloat) HashSet(prefs.getStringSet("system_betterpopups_allowfloat_apps")) else emptySet(),
            floatAppsBlack = if (allowFloat) HashSet(prefs.getStringSet("system_betterpopups_allowfloat_apps_black")) else emptySet(),
        )
    }

    private fun installWindowSnapshot() {
        refreshWindowSnapshot(MainModule.mPrefs)
        if (windowObserverRegistered) return
        windowObserverRegistered = true
        ModuleHelper.observePreferenceChange(object : ModuleHelper.PreferenceObserver {
            override fun onChange(key: String?) = ModuleHelper.guarded {
                if (key == null ||
                    key == "qs_autorotate_state" ||
                    key == "system_allrotations2" ||
                    key == "system_betterpopups_allowfloat" ||
                    key == "system_betterpopups_allowfloat_apps" ||
                    key == "system_betterpopups_allowfloat_apps_black"
                ) refreshWindowSnapshot(MainModule.mPrefs)
            }
        })
    }

    @JvmStatic
    fun OrientationLockHook(lpparam: SystemServerStartingParam) {
        installWindowSnapshot()
        val windowClass = "com.android.server.wm.DisplayRotation"
        val rotMethod = "rotationForOrientation"
        ModuleHelper.hookAllMethods(windowClass, lpparam.classLoader, rotMethod, object : MethodHook() {
            override fun intercept(chain: XposedInterface.Chain): Any? {
                var result: Any?
                var throwable: Throwable? = null
                try {
                    result = chain.proceed()
                } catch (t: Throwable) {
                    throwable = t
                    result = null
                }
                try {
                    val args = chain.args

                    if ((args[0] as Int) == -1) {
                        val opt = windowConfig.autoRotateState
                        var prevOrient = args[1] as Int
                        val res = result as Int
                        if (opt == 1) {
                            if (prevOrient != 0 && prevOrient != 2) prevOrient = 0
                            if (res == 1 || res == 3) { result = prevOrient; throwable = null }
                        } else if (opt == 2) {
                            if (prevOrient != 1 && prevOrient != 3) prevOrient = 1
                            if (res == 0 || res == 2) { result = prevOrient; throwable = null }
                        }
                    }

                } catch (t: Throwable) {
                    XposedHelpers.log(t)
                }
                return XposedHelpers.throwOrReturn(throwable, result)
            }
        })
    }

    @JvmStatic
    fun AllRotationsHook(lpparam: SystemServerStartingParam) {
        installWindowSnapshot()
        ModuleHelper.hookAllConstructors("com.android.server.wm.DisplayRotation", lpparam.classLoader, object : MethodHook() {
            override fun intercept(chain: XposedInterface.Chain): Any? {
                var result: Any?
                var throwable: Throwable? = null
                try {
                    result = chain.proceed()
                } catch (t: Throwable) {
                    throwable = t
                    result = null
                }
                try {
                    val thisObject = chain.thisObject

                    XposedHelpers.setIntField(thisObject, "mAllowAllRotations", windowConfig.allowAllRotations)

                } catch (t: Throwable) {
                    XposedHelpers.log(t)
                }
                return XposedHelpers.throwOrReturn(throwable, result)
            }
        })
    }

    @JvmStatic
    fun NoOverscrollAppHook(lpparam: PackageReadyParam) {
        val hookParam = object : MethodHook() {
            override fun intercept(chain: XposedInterface.Chain): Any? {
                var result: Any? = null
                var throwable: Throwable? = null
                val args = XposedHelpers.getArgsArray(chain)
                try {

                    args[0] = false

                    result = chain.proceed(args)
                } catch (t: Throwable) {
                    throwable = t
                    result = null
                }
                return XposedHelpers.throwOrReturn(throwable, result)
            }
        }

        val sblCls = XposedHelpers.findClassIfExists("miuix.springback.view.SpringBackLayout", lpparam.classLoader)
        if (sblCls != null) {
            ModuleHelper.hookAllConstructors(sblCls, object : MethodHook() {
                override fun intercept(chain: XposedInterface.Chain): Any? {
                    var result: Any?
                    var throwable: Throwable? = null
                    try {
                        result = chain.proceed()
                    } catch (t: Throwable) {
                        throwable = t
                        result = null
                    }
                    try {
                        val thisObject = chain.thisObject

                        try {
                            XposedHelpers.callMethod(thisObject, "setSpringBackEnable", false)
                        } catch (t: Throwable) {
                            FatalErrors.unwrapAndRethrowIfFatal(t)
                            try { XposedHelpers.setBooleanField(thisObject, "mSpringBackEnable", false) } catch (t: Throwable) { FatalErrors.unwrapAndRethrowIfFatal(t) }
                        }

                    } catch (t: Throwable) {
                        XposedHelpers.log(t)
                    }
                    return XposedHelpers.throwOrReturn(throwable, result)
                }
            })
            ModuleHelper.findAndHookMethodSilently(sblCls, "setSpringBackEnable", Boolean::class.javaPrimitiveType!!, hookParam)
        }

        val rrvCls = XposedHelpers.findClassIfExists("androidx.recyclerview.widget.RemixRecyclerView", lpparam.classLoader)
        if (rrvCls != null) {
            ModuleHelper.hookAllConstructors(rrvCls, object : MethodHook() {
                override fun intercept(chain: XposedInterface.Chain): Any? {
                    var result: Any?
                    var throwable: Throwable? = null
                    try {
                        result = chain.proceed()
                    } catch (t: Throwable) {
                        throwable = t
                        result = null
                    }
                    try {
                        val thisObject = chain.thisObject

                        (thisObject as View).overScrollMode = View.OVER_SCROLL_NEVER
                        try {
                            XposedHelpers.callMethod(thisObject, "setSpringEnabled", false)
                        } catch (t: Throwable) {
                            FatalErrors.unwrapAndRethrowIfFatal(t)
                            try { XposedHelpers.setBooleanField(thisObject, "mSpringEnabled", false) } catch (t: Throwable) { FatalErrors.unwrapAndRethrowIfFatal(t) }
                        }

                    } catch (t: Throwable) {
                        XposedHelpers.log(t)
                    }
                    return XposedHelpers.throwOrReturn(throwable, result)
                }
            })
            ModuleHelper.findAndHookMethodSilently(rrvCls, "setSpringEnabled", Boolean::class.javaPrimitiveType!!, hookParam)
        }

        ModuleHelper.findAndHookMethod("android.widget.AbsListView", lpparam.classLoader, "initAbsListView", object : MethodHook() {
            override fun intercept(chain: XposedInterface.Chain): Any? {
                var result: Any? = null
                var throwable: Throwable? = null
                val thisObject = chain.thisObject
                try {

                    (thisObject as AbsListView).overScrollMode = View.OVER_SCROLL_NEVER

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
    fun AllowAllFloatHook(lpparam: PackageReadyParam) {
        ModuleHelper.findAndHookMethod("com.android.systemui.statusbar.notification.ExpandedNotification", lpparam.classLoader, "isEnableFloat", HookerClassHelper.returnConstant(true))
        ModuleHelper.findAndHookMethod("com.android.systemui.statusbar.notification.NotificationSettingsManager", lpparam.classLoader, "canFloat", Context::class.java, String::class.java, String::class.java, HookerClassHelper.returnConstant(true))
    }

    @JvmStatic
    fun TempHideOverlayAppHook(lpparam: SystemServerStartingParam) {
        ModuleHelper.hookAllConstructors("com.android.server.wm.WindowSurfaceController", lpparam.classLoader, object : MethodHook() {
            override fun intercept(chain: XposedInterface.Chain): Any? {
                return WindowSurfaceControlArgs.interceptFlags(chain) { flags, windowType ->
                    if (windowType != WindowManager.LayoutParams.TYPE_PHONE
                        && windowType != WindowManager.LayoutParams.TYPE_SYSTEM_OVERLAY
                        && windowType != WindowManager.LayoutParams.TYPE_SYSTEM_ALERT
                        && windowType != WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                    ) {
                        null
                    } else {
                        flags or WindowSurfaceControlArgs.SKIP_SCREENSHOT
                    }
                }
            }
        })
    }

    @JvmStatic
    fun BetterPopupsAllowFloatHook(lpparam: PackageReadyParam) {
        val row = Class.forName("com.android.systemui.statusbar.notification.row.MiuiExpandableNotificationRow", false, lpparam.classLoader)
        val hook = notificationSlideHook(row)
        installWindowSnapshot()
        checkNotNull(ModuleHelper.findAndHookMethod(row, "updateMiniWindowBar", hook))
    }

    // The resource list is fixed-size. Let the row supply its target (which may be null)
    // to the native contains call and keep the host's split-screen and intent checks.
    private class SlideList(val source: List<*>) : AbstractList<Any?>() {
        override val size get() = source.size
        override fun get(index: Int) = source[index]
        override fun contains(element: Any?): Boolean {
            val config = windowConfig
            if (element is String) {
                if (element in config.floatApps) return true
                if (element in config.floatAppsBlack) return false
            }
            return source.contains(element)
        }
    }

    internal fun notificationSlideHook(row: Class<*>): MethodHook {
        val manager = row.getDeclaredMethod("getMAppMiniWindowManager").apply { isAccessible = true }
        val settings = manager.returnType.getField("notificationSettingsManager")
        val slot = MethodHandles.publicLookup().findVarHandle(settings.type, "mAllowNotificationSlide", List::class.java)
        return object : MethodHook() {
            private var cached: SlideList? = null

            override fun intercept(chain: XposedInterface.Chain): Any? {
                val config = windowConfig
                if (config.floatApps.isEmpty() && config.floatAppsBlack.isEmpty()) return chain.proceed()
                val owner = ModuleHelper.guarded<Any?>(null) {
                    settings.get(manager.invoke(chain.thisObject))
                } ?: return chain.proceed()
                val list = ModuleHelper.guarded<SlideList?>(null) {
                    val source = slot.get(owner) as? List<*> ?: return@guarded null
                    if (source is SlideList) return@guarded null
                    val view = cached?.takeIf { it.source === source } ?: SlideList(source).also { cached = it }
                    view.takeIf { slot.compareAndSet(owner, source, it) }
                } ?: return chain.proceed()
                try {
                    return chain.proceed()
                } finally {
                    // A cloud refresh may have replaced the list during the host call.
                    ModuleHelper.guarded { slot.compareAndSet(owner, list, list.source) }
                }
            }
        }
    }

    private val cameraOnly = listOf("com.android.camera")

    internal fun floatingWindowBlacklistHook(shared: Boolean): MethodHook = object : MethodHook() {
        override fun intercept(chain: XposedInterface.Chain): Any? {
            val result = chain.proceed()
            if (result !is List<*>) return result
            // The local getter can return a shared list after releasing the framework lock.
            // Only the two cloud readers create a new ArrayList for the caller.
            if (shared || result !is ArrayList<*>) return cameraOnly
            return ModuleHelper.guarded<List<*>>(cameraOnly) {
                if (result.size != 1 || result[0] != cameraOnly[0]) {
                    result.clear()
                    @Suppress("UNCHECKED_CAST")
                    (result as ArrayList<String>).add(cameraOnly[0])
                }
                result
            }
        }
    }

    @JvmStatic
    private fun DisableFloatingWindowBlacklistHook(cl: ClassLoader) {
        val adapter = "android.util.MiuiMultiWindowAdapter"
        val cloud = floatingWindowBlacklistHook(shared = false)
        ModuleHelper.findAndHookMethodSilently(adapter, cl, "getStartFromFreeformBlackListFromCloud", Context::class.java, cloud)
        ModuleHelper.findAndHookMethod(adapter, cl, "getFreeformBlackList", floatingWindowBlacklistHook(shared = true))
        ModuleHelper.findAndHookMethod(adapter, cl, "getFreeformBlackListFromCloud", Context::class.java, cloud)
        ModuleHelper.findAndHookMethod(adapter, cl, "setFreeformBlackList", List::class.java, object : MethodHook() {
            override fun intercept(chain: XposedInterface.Chain): Any? = chain.proceed(arrayOf<Any?>(cameraOnly))
        })
        val utils = "android.util.MiuiMultiWindowUtils"
        ModuleHelper.findAndHookMethod(utils, cl, "isForceResizeable", HookerClassHelper.returnConstant(true))
        ModuleHelper.findAndHookMethodSilently(utils, cl, "isPkgMainActivityResizeable", Context::class.java, String::class.java, HookerClassHelper.returnConstant(true))
    }

    @JvmStatic
    fun DisableSideBarSuggestionHook(lpparam: PackageReadyParam) {
        DisableFloatingWindowBlacklistHook(lpparam.classLoader)
    }

    @JvmStatic
    fun NoFloatingWindowBlacklistHook(lpparam: SystemServerStartingParam) {
        MainModule.getResourceHooks().setThemeValueReplacement("android", "string-array", "freeform_black_list", ResourceConstants.module_resize_black_list)
        DisableFloatingWindowBlacklistHook(lpparam.classLoader)
        ModuleHelper.findAndHookMethod("com.android.server.wm.MiuiFreeformUtilImpl", lpparam.classLoader, "supportsFreeform", HookerClassHelper.returnConstant(true))
    }

    private data class FreeformCall(val caller: String?, val info: ActivityInfo, val intent: Intent)
    private val freeformCalls = NotificationLaunchScope<FreeformCall>()
    private val nextFreeform = FreeformRequest(SystemClock::elapsedRealtime)

    private fun shouldOpenInFreeForm(intent: Intent?, callingPackage: String?): Boolean {
        if (intent == null || intent.component == null) return false
        val pkgName = intent.component!!.packageName
        if (pkgName == "com.miui.home" || pkgName == "com.android.camera" || pkgName == "com.android.systemui") return false
        var openInFw = false
        val openFwWhenShare = MainModule.mPrefs.getBoolean("system_fw_forcein_actionsend")
        val compClassName = intent.component!!.className
        if (openFwWhenShare) {
            val whitelist = MainModule.mPrefs.getBoolean("system_fw_forcein_actionsend_in_whitelist")
            val appInList = MainModule.mPrefs.getStringSet("system_fw_forcein_actionsend_apps").contains(pkgName) == true
            if (whitelist xor appInList) {
                return false
            }
            if ("com.miui.packageinstaller" == pkgName && compClassName.contains("InstallPrepareAlertActivity")) {
                return true
            }
            if (Intent.ACTION_SEND == intent.action && pkgName != callingPackage) {
                openInFw = true
            } else if ("com.tencent.mm" == pkgName && compClassName.contains(".plugin.base.stub.WXEntryActivity")) {
                openInFw = true
            } else if ("com.tencent.mobileqq" == pkgName && (
                compClassName.contains(".activity.JumpActivity")
                || compClassName.contains(".activity.LoginActivity")
                || compClassName.contains(".agent.AgentActivity")
            )) {
                openInFw = true
            }
        }
        val openSettingFromSystemUI = MainModule.mPrefs.getBoolean("system_cc_freeform_when_longclick")
        if (openSettingFromSystemUI && "com.android.systemui" == callingPackage
            && ("com.android.settings" == pkgName
                || ("com.android.phone" == pkgName && compClassName.contains(".settings.MobileNetworkSettings"))
            )
        ) {
            openInFw = true
        }
        return openInFw
    }

    @JvmStatic
    fun OpenAppInFreeFormHook(lpparam: SystemServerStartingParam) {
        ModuleHelper.findAndHookMethod("com.android.server.wm.ActivityTaskManagerService", lpparam.classLoader, "onSystemReady", object : MethodHook() {
            override fun intercept(chain: XposedInterface.Chain): Any? {
                val result = chain.proceed()
                ModuleHelper.guarded {
                    val context = XposedHelpers.getObjectField(chain.thisObject, "mContext") as Context
                    val receiver = object : BroadcastReceiver() {
                        override fun onReceive(context: Context, intent: Intent) = ModuleHelper.guarded {
                            if (intent.action == GlobalActions.ACTION_PREFIX + "SetFreeFormPackage") {
                                nextFreeform.replace(intent.getStringExtra("package"), intent.getIntExtra("user", -1), intent.getStringExtra("component"))
                            }
                        }
                    }
                    ModuleHelper.registerModuleReceiver(context, "setFreeFormPackageReceiver", receiver,
                        IntentFilter(GlobalActions.ACTION_PREFIX + "SetFreeFormPackage"), Context.RECEIVER_NOT_EXPORTED)
                }
                return result
            }
        })

        val starter = XposedHelpers.findClass("com.android.server.wm.ActivityStarterImpl", lpparam.classLoader)
        // Preserve SecurityManagerService: this private decision has one verified layout caller.
        ModuleHelper.findAndHookMethod(starter, "startActivityByFreeForm", ActivityInfo::class.java, Intent::class.java, object : MethodHook() {
            override fun intercept(chain: XposedInterface.Chain): Any? {
                val original = chain.proceed()
                val call = freeformCalls.consumeIf { it.info === chain.getArg(0) && it.intent === chain.getArg(1) }
                    ?: return original
                return ModuleHelper.guarded(original) {
                    val pkg = call.info.packageName ?: return@guarded original
                    val user = call.info.applicationInfo.uid / 100000
                    val requested = nextFreeform.consume(pkg, user, call.intent.component?.flattenToString(), call.caller)
                    if (original == true || call.caller == null || (call.caller == pkg && call.caller != "com.miui.packageinstaller")) original
                    else requested || shouldOpenInFreeForm(call.intent, call.caller)
                }
            }
        })
        ModuleHelper.findAndHookMethod(starter, "checkStartActivityByFreeForm",
            XposedHelpers.findClass("android.app.IApplicationThread", lpparam.classLoader), ActivityInfo::class.java,
            Intent::class.java, String::class.java, Boolean::class.javaPrimitiveType!!, Int::class.javaPrimitiveType!!,
            String::class.java, XposedHelpers.findClass("com.android.server.wm.SafeActivityOptions", lpparam.classLoader), object : MethodHook() {
            override fun intercept(chain: XposedInterface.Chain): Any? {
                val call = ModuleHelper.guarded<FreeformCall?>(null) {
                    val info = chain.getArg(1) as? ActivityInfo ?: return@guarded null
                    val intent = chain.getArg(2) as? Intent ?: return@guarded null
                    val safeOptions = chain.getArg(7)
                    val options = safeOptions?.let { XposedHelpers.getObjectField(it, "mOriginalOptions") as? ActivityOptions }
                    if (options != null && XposedHelpers.getIntField(options, "mLaunchWindowingMode") == 5) null
                    else FreeformCall(chain.getArg(6) as? String, info, intent)
                }
                return freeformCalls.within(call) { chain.proceed() }
            }
        })
    }

    @JvmStatic
    fun MultiWindowPlusHook(lpparam: SystemServerStartingParam) {
        MainModule.getResourceHooks().setThemeValueReplacement("android", "string-array", "miui_resize_black_list", ResourceConstants.module_resize_black_list)
        val AtmClass = XposedHelpers.findClassIfExists("com.android.server.wm.ActivityTaskManagerServiceImpl", lpparam.classLoader)
        if (AtmClass != null) {
            ModuleHelper.findAndHookMethod(AtmClass, "updateResizeBlackList", Context::class.java, HookerClassHelper.DO_NOTHING)
            ModuleHelper.findAndHookMethod(AtmClass, "getSplitScreenBlackListFromXml", HookerClassHelper.DO_NOTHING)
            ModuleHelper.hookAllMethods(AtmClass, "inResizeBlackList", HookerClassHelper.returnConstant(false))
        }
    }

    @JvmStatic
    fun MultiWindowPlusHook(lpparam: PackageReadyParam) {
        if (lpparam.packageName == "com.miui.home") {
            ModuleHelper.findAndHookMethodSilently("com.android.systemui.shared.recents.model.Task", lpparam.classLoader, "isSupportSplit", HookerClassHelper.returnConstant(true))
            ModuleHelper.hookAllMethods("com.miui.home.recents.views.RecentMenuView", lpparam.classLoader, "onMessageEvent", object : MethodHook() {
                override fun intercept(chain: XposedInterface.Chain): Any? {
                    val result = chain.proceed()
                    ModuleHelper.guarded { scheduleMultiWindowEnable(chain.thisObject!!) }
                    return result
                }
            })
        }
    }

    internal fun scheduleMultiWindowEnable(menu: Any) {
        val key = "multiWindowEnableRunnable"
        val handler = XposedHelpers.getObjectField(menu, "mHandler") as Handler
        val old = XposedHelpers.removeAdditionalInstanceField(menu, key) as? Runnable
        old?.let(handler::removeCallbacks)
        val owner = WeakReference(menu)
        val task = object : Runnable {
            override fun run() = ModuleHelper.guarded {
                val target = owner.get() ?: return@guarded
                if (XposedHelpers.getAdditionalInstanceField(target, key) !== this) return@guarded
                XposedHelpers.removeAdditionalInstanceField(target, key)
                val multiWindow = XposedHelpers.getObjectField(target, "mMenuItemMultiWindow") as ImageView
                val smallWindow = XposedHelpers.getObjectField(target, "mMenuItemSmallWindow") as ImageView
                multiWindow.isEnabled = true; multiWindow.imageAlpha = 255
                smallWindow.isEnabled = true; smallWindow.imageAlpha = 255
            }
        }
        XposedHelpers.setAdditionalInstanceField(menu, key, task)
        if (!handler.postDelayed(task, 200)) XposedHelpers.removeAdditionalInstanceField(menu, key)
    }

    @JvmStatic
    fun AllowUntrustedTouchHook(lpparam: SystemServerStartingParam) {
        ModuleHelper.findAndHookMethod("com.android.server.wm.WindowState", lpparam.classLoader, "getTouchOcclusionMode", object : MethodHook() {
            override fun intercept(chain: XposedInterface.Chain): Any? {
                val original = try {
                    chain.proceed()
                } catch (t: Throwable) {
                    FatalErrors.unwrapAndRethrowIfFatal(t)
                    throw t
                }
                return try {
                    val mode = original as? Int ?: return original
                    if (mode == 1) {
                        2
                    } else {
                        val mAttrs = XposedHelpers.getObjectField(chain.thisObject, "mAttrs") as? WindowManager.LayoutParams
                        if (mAttrs?.type == WindowManager.LayoutParams.TYPE_TOAST) 2 else original
                    }
                } catch (t: Throwable) {
                    FatalErrors.unwrapAndRethrowIfFatal(t)
                    XposedHelpers.log(t)
                    original
                }
            }
        })
    }

}
