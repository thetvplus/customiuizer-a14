package tv.withaibuild.customiuizer.mods

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ObjectAnimator
import android.content.Context
import android.content.pm.ApplicationInfo
import android.os.Handler
import android.provider.Settings
import android.view.Display
import android.view.View
import io.github.libxposed.api.XposedInterface
import miui.os.Build
import io.github.libxposed.api.XposedModuleInterface.PackageReadyParam
import io.github.libxposed.api.XposedModuleInterface.SystemServerStartingParam
import tv.withaibuild.customiuizer.MainModule
import tv.withaibuild.customiuizer.mods.utils.FatalErrors
import tv.withaibuild.customiuizer.mods.utils.HookerClassHelper
import tv.withaibuild.customiuizer.mods.utils.HookerClassHelper.MethodHook
import tv.withaibuild.customiuizer.mods.utils.ModuleHelper
import tv.withaibuild.customiuizer.mods.utils.PreparedHookBatch
import tv.withaibuild.customiuizer.mods.utils.XposedHelpers
import tv.withaibuild.customiuizer.utils.HookUtils
import java.lang.ref.WeakReference
import java.lang.reflect.Method
import java.lang.reflect.Modifier

/**
 * Screen, brightness and wallpaper hooks.
 * Screen-off animation timing, the auto-brightness range and its reset on screen
 * off, dim timeout, drawer blur, forced dark mode and wallpaper scale.
 */
object SystemDisplayHooks {

    private const val RESET_ON_OFF = "system_autobrightness_reset_when_screenoff"
    private const val PREF_DISABLE_WINDOW_BLURS = "system_disable_window_blurs"
    private const val DISABLE_WINDOW_BLURS_SETTING = "disable_window_blurs"

    private class DisplaySnapshot(prefs: Map<String, Any>) {
        val forceWindowBlursDisabled = prefs[PREF_DISABLE_WINDOW_BLURS] == true
        val wallpaperScale = (prefs["system_other_wallpaper_scale"] as? Int ?: 6) / 10f
        val screenAnimDurationMs = (prefs["system_screenanim_duration"] as? Int)?.takeIf { it in 1..1500 }?.toLong() ?: 0L
        val dimPercent = (prefs["system_dimtime"] as? Int)?.takeIf { it in 1..99 } ?: 0
        val resetOnScreenOff = prefs[RESET_ON_OFF] == true
        val chargeDurationMs = ((prefs["system_chargeanimtime"] as? Int)?.takeIf { it in 3..19 } ?: 0) * 1000
        val chargeOption = when (val option = prefs["system_nolightuponcharges"]) {
            is Number -> option.toInt()
            is String -> option.toIntOrNull() ?: 1
            else -> 1
        }
    }

    @Volatile private var display = DisplaySnapshot(emptyMap())
    internal val hideChargeAnimation: Boolean get() = display.chargeOption in 2..3

    private object DisplayObserver : ModuleHelper.PreferenceObserver {
        override fun onChange(key: String?) = ModuleHelper.guarded {
            when (key) {
                null, PREF_DISABLE_WINDOW_BLURS, "system_screenanim_duration", "system_dimtime", RESET_ON_OFF,
                "system_nolightuponcharges", "system_chargeanimtime", "system_other_wallpaper_scale" -> refreshDisplaySnapshot()
            }
        }
    }

    internal fun refreshDisplaySnapshot() {
        display = DisplaySnapshot(MainModule.mPrefs.getAll())
    }

    internal fun installDisplaySnapshot() {
        ModuleHelper.observePreferenceChange(DisplayObserver)
        refreshDisplaySnapshot()
    }

    @JvmStatic
    internal fun resolveWindowBlursDisabled(moduleDisabled: Boolean, systemDisabled: Boolean): Boolean =
        moduleDisabled || systemDisabled

    private fun applyWindowBlurPolicy(controller: Any) {
        val context = XposedHelpers.getObjectField(controller, "mContext") as? Context ?: return
        val lock = XposedHelpers.getObjectField(controller, "mLock") ?: return
        synchronized(lock) {
            val systemDisabled = Settings.Global.getInt(
                context.contentResolver,
                DISABLE_WINDOW_BLURS_SETTING,
                0
            ) == 1
            val disabled = resolveWindowBlursDisabled(display.forceWindowBlursDisabled, systemDisabled)
            if (XposedHelpers.getBooleanField(controller, "mBlurDisabledSetting") == disabled) return
            XposedHelpers.setBooleanField(controller, "mBlurDisabledSetting", disabled)
            XposedHelpers.callMethod(controller, "updateBlurEnabled")
        }
    }

    /**
     * Adds a module policy layer to Android 14's existing BlurController.
     *
     * The platform keeps ownership of power-save, thermal, tunnel-mode and developer-setting
     * state. This hook only ORs the module switch into the native disabled state, so turning the
     * module switch off returns control to Android after the preference reaches system_server.
     * Preference changes reuse the project's existing remote-preference channel; no thread,
     * poller or ContentObserver is added.
     */
    @JvmStatic
    fun DisableWindowBlursHook(lpparam: SystemServerStartingParam) {
        installDisplaySnapshot()

        ModuleHelper.findAndHookMethod(
            "com.android.server.wm.BlurController",
            lpparam.classLoader,
            "getBlurDisabledSetting",
            object : MethodHook() {
                override fun after(callback: HookerClassHelper.AfterHookCallback) {
                    val systemDisabled = callback.getResult() as? Boolean ?: return
                    callback.setResult(resolveWindowBlursDisabled(display.forceWindowBlursDisabled, systemDisabled))
                }
            }
        )

        ModuleHelper.hookAllConstructors(
            "com.android.server.wm.BlurController",
            lpparam.classLoader,
            object : MethodHook() {
                override fun after(callback: HookerClassHelper.AfterHookCallback) {
                    val controller = callback.getThisObject() ?: return
                    // The native constructor already reads our hooked setting and updates
                    // blur after initializing power/thermal/tunnel state. Do not initialize twice.
                    val controllerRef = WeakReference(controller)
                    ModuleHelper.observePreferenceChange(object : ModuleHelper.PreferenceObserver {
                        override fun onChange(key: String?) = ModuleHelper.guarded {
                            if (key != null && key != PREF_DISABLE_WINDOW_BLURS) return@guarded
                            refreshDisplaySnapshot()
                            controllerRef.get()?.let(::applyWindowBlurPolicy)
                        }
                    }, controller)
                }
            }
        )
    }

    private const val DISPLAY_CONTROLLER = "com.android.server.display.DisplayPowerController"
    private const val POWER_SERVICE = "com.android.server.power.PowerManagerService"

    private fun Method.instanceReturning(type: Class<*>) = apply {
        require(!Modifier.isStatic(modifiers) && returnType == type) { toString() }
    }

    private fun Method.install(result: Class<*>, hook: MethodHook) {
        checkNotNull(ModuleHelper.hookMethod(instanceReturning(result), hook))
    }

    @JvmStatic
    fun ScreenAnimHook(lpparam: SystemServerStartingParam) {
        installDisplaySnapshot()
        val owner = XposedHelpers.findClass(DISPLAY_CONTROLLER, lpparam.classLoader)
        val animator = owner.instanceField("mColorFadeOffAnimator", ObjectAnimator::class.java)
        owner.getDeclaredMethod("initialize", Integer.TYPE).install(Void.TYPE, object : MethodHook() {
            override fun intercept(chain: XposedInterface.Chain): Any? {
                val result = chain.proceed()
                ModuleHelper.guarded {
                    (animator.get(chain.thisObject) as? ObjectAnimator)?.addListener(ScreenOffDuration())
                }
                return result
            }
        })
    }

    // Owned by the off animator. Both callbacks run on the display thread.
    internal class ScreenOffDuration : AnimatorListenerAdapter() {
        private var original = 0L
        private var applied = 0L

        override fun onAnimationStart(animation: Animator) = ModuleHelper.guarded {
            val ms = display.screenAnimDurationMs
            if (ms == 0L || ms == animation.duration) return@guarded
            original = animation.duration
            animation.duration = ms
            applied = ms
        }

        override fun onAnimationEnd(animation: Animator) = ModuleHelper.guarded {
            val ms = applied
            applied = 0L
            if (ms != 0L && animation.duration == ms) animation.duration = original
        }
    }

    @JvmStatic
    fun NoLightUpOnChargeHook(lpparam: SystemServerStartingParam) {
        installDisplaySnapshot()
        val wake = XposedHelpers.findMethodExact(
            POWER_SERVICE, lpparam.classLoader, "wakePowerGroupLocked",
            "com.android.server.power.PowerGroup", java.lang.Long.TYPE, Integer.TYPE,
            String::class.java, Integer.TYPE, String::class.java, Integer.TYPE
        )
        wake.install(Void.TYPE, chargeWakeHook())
    }

    internal fun chargeWakeHook() = object : MethodHook() {
        override fun intercept(chain: XposedInterface.Chain): Any? {
            if (display.chargeOption == 2) {
                val reason = chain.getArg(2)
                val detail = chain.getArg(3)
                // Plug transitions use WAKE_REASON_PLUGGED_IN. SystemUI uses wakeUp(time, tag).
                if (detail is String && isChargingWake(reason, detail)) return null
            }
            return chain.proceed()
        }
    }

    private fun isChargingWake(reason: Any?, detail: String): Boolean = when (reason) {
        3 -> detail == "android.server.power:POWER" ||
            detail == "android.server.power:PLUGGED" || detail.startsWith("android.server.power:PLUGGED:")
        0 -> detail == "android.server.power:POWER" ||
            detail == "com.android.systemui:RAPID_CHARGE" ||
            detail == "com.android.systemui:WIRELESS_CHARGE" ||
            detail == "com.android.systemui:WIRELESS_RAPID_CHARGE"
        else -> false
    }

    /**
     * Per-thread bounded scope for the drawer blur ratio adjustment.
     *
     * [doFrame] enters the scope with the current modifier percentage and the cached
     * [WeakReference] of the target [BlurUtilsExt]; [applyBlur] only adjusts the ratio when
     * it is called on exactly that target instance.  Nested and cross-thread calls are
     * isolated, and [exit] is always called in a `finally` block so the scope (including the
     * target reference) cannot leak after an exception.
     *
     * The State is reused per-thread: exit only resets fields, it does not remove the
     * ThreadLocal entry.  This keeps steady-state doFrame calls allocation-free.
     */
    internal object DrawerBlurScope {
        internal class State(
            var depth: Int = 0,
            var modifier: Int = 100,
            var targetRef: WeakReference<Any>? = null
        )

        private val scope = ThreadLocal.withInitial { State() }

        internal val current: State
            get() = scope.get()!!

        fun enter(modifierPct: Int, targetRef: WeakReference<Any>?): WeakReference<Any>? {
            val s = current
            val previous = s.targetRef
            if (s.depth == 0) s.modifier = modifierPct
            s.targetRef = targetRef
            s.depth++
            return previous
        }

        fun exit(previous: WeakReference<Any>? = current.targetRef) {
            val s = current
            s.depth--
            if (s.depth <= 0) {
                s.depth = 0
                s.modifier = 100
                s.targetRef = null
            } else {
                s.targetRef = previous
            }
        }

        fun isActive(): Boolean = current.depth > 0
        fun getModifier(): Int = current.modifier
        fun getTargetRef(): WeakReference<Any>? = current.targetRef
    }

    internal const val DRAWER_BLUR_TARGET_KEY = "customiuizer_drawer_blur_target"

    private const val PREF_SYSTEM_DRAWER_BLUR = "system_drawer_blur"

    @Volatile
    private var drawerBlurModifierPct = 100

    private var drawerBlurSnapshotInstalled = false

    internal fun refreshDrawerBlurSnapshot() {
        drawerBlurModifierPct = MainModule.mPrefs.getInt(PREF_SYSTEM_DRAWER_BLUR, 100)
    }

    internal fun onDrawerBlurPreferenceChanged(key: String?) {
        if (key == null || key == PREF_SYSTEM_DRAWER_BLUR) {
            refreshDrawerBlurSnapshot()
        }
    }

    private fun installDrawerBlurSnapshot() {
        if (drawerBlurSnapshotInstalled) return
        drawerBlurSnapshotInstalled = true
        refreshDrawerBlurSnapshot()
        ModuleHelper.observePreferenceChange(object : ModuleHelper.PreferenceObserver {
            override fun onChange(key: String?) = ModuleHelper.guarded {
                onDrawerBlurPreferenceChanged(key)
            }
        })
    }

    internal fun onDoFrame(chain: XposedInterface.Chain): Any? {
        val targetRef = resolveDrawerBlurTargetRef(chain.getThisObject(), frameCallback = true)
        return proceedWithDrawerBlurTarget(chain, targetRef)
    }

    private fun proceedWithDrawerBlurTarget(chain: XposedInterface.Chain, targetRef: WeakReference<Any>?): Any? {
        val previous = DrawerBlurScope.enter(drawerBlurModifierPct, targetRef)
        return try {
            chain.proceed()
        } finally {
            DrawerBlurScope.exit(previous)
        }
    }

    internal fun onApplyBlur(chain: XposedInterface.Chain): Any? {
        val state = DrawerBlurScope.current
        if (state.depth > 0 && state.targetRef?.get() === chain.getThisObject()) {
            val args = XposedHelpers.getArgsArray(chain)
            val ratio = args[1] as Float
            args[1] = ratio * state.modifier / 100f
            return chain.proceed(args)
        }
        return chain.proceed()
    }

    private fun resolveDrawerBlurTargetRef(callback: Any?, frameCallback: Boolean): WeakReference<Any>? {
        if (callback == null) return null

        val cached = XposedHelpers.getAdditionalInstanceField(callback, DRAWER_BLUR_TARGET_KEY) as? WeakReference<*>
        if (cached != null) {
            @Suppress("UNCHECKED_CAST")
            return if (cached.get() != null) cached as WeakReference<Any> else null
        }

        return try {
            val controller = if (frameCallback) XposedHelpers.getSurroundingThis(callback) else callback
            val target = findBlurUtilsExt(controller)
            if (target != null) {
                val ref = WeakReference<Any>(target)
                XposedHelpers.setAdditionalInstanceField(callback, DRAWER_BLUR_TARGET_KEY, ref)
                ref
            } else {
                null
            }
        } catch (t: Throwable) {
            FatalErrors.rethrowIfFatal(t)
            XposedHelpers.log(t)
            null
        }
    }

    private fun findBlurUtilsExt(controller: Any?): Any? {
        if (controller == null) return null

        // Hot path: common field names used by HyperOS SystemUI.
        for (name in arrayOf("mBlurUtilsExt", "blurUtilsExt", "mBlurUtils", "blurUtils", "mBlur", "blur")) {
            try {
                val value = XposedHelpers.getObjectField(controller, name)
                if (value != null && isBlurUtilsExt(value)) return value
            } catch (ignored: Throwable) {
                FatalErrors.unwrapAndRethrowIfFatal(ignored)
            }
        }

        // Cold path: search for a field whose declared type is BlurUtilsExt.
        val controllerClass = controller.javaClass
        for (field in controllerClass.declaredFields) {
            if (field.type.name == "com.android.systemui.statusbar.policy.BlurUtilsExt") {
                try {
                    field.isAccessible = true
                    val value = field.get(controller)
                    if (value != null) return value
                } catch (ignored: Throwable) {
                FatalErrors.unwrapAndRethrowIfFatal(ignored)
            }
            }
        }

        // Final fallback: search assignable subclasses in the whole hierarchy.
        var searchClass: Class<*>? = controllerClass
        while (searchClass != null) {
            for (field in searchClass.declaredFields) {
                val value = try {
                    field.isAccessible = true
                    field.get(controller)
                } catch (ignored: Throwable) {
                    FatalErrors.unwrapAndRethrowIfFatal(ignored)
                    null
                } ?: continue
                if (isBlurUtilsExt(value)) return value
            }
            searchClass = searchClass.superclass
        }
        return null
    }

    private fun isBlurUtilsExt(value: Any): Boolean {
        return value.javaClass.name == "com.android.systemui.statusbar.policy.BlurUtilsExt" ||
            value.javaClass.name.startsWith("com.android.systemui.statusbar.policy.BlurUtils")
    }

    internal fun onControlPanelSetBlurRatio(chain: XposedInterface.Chain): Any? {
        // SystemUI also uses this progress for theme opacity and panel-switch completion.
        val targetRef = resolveDrawerBlurTargetRef(chain.getThisObject(), frameCallback = false)
        return proceedWithDrawerBlurTarget(chain, targetRef)
    }

    @JvmStatic
    fun DrawerBlurRatioHook(lpparam: PackageReadyParam) {
        installDrawerBlurSnapshot()

        ModuleHelper.findAndHookMethod("com.android.systemui.statusbar.NotificationShadeDepthController\$updateBlurCallback\$1", lpparam.classLoader, "doFrame", Long::class.javaPrimitiveType!!, object : MethodHook() {
            override fun intercept(chain: XposedInterface.Chain): Any? {
                return onDoFrame(chain)
            }
        })

        ModuleHelper.findAndHookMethod("com.android.systemui.statusbar.policy.BlurUtilsExt", lpparam.classLoader, "applyBlur", View::class.java, Float::class.javaPrimitiveType!!, Boolean::class.javaPrimitiveType!!, object : MethodHook() {
            override fun intercept(chain: XposedInterface.Chain): Any? {
                return onApplyBlur(chain)
            }
        })

        ModuleHelper.findAndHookMethod("com.android.systemui.controlcenter.phone.ControlPanelWindowManager", lpparam.classLoader, "setBlurRatio", Float::class.javaPrimitiveType!!, Boolean::class.javaPrimitiveType!!, object : MethodHook() {
            override fun intercept(chain: XposedInterface.Chain): Any? {
                return onControlPanelSetBlurRatio(chain)
            }
        })
    }

    @JvmStatic
    fun ChargeAnimationHook(lpparam: PackageReadyParam) {
        installDisplaySnapshot()
        XposedHelpers.findMethodExact(
            "com.miui.charge.container.MiuiChargeAnimationView", lpparam.classLoader, "getAnimationDuration"
        ).install(Integer.TYPE, chargeDurationHook())
    }

    internal fun chargeDurationHook() = object : MethodHook() {
        override fun intercept(chain: XposedInterface.Chain): Any? {
            val result = chain.proceed()
            val ms = display.chargeDurationMs
            return if (ms > 0 && result is Int && result > 0) ms else result
        }
    }

    private const val AUTO_BRIGHTNESS = "system_autobrightness"

    internal class AutoBrightnessRange(
        val enabled: Boolean = false,
        private val min: Float = 0f,
        private val max: Float = 1f,
    ) {
        val hasLimits = min > 0f || max < 1f

        fun constrain(value: Float, low: Float = 0f, high: Float = 1f): Float {
            if (!hasLimits || value !in 0f..1f || low !in 0f..1f || high !in 0f..1f || low >= high) return value
            val span = high - low
            if (min > 0f && value < low + span * min) return low + span * min
            if (max < 1f && value > low + span * max) return low + span * max
            return value
        }
    }

    @Volatile
    internal var brightnessRange = AutoBrightnessRange()
        private set

    internal fun refreshAutoBrightnessRangeSnapshot() {
        val prefs = MainModule.mPrefs.getAll()
        if (prefs[AUTO_BRIGHTNESS] != true) {
            brightnessRange = AutoBrightnessRange()
            return
        }
        val min = if (prefs["system_autobrightness_limitmin"] == true)
            (prefs["system_autobrightness_min"] as? Int ?: 25).coerceIn(0, 100) else null
        val max = if (prefs["system_autobrightness_limitmax"] == true)
            (prefs["system_autobrightness_max"] as? Int ?: 75).coerceIn(0, 100) else null
        // Gamma is a fraction of the controller's own linear range, independent of panel bit depth.
        if (min != null && max != null && min >= max) {
            brightnessRange = AutoBrightnessRange(enabled = true)
            return
        }
        brightnessRange = AutoBrightnessRange(
            enabled = true,
            min = if (min == null) 0f else HookUtils.convertGammaToLinearFloat(min.toFloat(), 100, 0f, 1f),
            max = if (max == null || max == 100) 1f else HookUtils.convertGammaToLinearFloat(max.toFloat(), 100, 0f, 1f)
        )
    }

    internal fun onAutoBrightnessRangePreferenceChanged(key: String?) {
        when (key) {
            null, AUTO_BRIGHTNESS, "system_autobrightness_limitmin", "system_autobrightness_limitmax",
            "system_autobrightness_min", "system_autobrightness_max" -> refreshAutoBrightnessRangeSnapshot()
        }
    }

    private fun Class<*>.instanceField(name: String, type: Class<*>) =
        XposedHelpers.findField(this, name).also { require(it.type == type && !Modifier.isStatic(it.modifiers)) }

    // The controller's no-arg status query delegates with a null event. The separate
    // screen-off sensor supplies a normalized estimate until the light sensor is ready.
    internal class AutoBrightnessHook(controller: Class<*>? = null) : MethodHook() {
        private val policy = controller?.instanceField("mDisplayPolicy", Integer.TYPE)
        private val minimum = controller?.instanceField("mScreenBrightnessRangeMinimum", java.lang.Float.TYPE)
        private val maximum = controller?.instanceField("mScreenBrightnessRangeMaximum", java.lang.Float.TYPE)

        override fun intercept(chain: XposedInterface.Chain): Any? {
            val result = chain.proceed()
            val range = brightnessRange
            if (!range.hasLimits || result !is Float || result !in 0f..1f) return result
            val value = if (policy == null) range.constrain(result) else {
                if (chain.getArg(0) == null) return result
                val owner = chain.thisObject
                ModuleHelper.guarded(result) {
                    if (policy.getInt(owner) == 1) result // POLICY_DOZE
                    else range.constrain(result, minimum!!.getFloat(owner), maximum!!.getFloat(owner))
                }
            }
            return if (value == result) result else value
        }
    }

    internal class AmbientTransitionHook(controller: Class<*>, field: String, private val delay: Long) : MethodHook() {
        private val debounce = controller.instanceField(field, java.lang.Long.TYPE)

        override fun intercept(chain: XposedInterface.Chain): Any? {
            val result = chain.proceed()
            if (!brightnessRange.enabled || result !is Long || result < 0L || result == Long.MAX_VALUE) return result
            // The host returns the start of the uninterrupted lux crossing plus its debounce.
            val native = ModuleHelper.guarded(-1L) { debounce.getLong(chain.thisObject) }
            if (native < 0L || native == delay || native > result || result - native > Long.MAX_VALUE - delay) return result
            return result - native + delay
        }
    }

    internal fun interceptGetDarkModeAppList(chain: XposedInterface.Chain): Any? {
        return withTemporaryStaticBoolean(Build::class.java, "IS_INTERNATIONAL_BUILD", true, chain)
    }

    internal fun withTemporaryStaticBoolean(
        clazz: Class<*>,
        fieldName: String,
        temporaryValue: Boolean,
        chain: XposedInterface.Chain
    ): Any? {
        var result: Any? = null
        var throwable: Throwable? = null

        try {
            XposedHelpers.setStaticBooleanField(clazz, fieldName, temporaryValue)
        } catch (t: Throwable) {
            throwable = t
        }

        if (throwable == null) {
            try {
                result = chain.proceed()
            } catch (t: Throwable) {
                throwable = t
                result = null
            }
        }

        try {
            XposedHelpers.setStaticBooleanField(clazz, fieldName, !temporaryValue)
        } catch (t: Throwable) {
            if (throwable == null) {
                throwable = t
                result = null
            } else {
                throwable.addSuppressed(t)
            }
        }

        return XposedHelpers.throwOrReturn(throwable, result)
    }

    @JvmStatic
    fun AutoBrightnessRangeHook(lpparam: SystemServerStartingParam) {
        val loader = lpparam.classLoader
        val owner = XposedHelpers.findClass("com.android.server.display.AutomaticBrightnessController", loader)
        val event = XposedHelpers.findClass("com.android.server.display.brightness.BrightnessEvent", loader)
        val output = owner.getDeclaredMethod("getAutomaticScreenBrightness", event)
        val brighten = owner.getDeclaredMethod("nextAmbientLightBrighteningTransition", java.lang.Long.TYPE)
        val darken = owner.getDeclaredMethod("nextAmbientLightDarkeningTransition", java.lang.Long.TYPE)
        val sensor = XposedHelpers.findMethodExactIfExists(
            "com.android.server.display.ScreenOffBrightnessSensorController", loader, "getAutomaticScreenBrightness"
        )
        val hooks = buildList {
            add(output.instanceReturning(java.lang.Float.TYPE) to AutoBrightnessHook(owner))
            if (sensor != null) add(sensor.instanceReturning(java.lang.Float.TYPE) to AutoBrightnessHook())
            add(brighten.instanceReturning(java.lang.Long.TYPE) to AmbientTransitionHook(owner, "mBrighteningLightDebounceConfig", 1000L))
            add(darken.instanceReturning(java.lang.Long.TYPE) to AmbientTransitionHook(owner, "mDarkeningLightDebounceConfig", 1200L))
        }
        check(PreparedHookBatch().install(hooks).isActive)
        ModuleHelper.observePreferenceChange(object : ModuleHelper.PreferenceObserver {
            override fun onChange(key: String?) = ModuleHelper.guarded { onAutoBrightnessRangePreferenceChanged(key) }
        })
        refreshAutoBrightnessRangeSnapshot()
    }

    @JvmStatic
    fun AutoBrightnessAfterScreenOffHook(lpparam: SystemServerStartingParam) {
        installDisplaySnapshot()
        val owner = XposedHelpers.findClass(DISPLAY_CONTROLLER, lpparam.classLoader)
        owner.getDeclaredMethod("setScreenState", Integer.TYPE, java.lang.Boolean.TYPE)
            .install(java.lang.Boolean.TYPE, ScreenOffReset(owner))
    }

    internal class ScreenOffReset(controller: Class<*>) : MethodHook() {
        private val reset = XposedHelpers.getStaticIntField(controller, "MSG_RESET_SHORT_MODEL")
        private val automatic = controller.instanceField("mUseAutoBrightness", java.lang.Boolean.TYPE)
        private val power = XposedHelpers.findField(controller, "mPowerState")
        private val screen = power.type.instanceField("mScreenState", Integer.TYPE)
        private val handler = XposedHelpers.findField(controller, "mHandler")

        init {
            require(!Modifier.isStatic(power.modifiers) && !Modifier.isStatic(handler.modifiers))
            require(Handler::class.java.isAssignableFrom(handler.type))
        }

        override fun intercept(chain: XposedInterface.Chain): Any? {
            if (!display.resetOnScreenOff || chain.getArg(0) != Display.STATE_OFF || chain.getArg(1) != false) {
                return chain.proceed()
            }
            val owner = chain.thisObject
            val previous = ModuleHelper.guarded<Any?>(null) {
                if (!automatic.getBoolean(owner)) null
                else power.get(owner)?.takeIf { screen.getInt(it) != Display.STATE_OFF }
            }
            val result = chain.proceed()
            // The host may defer a request. Only a completed transition on the same display owns the reset.
            if (previous != null && display.resetOnScreenOff) ModuleHelper.guarded {
                if (power.get(owner) === previous && screen.getInt(previous) == Display.STATE_OFF) {
                    val target = handler.get(owner) as Handler
                    if (!target.hasMessages(reset)) target.sendEmptyMessage(reset)
                }
            }
            return result
        }
    }

    @JvmStatic
    fun ScreenDimTimeHook(lpparam: SystemServerStartingParam) {
        installDisplaySnapshot()
        XposedHelpers.findMethodExact(POWER_SERVICE, lpparam.classLoader, "getScreenDimDurationLocked", java.lang.Long.TYPE)
            .install(java.lang.Long.TYPE, screenDimDurationHook())
    }

    internal fun screenDimDurationHook() = object : MethodHook() {
        override fun intercept(chain: XposedInterface.Chain): Any? {
            val result = chain.proceed()
            val percent = display.dimPercent
            if (percent == 0 || result !is Long || result < 0L) return result
            val timeout = chain.getArg(0) as? Long ?: return result
            if (timeout <= 0L) return result
            // Ten-minute cap. Bound before multiplying even for an unbounded timeout.
            val cap = 600_000L
            return minOf(cap, timeout.coerceAtMost(cap * 100) * percent / 100)
        }
    }

    @JvmStatic
    fun ForceDarkAllAppsHook(lpparam: SystemServerStartingParam) {
        ModuleHelper.hookAllMethods("com.android.server.ForceDarkAppListProvider", lpparam.classLoader, "fillDarkModeAppSettingsInfo", object : MethodHook() {
            override fun intercept(chain: XposedInterface.Chain): Any? {
                var result: Any?
                var throwable: Throwable? = null
                try {
                    result = chain.proceed()
                } catch (t: Throwable) {
                    FatalErrors.rethrowIfFatal(t)
                    throwable = t
                    result = null
                }
                try {

                    XposedHelpers.callMethod(chain.getArg(0), "setShowInSettings", true)

                } catch (t: Throwable) {
                    FatalErrors.rethrowIfFatal(t)
                    XposedHelpers.log(t)
                }
                return XposedHelpers.throwOrReturn(throwable, result)
            }
        })
        if (!Build.IS_INTERNATIONAL_BUILD) {
            ModuleHelper.findAndHookMethod("com.android.server.ForceDarkAppListManager", lpparam.classLoader, "getDarkModeAppList", Long::class.javaPrimitiveType!!, Int::class.javaPrimitiveType!!, object : MethodHook() {
                override fun intercept(chain: XposedInterface.Chain): Any? = interceptGetDarkModeAppList(chain)
            })
        }
        ModuleHelper.findAndHookMethod("com.android.server.ForceDarkAppListManager", lpparam.classLoader, "shouldShowInSettings", ApplicationInfo::class.java, object : MethodHook() {
            override fun intercept(chain: XposedInterface.Chain): Any? {
                var skipped = false
                var result: Any? = null
                var throwable: Throwable? = null
                try {

                    if (chain.getArg(0) == null) {
                        return XposedHelpers.throwOrReturn(null, false)
                    }
                    val applicationInfo = chain.getArg(0) as ApplicationInfo
                    val flags = applicationInfo.flags
                    val systemApp = (flags and 1) != 0 || (flags and 128) != 0 || applicationInfo.uid < 10000
                    skipped = true; result = !systemApp; throwable = null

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
    }

    @JvmStatic
    fun WallpaperScaleLevelHook(lpparam: SystemServerStartingParam) {
        installDisplaySnapshot()
        ModuleHelper.hookAllConstructors("com.android.server.wm.WallpaperController", lpparam.classLoader, object : MethodHook() {
            override fun intercept(chain: XposedInterface.Chain): Any? {
                var result: Any?
                var throwable: Throwable? = null
                try {
                    result = chain.proceed()
                } catch (t: Throwable) {
                    FatalErrors.rethrowIfFatal(t)
                    throwable = t
                    result = null
                }
                try {
                    val thisObject = chain.thisObject

                    val scale = display.wallpaperScale
                    XposedHelpers.setObjectField(thisObject, "mMaxWallpaperScale", scale)
                    ModuleHelper.observePreferenceChange(object : ModuleHelper.PreferenceObserver {
                        override fun onChange(key: String?) = ModuleHelper.guarded {
                            if (key == "system_other_wallpaper_scale") {
                                refreshDisplaySnapshot()
                                XposedHelpers.setObjectField(thisObject, "mMaxWallpaperScale", display.wallpaperScale)
                            }
                        }
                    }, thisObject)

                } catch (t: Throwable) {
                    FatalErrors.rethrowIfFatal(t)
                    XposedHelpers.log(t)
                }
                return XposedHelpers.throwOrReturn(throwable, result)
            }
        })
    }

}
