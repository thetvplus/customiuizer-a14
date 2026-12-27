package tv.withaibuild.customiuizer.mods

import android.app.Activity
import android.app.KeyguardManager
import android.content.ContentResolver
import android.content.Context
import android.graphics.Rect
import android.hardware.Sensor
import android.hardware.SensorManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.AttributeSet
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.FrameLayout
import io.github.libxposed.api.XposedModuleInterface.PackageReadyParam
import io.github.libxposed.api.XposedInterface
import miui.process.ProcessManager
import tv.withaibuild.customiuizer.MainModule
import tv.withaibuild.customiuizer.mods.utils.FatalErrors
import tv.withaibuild.customiuizer.mods.utils.FeatureInstallResult
import tv.withaibuild.customiuizer.mods.utils.PreparedHookBatch
import tv.withaibuild.customiuizer.mods.utils.HookerClassHelper
import tv.withaibuild.customiuizer.mods.utils.HookerClassHelper.MethodHook
import tv.withaibuild.customiuizer.mods.utils.ModuleHelper
import tv.withaibuild.customiuizer.mods.utils.ResourceHooks
import tv.withaibuild.customiuizer.mods.utils.ShakeManager
import tv.withaibuild.customiuizer.mods.utils.XposedHelpers
import java.lang.ref.WeakReference
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import tv.withaibuild.customiuizer.utils.HookUtils

/**
 * Home screen gesture hooks.
 * Swipes on the workspace and hotseat, shake, full-screen gestures, double tap,
 * pinch, and the assistant gesture.
 */
object LauncherGestureHooks {

    private const val HOTSEAT_HORIZONTAL_DETECTOR_KEY = "customiuizer_hotseat_horizontal_detector"

    internal fun obtainHotSeatDetector(hotSeat: ViewGroup): GestureDetector {
        val existing = XposedHelpers.getAdditionalInstanceField(hotSeat, HOTSEAT_HORIZONTAL_DETECTOR_KEY) as? GestureDetector
        if (existing != null) return existing

        val detector = GestureDetector(hotSeat.context.applicationContext, SwipeListenerHorizontal(hotSeat))
        XposedHelpers.setAdditionalInstanceField(hotSeat, HOTSEAT_HORIZONTAL_DETECTOR_KEY, detector)
        return detector
    }

    private const val PREF_LAUNCHER_SWIPE_DOWN_ACTION = "launcher_swipedown_action"
    private const val PREF_LAUNCHER_SWIPE_UP_ACTION = "launcher_swipeup_action"
    private const val PREF_LAUNCHER_PINCH_ACTION = "launcher_pinch_action"
    private const val PREF_FSG_HORIZ = "controls_fsg_horiz"
    private const val PREF_FSG_SWIPE_STOP = "controls_fsg_swipeandstop_action"
    private const val PREF_FSG_HORIZ_APPS = "controls_fsg_horiz_apps"
    private const val PREF_FSG_SWIPE_STOP_DISABLE_VIBRATE = "controls_fsg_swipeandstop_disablevibrate"

    @Volatile
    private var swipeDownCustom = false

    @Volatile
    private var swipeUpCustom = false

    @Volatile
    private var pinchCustom = false

    @Volatile
    private var horizontalGestures = false

    @Volatile
    private var syncHorizontalWindows: Runnable? = null

    @Volatile
    private var swipeStopCustom = false

    @Volatile
    private var fsgHorizApps: Set<String> = emptySet()

    @Volatile
    private var disableSwipeAndStopVibrate = false

    private var homescreenSwipeSnapshotInstalled = false

    internal fun refreshHomescreenSwipeSnapshots() = onHomescreenSwipePreferenceChanged(null)

    internal fun onHomescreenSwipePreferenceChanged(key: String?) {
        val prefs = MainModule.mPrefs
        if (key == null || key == PREF_LAUNCHER_SWIPE_DOWN_ACTION) swipeDownCustom = prefs.getInt(PREF_LAUNCHER_SWIPE_DOWN_ACTION, 1) > 1
        if (key == null || key == PREF_LAUNCHER_SWIPE_UP_ACTION) swipeUpCustom = prefs.getInt(PREF_LAUNCHER_SWIPE_UP_ACTION, 1) > 1
        if (key == null || key == PREF_LAUNCHER_PINCH_ACTION) pinchCustom = prefs.getInt(PREF_LAUNCHER_PINCH_ACTION, 1) > 1
        if (key == null || key == PREF_FSG_HORIZ) {
            val enabled = prefs.getBoolean(PREF_FSG_HORIZ)
            if (horizontalGestures != enabled) {
                horizontalGestures = enabled
                syncHorizontalWindows?.let { Handler(Looper.getMainLooper()).post(it) }
            }
        }
        if (key == null || key == PREF_FSG_SWIPE_STOP) swipeStopCustom = prefs.getInt(PREF_FSG_SWIPE_STOP, 1) > 1
        if (key == null || key == PREF_FSG_HORIZ_APPS) fsgHorizApps = HashSet(prefs.getStringSet(PREF_FSG_HORIZ_APPS))
        if (key == null || key == PREF_FSG_SWIPE_STOP_DISABLE_VIBRATE) {
            disableSwipeAndStopVibrate = prefs.getBoolean(PREF_FSG_SWIPE_STOP_DISABLE_VIBRATE)
        }
    }

    private fun installHomescreenSwipeSnapshot() {
        if (homescreenSwipeSnapshotInstalled) return
        homescreenSwipeSnapshotInstalled = true
        refreshHomescreenSwipeSnapshots()
        ModuleHelper.observePreferenceChange(object : ModuleHelper.PreferenceObserver {
            override fun onChange(key: String?) = ModuleHelper.guarded {
                onHomescreenSwipePreferenceChanged(key)
            }
        })
    }

    internal fun onStatusBarSwipeCanInterceptTouch(chain: XposedInterface.Chain): Any? {
        return if (swipeDownCustom) false else chain.proceed()
    }

    internal fun onAllAppsSwipeCanInterceptTouch(chain: XposedInterface.Chain): Any? {
        return if (swipeUpCustom) false else chain.proceed()
    }

    internal fun shouldBlockPinchScale(): Boolean = pinchCustom

    internal fun isFsgHorizApp(pkg: String): Boolean = pkg in fsgHorizApps

    internal fun isSwipeAndStopVibrateDisabled(): Boolean = disableSwipeAndStopVibrate

    @JvmStatic
    fun HomescreenSwipesHook(lpparam: PackageReadyParam) {
        installHomescreenSwipeSnapshot()
        ModuleHelper.findAndHookMethod("com.miui.home.launcher.Workspace", lpparam.classLoader, "onVerticalGesture", Int::class.javaPrimitiveType!!, MotionEvent::class.java, object : MethodHook() {
            override fun intercept(chain: XposedInterface.Chain): Any? {
                var skipped = false
                var result: Any? = null
                var throwable: Throwable? = null
                val thisObject = chain.getThisObject()
                try {
                    if (XposedHelpers.callMethod(thisObject, "isInNormalEditingMode") as Boolean) {
                        if (skipped) { return XposedHelpers.throwOrReturn(throwable, result) }
                        return XposedHelpers.proceedOrThrow(chain, throwable)
                    }
                    val helperContext = (thisObject as ViewGroup).context
                    val fingers = (chain.getArg(1) as? MotionEvent)?.pointerCount ?: 1
                    val key = LauncherVerticalGesture.resolveKey(chain.getArg(0) as Int, fingers)
                    if (key != null && GlobalActions.handleAction(helperContext, key)) {
                        skipped = true
                        result = true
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

        ModuleHelper.findAndHookMethodSilently("com.miui.home.launcher.uioverrides.StatusBarSwipeController", lpparam.classLoader, "canInterceptTouch", MotionEvent::class.java, object : MethodHook() {
            override fun intercept(chain: XposedInterface.Chain): Any? {
                return onStatusBarSwipeCanInterceptTouch(chain)
            }
        })

        ModuleHelper.findAndHookMethodSilently("com.miui.home.launcher.uioverrides.AllAppsSwipeController", lpparam.classLoader, "canInterceptTouch", MotionEvent::class.java, object : MethodHook() {
            override fun intercept(chain: XposedInterface.Chain): Any? {
                return onAllAppsSwipeCanInterceptTouch(chain)
            }
        })

        // content_center, global_search, notification_bar
        ModuleHelper.findAndHookMethodSilently("com.miui.home.launcher.allapps.LauncherMode", lpparam.classLoader, "getPullDownGesture", Context::class.java, object : MethodHook() {
            override fun intercept(chain: XposedInterface.Chain): Any? {
                var result: Any? = null
                var throwable: Throwable? = null
                try {
                    result = chain.proceed()
                } catch (t: Throwable) {
                    FatalErrors.rethrowIfFatal(t)
                    throwable = t
                    result = null
                }
                try {
                    if (swipeDownCustom) { result = "no_action"; throwable = null }
                } catch (t: Throwable) {
                    FatalErrors.rethrowIfFatal(t)
                    XposedHelpers.log(t)
                }
                return XposedHelpers.throwOrReturn(throwable, result)
            }
        })

        // content_center, global_search
        ModuleHelper.findAndHookMethodSilently("com.miui.home.launcher.allapps.LauncherMode", lpparam.classLoader, "getSlideUpGesture", Context::class.java, object : MethodHook() {
            override fun intercept(chain: XposedInterface.Chain): Any? {
                var skipped = false
                var result: Any? = null
                var throwable: Throwable? = null
                try {
                    if (swipeUpCustom) { skipped = true; result = "no_action"; throwable = null }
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

        if (ModuleHelper.findAndHookMethodSilently("com.miui.home.launcher.DeviceConfig", lpparam.classLoader, "isGlobalSearchEnable", Context::class.java, object : MethodHook() {
                override fun intercept(chain: XposedInterface.Chain): Any? {
                    var skipped = false
                    var result: Any? = null
                    var throwable: Throwable? = null
                    try {
                        if (swipeUpCustom) { skipped = true; result = false; throwable = null }
                        if (skipped) { return XposedHelpers.throwOrReturn(throwable, result) }
                        result = chain.proceed()
                    } catch (t: Throwable) {
                        throwable = t
                        result = null
                    }
                    return XposedHelpers.throwOrReturn(throwable, result)
                }
            })) {
            ModuleHelper.findAndHookMethodSilently("com.miui.home.launcher.search.SearchEdgeLayout", lpparam.classLoader, "isTopSearchEnable", object : MethodHook() {
                override fun intercept(chain: XposedInterface.Chain): Any? {
                    var skipped = false
                    var result: Any? = null
                    var throwable: Throwable? = null
                    try {
                        if (swipeDownCustom) { skipped = true; result = false; throwable = null }
                        if (skipped) { return XposedHelpers.throwOrReturn(throwable, result) }
                        result = chain.proceed()
                    } catch (t: Throwable) {
                        throwable = t
                        result = null
                    }
                    return XposedHelpers.throwOrReturn(throwable, result)
                }
            })
            ModuleHelper.findAndHookMethodSilently("com.miui.home.launcher.search.SearchEdgeLayout", lpparam.classLoader, "isBottomGlobalSearchEnable", object : MethodHook() {
                override fun intercept(chain: XposedInterface.Chain): Any? {
                    var skipped = false
                    var result: Any? = null
                    var throwable: Throwable? = null
                    try {
                        if (swipeUpCustom) { skipped = true; result = false; throwable = null }
                        if (skipped) { return XposedHelpers.throwOrReturn(throwable, result) }
                        result = chain.proceed()
                    } catch (t: Throwable) {
                        throwable = t
                        result = null
                    }
                    return XposedHelpers.throwOrReturn(throwable, result)
                }
            })
            ModuleHelper.findAndHookMethodSilently("com.miui.home.launcher.DeviceConfig", lpparam.classLoader, "isGlobalSearchBottomEffectEnable", Context::class.java, object : MethodHook() {
                override fun intercept(chain: XposedInterface.Chain): Any? {
                    var skipped = false
                    var result: Any? = null
                    var throwable: Throwable? = null
                    try {
                        if (swipeUpCustom) { skipped = true; result = false; throwable = null }
                        if (skipped) { return XposedHelpers.throwOrReturn(throwable, result) }
                        result = chain.proceed()
                    } catch (t: Throwable) {
                        throwable = t
                        result = null
                    }
                    return XposedHelpers.throwOrReturn(throwable, result)
                }
            })
        } else if (!ModuleHelper.findAndHookMethodSilently("com.miui.home.launcher.DeviceConfig", lpparam.classLoader, "allowedSlidingUpToStartGolbalSearch", Context::class.java, object : MethodHook() {
                override fun intercept(chain: XposedInterface.Chain): Any? {
                    var skipped = false
                    var result: Any? = null
                    var throwable: Throwable? = null
                    try {
                        if (swipeUpCustom) { skipped = true; result = false; throwable = null }
                        if (skipped) { return XposedHelpers.throwOrReturn(throwable, result) }
                        result = chain.proceed()
                    } catch (t: Throwable) {
                        throwable = t
                        result = null
                    }
                    return XposedHelpers.throwOrReturn(throwable, result)
                }
            })) {
            if (lpparam.packageName == "com.miui.home") XposedHelpers.log("HomescreenSwipesHook", "Cannot disable swipe up search")
        }
    }

    @JvmStatic
    fun HotSeatSwipesHook(lpparam: PackageReadyParam) {
        ModuleHelper.findAndHookMethod("com.miui.home.launcher.overlay.assistant.AssistantOverlaySwipeController", lpparam.classLoader, "canInterceptTouch", MotionEvent::class.java, object : MethodHook() {
            private var mHotHeatTouchRect: Rect? = null
            override fun intercept(chain: XposedInterface.Chain): Any? {
                var result: Any? = null
                var throwable: Throwable? = null
                try {
                    result = chain.proceed()
                } catch (t: Throwable) {
                    FatalErrors.rethrowIfFatal(t)
                    throwable = t
                    result = null
                }
                try {
                    val thisObject = chain.getThisObject()

                    val canInterceptTouch = result as Boolean
                    if (canInterceptTouch) {
                        val rect = mHotHeatTouchRect ?: Rect().also { mHotHeatTouchRect = it }
                        val mLauncher = XposedHelpers.getObjectField(thisObject, "mLauncher")
                        val mHotSeats = XposedHelpers.callMethod(mLauncher, "getHotSeats") as FrameLayout
                        mHotSeats.getHitRect(rect)
                        val motionEvent = chain.getArg(0) as MotionEvent
                        if (rect.contains(motionEvent.x.toInt(), motionEvent.y.toInt())) {
                            result = false
                            throwable = null
                        }
                    }

                } catch (t: Throwable) {
                    FatalErrors.rethrowIfFatal(t)
                    XposedHelpers.log(t)
                }
                return XposedHelpers.throwOrReturn(throwable, result)
            }
        })
        ModuleHelper.findAndHookMethod("com.miui.home.launcher.hotseats.HotSeats", lpparam.classLoader, "dispatchTouchEvent", MotionEvent::class.java, hotSeatTouchHook())
    }

    internal fun hotSeatTouchHook() = object : MethodHook() {
        override fun intercept(chain: XposedInterface.Chain): Any? {
            ModuleHelper.guarded {
                val ev = chain.getArg(0) as? MotionEvent ?: return@guarded
                val hotSeat = chain.getThisObject() as? ViewGroup ?: return@guarded
                obtainHotSeatDetector(hotSeat).onTouchEvent(ev)
            }
            // Optional gesture observation cannot skip native dispatch after a module error.
            // The native call remains outside the guard, with its result/exception intact.
            return chain.proceed()
        }
    }

    internal class SwipeListenerHorizontal(hotSeat: ViewGroup) : GestureDetector.SimpleOnGestureListener() {
        private val ownerRef = WeakReference(hotSeat)
        private val minDistance = Math.round(75 * hotSeat.resources.displayMetrics.density)
        private val minVelocity = Math.round(33 * hotSeat.resources.displayMetrics.density)

        override fun onFling(e1: MotionEvent?, e2: MotionEvent, velocityX: Float, velocityY: Float): Boolean {
            if (e1 == null) return false
            val owner = ownerRef.get() ?: return false
            val context = owner.context
            val dx = e2.x - e1.x
            val dy = e2.y - e1.y
            if (Math.abs(dx) <= Math.abs(dy) || Math.abs(velocityX) <= Math.abs(velocityY)) return false

            if (dx > minDistance && Math.abs(velocityX) > minVelocity)
                return GlobalActions.handleAction(context, "launcher_swiperight")

            if (-dx > minDistance && Math.abs(velocityX) > minVelocity)
                return GlobalActions.handleAction(context, "launcher_swipeleft")

            return false
        }
    }

    @JvmStatic
    fun ShakeHook(lpparam: PackageReadyParam) {
        val shakeMgrKey = "MIUIZER_SHAKE_MGR"

        ModuleHelper.findAndHookMethod("com.miui.home.launcher.Launcher", lpparam.classLoader, "onResume", object : MethodHook() {
            override fun intercept(chain: XposedInterface.Chain): Any? {
                var result: Any? = null
                var throwable: Throwable? = null
                try {
                    result = chain.proceed()
                } catch (t: Throwable) {
                    FatalErrors.rethrowIfFatal(t)
                    throwable = t
                    result = null
                }
                try {
                    val thisObject = chain.getThisObject()

                    var shakeMgr = XposedHelpers.getAdditionalInstanceField(thisObject, shakeMgrKey) as ShakeManager?
                    if (shakeMgr == null) {
                        shakeMgr = ShakeManager(thisObject as Context)
                        XposedHelpers.setAdditionalInstanceField(thisObject, shakeMgrKey, shakeMgr)
                    }
                    val launcherActivity = thisObject as Activity
                    val sensorMgr = launcherActivity.getSystemService(Context.SENSOR_SERVICE) as SensorManager
                    shakeMgr.reset()
                    sensorMgr.registerListener(shakeMgr, sensorMgr.getDefaultSensor(Sensor.TYPE_ACCELEROMETER), SensorManager.SENSOR_DELAY_NORMAL)

                } catch (t: Throwable) {
                    FatalErrors.rethrowIfFatal(t)
                    XposedHelpers.log(t)
                }
                return XposedHelpers.throwOrReturn(throwable, result)
            }
        })

        ModuleHelper.findAndHookMethod("com.miui.home.launcher.Launcher", lpparam.classLoader, "onPause", object : MethodHook() {
            override fun intercept(chain: XposedInterface.Chain): Any? {
                var result: Any? = null
                var throwable: Throwable? = null
                try {
                    result = chain.proceed()
                } catch (t: Throwable) {
                    FatalErrors.rethrowIfFatal(t)
                    throwable = t
                    result = null
                }
                try {
                    val thisObject = chain.getThisObject()

                    if (XposedHelpers.getAdditionalInstanceField(thisObject, shakeMgrKey) == null) { return XposedHelpers.throwOrReturn(throwable, result) }
                    val launcherActivity = thisObject as Activity
                    val sensorMgr = launcherActivity.getSystemService(Context.SENSOR_SERVICE) as SensorManager
                    sensorMgr.unregisterListener(XposedHelpers.getAdditionalInstanceField(thisObject, shakeMgrKey) as ShakeManager)

                } catch (t: Throwable) {
                    FatalErrors.rethrowIfFatal(t)
                    XposedHelpers.log(t)
                }
                return XposedHelpers.throwOrReturn(throwable, result)
            }
        })
    }

    @JvmStatic
    fun FSGesturesHook(lpparam: PackageReadyParam): FeatureInstallResult {
        val loader = lpparam.classLoader
        val base = XposedHelpers.findClassIfExists("com.miui.home.recents.BaseRecentsImpl", loader)
            ?: return FeatureInstallResult.FAILED_PERMANENT
        val read = XposedHelpers.findMethodExactIfExists("com.miui.launcher.utils.MiuiSettingsUtils", loader,
            "getGlobalBoolean", ContentResolver::class.java, String::class.java) ?: return FeatureInstallResult.FAILED_PERMANENT
        val touch = XposedHelpers.findMethodExactIfExists("com.miui.home.recents.GestureStubView", loader,
            "onTouchEvent", MotionEvent::class.java) ?: return FeatureInstallResult.FAILED_PERMANENT
        if (read.returnType != java.lang.Boolean.TYPE || !Modifier.isStatic(read.modifiers) ||
            touch.returnType != java.lang.Boolean.TYPE || Modifier.isStatic(touch.modifiers)) return FeatureInstallResult.FAILED_PERMANENT

        val hooks = horizontalWindowHooks(base, read)
        if (hooks.isEmpty()) return FeatureInstallResult.FAILED_PERMANENT
        val exclusion = horizontalTouchHook { ProcessManager.getForegroundInfo()?.mForegroundPackageName }
        val result = PreparedHookBatch().install(hooks + (touch to exclusion))
        if (result == FeatureInstallResult.INSTALLED) installHomescreenSwipeSnapshot()
        return result
    }

    internal fun horizontalTouchHook(foreground: () -> String?) = object : MethodHook() {
        override fun intercept(chain: XposedInterface.Chain): Any? {
            if (!horizontalGestures || fsgHorizApps.isEmpty()) return chain.proceed()
            val event = chain.getArg(0) as? MotionEvent ?: return chain.proceed()
            if (event.actionMasked == MotionEvent.ACTION_DOWN &&
                ModuleHelper.guarded(false) { foreground()?.let(::isFsgHorizApp) == true }) return false
            return chain.proceed()
        }
    }

    internal fun horizontalWindowHooks(base: Class<*>, read: Method): List<Pair<Method, MethodHook>> {
        val callers = resolveForceFsgNavBarCallerMethods(base)
        if (callers.isEmpty()) return emptyList()
        val setup = XposedHelpers.findMethodExactIfExists(base, "addFsgGestureWindow") ?: return emptyList()
        val clear = XposedHelpers.findMethodExactIfExists(base, "clearBackStubWindow") ?: return emptyList()
        val show = XposedHelpers.findMethodExactIfExists(base, "showBackStubWindow") ?: return emptyList()
        val hasBar = XposedHelpers.findFieldIfExists(base, "mHasNavigationBar") ?: return emptyList()
        val gestures = XposedHelpers.findFieldIfExists(base, "mIsFsgNavBar") ?: return emptyList()
        val secondary = XposedHelpers.findFieldIfExists(base, "mIsInAnotherPro") ?: return emptyList()
        val home = XposedHelpers.findFieldIfExists(base, "mIsUseMiuiHomeAsDefaultHome") ?: return emptyList()
        if (listOf(setup, clear, show).any { it.returnType != Void.TYPE || Modifier.isStatic(it.modifiers) } ||
            listOf(hasBar, gestures, secondary, home).any { it.type != java.lang.Boolean.TYPE }) return emptyList()

        fun buttonMode(owner: Any) = hasBar.getBoolean(owner) && !gestures.getBoolean(owner) &&
            !secondary.getBoolean(owner) && home.getBoolean(owner)

        fun showSides(owner: Any) = ModuleHelper.guarded(false) {
            if (!buttonMode(owner)) return@guarded false
            show.invoke(owner)
            true
        }

        val scope = ForceFsgNavBarCallerScope()
        val hooks = ArrayList<Pair<Method, MethodHook>>(callers.size + 3)
        for (method in callers) {
            val update = method.name == "updateFsgWindowState"
            hooks.add(method to object : MethodHook() {
                override fun intercept(chain: XposedInterface.Chain): Any? {
                    if (!horizontalGestures) return chain.proceed()
                    val owner = chain.thisObject ?: return chain.proceed()
                    if (!update && !buttonMode(owner)) return chain.proceed()
                    return scope.call(if (update) owner else null) { chain.proceed() }
                }
            })
        }
        hooks.add(read to object : MethodHook() {
            override fun intercept(chain: XposedInterface.Chain): Any? {
                val result = chain.proceed()
                return if (result == false && horizontalGestures && chain.getArg(1) == "force_fsg_nav_bar" &&
                    scope.isActive()) true else result
            }
        })
        // In button mode let the launcher remove its bottom window on GESTURE_EXECUTOR.
        // Keep only the side windows, and only for the matching synchronous update.
        hooks.add(clear to object : MethodHook() {
            override fun intercept(chain: XposedInterface.Chain): Any? {
                val owner = chain.thisObject ?: return chain.proceed()
                if (horizontalGestures && scope.updating(owner) && showSides(owner)) return null
                return chain.proceed()
            }
        })
        hooks.add(setup to object : MethodHook() {
            override fun intercept(chain: XposedInterface.Chain): Any? {
                val result = chain.proceed()
                val owner = chain.thisObject ?: return result
                // Preferences arrive off-thread. Never hold the launcher or revive a replaced owner.
                val ref = WeakReference(owner)
                syncHorizontalWindows = object : Runnable {
                    override fun run() {
                        if (syncHorizontalWindows !== this) return
                        val current = ref.get() ?: return
                        ModuleHelper.guarded {
                            if (buttonMode(current)) (if (horizontalGestures) show else clear).invoke(current)
                        }
                    }
                }
                if (horizontalGestures) showSides(owner)
                return result
            }
        })
        return hooks
    }

    internal class DoubleTapController(context: Context) {
        private val MAX_DURATION = 500L
        private var mActionDownRawX: Float = 0f
        private var mActionDownRawY: Float = 0f
        private var mClickCount: Int = 0
        private var mFirstClickRawX: Float = 0f
        private var mFirstClickRawY: Float = 0f
        private var mLastClickTime: Long = 0L
        private val mTouchSlop: Int = ViewConfiguration.get(context).scaledTouchSlop * 2
        private var tapInProgress = false

        fun isDoubleTapEvent(motionEvent: MotionEvent): Boolean {
            val action = motionEvent.actionMasked
            if (action == MotionEvent.ACTION_DOWN) {
                mActionDownRawX = motionEvent.rawX
                mActionDownRawY = motionEvent.rawY
                tapInProgress = true
                return false
            }
            if (action == MotionEvent.ACTION_CANCEL || action == MotionEvent.ACTION_POINTER_DOWN ||
                (action == MotionEvent.ACTION_MOVE &&
                    (Math.abs(motionEvent.rawX - mActionDownRawX) > mTouchSlop ||
                        Math.abs(motionEvent.rawY - mActionDownRawY) > mTouchSlop))
            ) {
                tapInProgress = false
                mClickCount = 0
            }
            if (action != MotionEvent.ACTION_UP) return false
            val validTap = tapInProgress && motionEvent.pointerCount == 1 &&
                motionEvent.eventTime - motionEvent.downTime < ViewConfiguration.getLongPressTimeout()
            tapInProgress = false
            if (!validTap) {
                mClickCount = 0
                return false
            }
            val rawX = motionEvent.rawX
            val rawY = motionEvent.rawY
            if (Math.abs(rawX - mActionDownRawX) <= mTouchSlop && Math.abs(rawY - mActionDownRawY) <= mTouchSlop) {
                if (motionEvent.eventTime - mLastClickTime > MAX_DURATION ||
                    Math.abs(rawY - mFirstClickRawY) > mTouchSlop || Math.abs(rawX - mFirstClickRawX) > mTouchSlop
                ) {
                    mClickCount = 0
                }
                mClickCount++
                if (mClickCount == 1) {
                    mFirstClickRawX = rawX
                    mFirstClickRawY = rawY
                    mLastClickTime = motionEvent.eventTime
                    return false
                }
                mClickCount = 0
                return true
            }
            mClickCount = 0
            return false
        }
    }

    @JvmStatic
    fun LauncherDoubleTapHook(lpparam: PackageReadyParam) {
        val workspaceClass = "com.miui.home.launcher.Workspace"
        val detectorTag = ResourceHooks.getFakeResId("workspace_double_tap")
        val screenIndexField = if (lpparam.packageName == "com.miui.home") "mCurrentScreenIndex" else "mCurrentScreen"

        ModuleHelper.findAndHookConstructor(workspaceClass, lpparam.classLoader,
            Context::class.java, AttributeSet::class.java, Int::class.javaPrimitiveType!!,
            object : MethodHook() {
                override fun intercept(chain: XposedInterface.Chain): Any? {
                    val result = chain.proceed()
                    ModuleHelper.guarded {
                        val workspace = chain.thisObject as View
                        workspace.setTag(detectorTag, DoubleTapController(workspace.context))
                    }
                    return result
                }
            })

        ModuleHelper.findAndHookMethod(workspaceClass, lpparam.classLoader, "dispatchTouchEvent",
            MotionEvent::class.java, object : MethodHook() {
                override fun intercept(chain: XposedInterface.Chain): Any? {
                    val workspace = chain.thisObject as View
                    val detector = workspace.getTag(detectorTag) as? DoubleTapController
                    if (detector != null && detector.isDoubleTapEvent(chain.getArg(0) as MotionEvent)) {
                        ModuleHelper.guarded {
                            val index = XposedHelpers.getIntField(workspace, screenIndexField)
                            val cell = XposedHelpers.callMethod(workspace, "getCellLayout", index) ?: return@guarded
                            if (XposedHelpers.callMethod(cell, "lastDownOnOccupiedCell") == true) return@guarded
                            if (XposedHelpers.callMethod(workspace, "isInNormalEditingMode") == true) return@guarded
                            GlobalActions.handleAction(workspace.context, "launcher_doubletap")
                        }
                    }
                    return chain.proceed()
                }
            })
    }

    @JvmStatic
    fun AssistGestureActionHook(lpparam: PackageReadyParam) {
        ModuleHelper.findAndHookMethod("com.android.systemui.shared.recents.system.AssistManager", lpparam.classLoader, "isSupportGoogleAssist", Int::class.javaPrimitiveType!!, HookerClassHelper.returnConstant(true))
        val FsGestureHelper = XposedHelpers.findClassIfExists("com.miui.home.recents.FsGestureAssistHelper", lpparam.classLoader)
        ModuleHelper.findAndHookMethod(FsGestureHelper!!, "canTriggerAssistantAction", Float::class.javaPrimitiveType!!, Float::class.javaPrimitiveType!!, Int::class.javaPrimitiveType!!, object : MethodHook() {
            override fun intercept(chain: XposedInterface.Chain): Any? {
                var skipped = false
                var result: Any? = null
                var throwable: Throwable? = null
                val thisObject = chain.getThisObject()
                try {

                    val isDisabled = XposedHelpers.callStaticMethod(FsGestureHelper, "isAssistantGestureDisabled", chain.getArg(2)) as Boolean
                    if (!isDisabled) {
                        val mAssistantWidth = XposedHelpers.getIntField(thisObject, "mAssistantWidth")
                        val f = chain.getArg(0) as Float
                        val f2 = chain.getArg(1) as Float
                        if (f < mAssistantWidth || f > f2 - mAssistantWidth) {
                            skipped = true
                            result = true
                            throwable = null
                            return XposedHelpers.throwOrReturn(throwable, result)
                        }
                    }
                    skipped = true
                    result = false
                    throwable = null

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

        val inDirection = intArrayOf(0)

        ModuleHelper.findAndHookMethod(FsGestureHelper, "handleTouchEvent", MotionEvent::class.java, View::class.java, object : MethodHook() {
            override fun intercept(chain: XposedInterface.Chain): Any? {
                var result: Any? = null
                var throwable: Throwable? = null
                try {
                    result = chain.proceed()
                } catch (t: Throwable) {
                    FatalErrors.rethrowIfFatal(t)
                    throwable = t
                    result = null
                }
                try {
                    val thisObject = chain.getThisObject()

                    val motionEvent = chain.getArg(0) as MotionEvent
                    if (motionEvent.action == 0) {
                        val mDownX = XposedHelpers.getFloatField(thisObject, "mDownX")
                        val mAssistantWidth = XposedHelpers.getIntField(thisObject, "mAssistantWidth")
                        inDirection[0] = if (mDownX < mAssistantWidth) 0 else 1
                    }

                } catch (t: Throwable) {
                    FatalErrors.rethrowIfFatal(t)
                    XposedHelpers.log(t)
                }
                return XposedHelpers.throwOrReturn(throwable, result)
            }
        })

        ModuleHelper.findAndHookMethod("com.miui.home.recents.SystemUiProxyWrapper", lpparam.classLoader, "startAssistant", Bundle::class.java, object : MethodHook() {
            override fun intercept(chain: XposedInterface.Chain): Any? {
                var result: Any? = null
                var throwable: Throwable? = null
                try {

                    val bundle = chain.getArg(0) as Bundle
                    bundle.putInt("inDirection", inDirection[0])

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

    @JvmStatic
    fun SwipeAndStopActionHook(lpparam: PackageReadyParam): FeatureInstallResult {
        val loader = lpparam.classLoader
        val stub = XposedHelpers.findClassIfExists("com.miui.home.recents.GestureStubView", loader)
            ?: return FeatureInstallResult.FAILED_PERMANENT
        val callback = XposedHelpers.findClassIfExists("com.miui.home.recents.GestureStubView\$3", loader)
            ?: return FeatureInstallResult.FAILED_PERMANENT
        val entries = swipeStopHooks(stub, callback) { context, direction ->
            val bundle = Bundle().apply { putInt("inDirection", direction) }
            GlobalActions.handleAction(context, "controls_fsg_swipeandstop", false, bundle)
        }
        val result = PreparedHookBatch().install(entries)
        if (result == FeatureInstallResult.INSTALLED) installHomescreenSwipeSnapshot()
        return result
    }

    internal fun swipeStopHooks(stub: Class<*>, callback: Class<*>, perform: (Context, Int) -> Unit): List<Pair<Method, MethodHook>> {
        val outer = XposedHelpers.findFieldIfExists(callback, "this\$0") ?: return emptyList()
        val arrow = XposedHelpers.findFieldIfExists(stub, "mGestureBackArrowView") ?: return emptyList()
        val state = XposedHelpers.findFieldIfExists(arrow.type, "mReadyState") ?: return emptyList()
        val states = state.type.enumConstants ?: return emptyList()
        val back = states.singleOrNull { (it as Enum<*>).name == "READY_STATE_BACK" } ?: return emptyList()
        val recent = states.singleOrNull { (it as Enum<*>).name == "READY_STATE_RECENT" } ?: return emptyList()
        val scale = XposedHelpers.findFieldIfExists(arrow.type, "mScale") ?: return emptyList()
        val position = XposedHelpers.findFieldIfExists(stub, "mGestureStubPos") ?: return emptyList()
        val keyguard = XposedHelpers.findFieldIfExists(stub, "mKeyguardManager") ?: return emptyList()
        val resolver = XposedHelpers.findFieldIfExists(stub, "mContentResolver") ?: return emptyList()
        val speed = XposedHelpers.findMethodExactIfExists(stub, "isInSpeedLimit", Integer.TYPE) ?: return emptyList()
        val supported = XposedHelpers.findMethodExactIfExists(stub, "supportNextTask",
            KeyguardManager::class.java, ContentResolver::class.java) ?: return emptyList()
        val changeScale = XposedHelpers.findMethodExactIfExists(arrow.type, "changeScale",
            java.lang.Float.TYPE, java.lang.Float.TYPE, Integer.TYPE, java.lang.Boolean.TYPE) ?: return emptyList()
        val ready = XposedHelpers.findMethodExactIfExists(arrow.type, "setReadyFinish", state.type) ?: return emptyList()
        val disabled = XposedHelpers.findMethodExactIfExists(stub, "isDisableQuickSwitch") ?: return emptyList()
        val stop = XposedHelpers.findMethodExactIfExists(callback, "onSwipeStop",
            java.lang.Boolean.TYPE, java.lang.Float.TYPE, java.lang.Boolean.TYPE) ?: return emptyList()
        if (outer.type != stub || !View::class.java.isAssignableFrom(stub) || !View::class.java.isAssignableFrom(arrow.type) ||
            position.type != Integer.TYPE || scale.type != java.lang.Float.TYPE || !Modifier.isStatic(supported.modifiers) ||
            keyguard.type != KeyguardManager::class.java || resolver.type != ContentResolver::class.java ||
            listOf(speed, disabled, ready, stop, changeScale).any { Modifier.isStatic(it.modifiers) } ||
            changeScale.returnType != Void.TYPE || supported.returnType != java.lang.Boolean.TYPE || speed.returnType != java.lang.Boolean.TYPE ||
            disabled.returnType != java.lang.Boolean.TYPE || ready.returnType != Void.TYPE || stop.returnType != Void.TYPE
        ) return emptyList()

        // Leave disableQuickSwitch(boolean) alone: the host keeps its actual preference while overridden.
        val quickSwitch = object : MethodHook() {
            override fun intercept(chain: XposedInterface.Chain): Any? =
                if (swipeStopCustom) false else chain.proceed()
        }
        val feedback = object : MethodHook() {
            override fun intercept(chain: XposedInterface.Chain): Any? {
                if (swipeStopCustom && chain.getArg(0) === recent) ModuleHelper.guarded {
                    val view = chain.thisObject as View
                    if (state.get(view) === back) {
                        // Preapply just this transition. Native code still owns icon loading and the reverse animation.
                        changeScale.invoke(view, scale.getFloat(view), 1.17f, 200, false)
                        state.set(view, recent)
                        if (!isSwipeAndStopVibrateDisabled()) HookUtils.performStrongVibration(view.context, true)
                    }
                }
                return chain.proceed()
            }
        }
        val finish = object : MethodHook() {
            override fun intercept(chain: XposedInterface.Chain): Any? {
                if (!swipeStopCustom || chain.getArg(0) != true) return chain.proceed()
                val view = outer.get(chain.thisObject) as? View ?: return chain.proceed()
                val direction = position.getInt(view)
                val indicator = arrow.get(view) ?: return chain.proceed()
                if (direction !in 0..1 || state.get(indicator) !== recent) return chain.proceed()
                // The ROM downgrades a fast release to BACK or NONE before evaluating the setup/lock gate.
                val eligible = ModuleHelper.guarded(false) {
                    speed.invoke(view, 20) == true &&
                        supported.invoke(null, keyguard.get(view), resolver.get(view)) == true
                }
                if (!eligible) return chain.proceed()

                // All three A14 launchers return null from getNextTask and vibrate for 100 ms on failure.
                // The cancel path finishes the same arrow animation and cancels back exactly once.
                val result = chain.proceed(arrayOf(false, chain.getArg(1), chain.getArg(2)))
                if (swipeStopCustom) ModuleHelper.guarded { perform(view.context, direction) }
                return result
            }
        }
        return listOf(disabled to quickSwitch, ready to feedback, stop to finish)
    }

    @JvmStatic
    fun LauncherPinchHook(lpparam: PackageReadyParam): FeatureInstallResult {
        val workspace = XposedHelpers.findClassIfExists("com.miui.home.launcher.Workspace", lpparam.classLoader)
            ?: return FeatureInstallResult.FAILED_PERMANENT
        val entries = pinchHooks(workspace) { GlobalActions.handleAction(it, "launcher_pinch") }
        val result = PreparedHookBatch().install(entries)
        if (result == FeatureInstallResult.INSTALLED) installHomescreenSwipeSnapshot()
        return result
    }

    internal fun pinchHooks(workspace: Class<*>, perform: (Context) -> Boolean): List<Pair<Method, MethodHook>> {
        if (!View::class.java.isAssignableFrom(workspace)) return emptyList()
        val progress = XposedHelpers.findMethodExactIfExists(workspace, "onPinching", java.lang.Float.TYPE) ?: return emptyList()
        val end = XposedHelpers.findMethodExactIfExists(workspace, "onPinchingEnd", java.lang.Float.TYPE) ?: return emptyList()
        val enter = XposedHelpers.findMethodExactIfExists(workspace, "enterNormalEditingByGesture") ?: return emptyList()
        val ratio = XposedHelpers.findMethodExactIfExists(workspace, "getScreenScaleRatio") ?: return emptyList()
        val reset = XposedHelpers.findMethodExactIfExists(workspace, "resetCellScreenScale", java.lang.Float.TYPE) ?: return emptyList()
        val state = XposedHelpers.findFieldIfExists(workspace, "mState") ?: return emptyList()
        val states = state.type.enumConstants ?: return emptyList()
        val follow = states.singleOrNull { (it as Enum<*>).name == "FOLLOW" } ?: return emptyList()
        val ready = states.singleOrNull { (it as Enum<*>).name == "READY_TO_EDIT" } ?: return emptyList()
        val launcher = XposedHelpers.findFieldIfExists(workspace, "mLauncher") ?: return emptyList()
        val restore = XposedHelpers.findMethodExactIfExists(launcher.type, "changeEditingEntryViewToHotseats") ?: return emptyList()
        if (progress.returnType != java.lang.Boolean.TYPE || Modifier.isStatic(progress.modifiers) ||
            ratio.returnType != java.lang.Float.TYPE || !Modifier.isStatic(ratio.modifiers) ||
            listOf(end, enter, reset, restore).any { it.returnType != Void.TYPE || Modifier.isStatic(it.modifiers) }
        ) return emptyList()

        val move = object : MethodHook() {
            override fun intercept(chain: XposedInterface.Chain): Any? {
                // getDampingScale(p) = 1 - (1 - ratio) * p. Avoid two reflective calls per sample.
                if (shouldBlockPinchScale() && (chain.getArg(0) as Float) >= 1f) return false
                return chain.proceed()
            }
        }
        // Let Workspace decide split mode, edit eligibility and the final threshold. SuperDraglayer
        // also enters editing directly and must never trigger a pinch action.
        val finishing = ThreadLocal<View>()
        val finish = object : MethodHook() {
            override fun intercept(chain: XposedInterface.Chain): Any? {
                if (!shouldBlockPinchScale()) return chain.proceed()
                val previous = finishing.get()
                finishing.set(chain.thisObject as View)
                return try {
                    chain.proceed()
                } finally {
                    if (previous == null) finishing.remove() else finishing.set(previous)
                }
            }
        }
        val edit = object : MethodHook() {
            override fun intercept(chain: XposedInterface.Chain): Any? {
                if (!shouldBlockPinchScale()) return chain.proceed()
                val view = finishing.get() ?: return chain.proceed()
                if (view !== chain.thisObject) return chain.proceed()
                finishing.remove()
                val scale = ModuleHelper.guarded(0f) { ratio.invoke(null) as Float }
                if (!(scale > 0f && scale < 1f) || !ModuleHelper.guarded(false) { perform(view.context) }) return chain.proceed()

                // ScreenView already finished the gesture. Workspace just applied the edit ratio,
                // which is the spring's starting scale, not the pointer progress.
                ModuleHelper.guarded {
                    val wasReady = state.get(view) === ready
                    state.set(view, follow)
                    if (wasReady) restore.invoke(launcher.get(view))
                }
                ModuleHelper.guarded { reset.invoke(view, scale) }
                return null
            }
        }
        return listOf(progress to move, end to finish, enter to edit)
    }
}
