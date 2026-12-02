package tv.withaibuild.customiuizer.mods.statusicons

import android.animation.ArgbEvaluator
import android.graphics.Canvas
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.TextView
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModuleInterface.PackageReadyParam
import java.lang.reflect.Modifier
import java.util.WeakHashMap
import tv.withaibuild.customiuizer.MainModule
import tv.withaibuild.customiuizer.mods.utils.FeatureInstallResult
import tv.withaibuild.customiuizer.mods.utils.CleanupActions
import tv.withaibuild.customiuizer.mods.utils.HookerClassHelper.MethodHook
import tv.withaibuild.customiuizer.mods.utils.PreparedHookBatch
import tv.withaibuild.customiuizer.mods.utils.XposedHelpers
import tv.withaibuild.customiuizer.mods.utils.ModuleHelper

/** Only the native battery ImageView's ink. Native slots, percent text, state,
 * accessibility, hiding and invalidation stay owned by SystemUI. */
internal object IosBatteryHooks {
    private const val OWNER = "a14.status.battery.ink"

    fun install(param: PackageReadyParam): FeatureInstallResult {
        if (param.packageName != "com.android.systemui") return FeatureInstallResult.FAILED_PERMANENT
        val owner = Class.forName("com.android.systemui.statusbar.views.MiuiBatteryMeterIconView", false, param.classLoader)
        require(android.widget.ImageView::class.java.isAssignableFrom(owner))
        fun field(name: String, type: Class<*>) = XposedHelpers.findField(owner, name).apply {
            require(this.type == type && !Modifier.isStatic(modifiers)); isAccessible = true
        }
        val integer = Int::class.javaPrimitiveType!!; val boolean = Boolean::class.javaPrimitiveType!!
        val digitOwner = XposedHelpers.findClassIfExists("com.android.systemui.statusbar.views.MiuiBatteryMeterView", param.classLoader)
        val digitField = digitOwner?.let { XposedHelpers.findFieldIfExists(it, "mBatteryTextDigitView") }
            ?.takeIf { TextView::class.java.isAssignableFrom(it.type) }
        val internalBolt = digitOwner?.let { XposedHelpers.findFieldIfExists(it, "mBatteryChargingInView") }
        val externalBolt = digitOwner?.let { XposedHelpers.findFieldIfExists(it, "mBatteryChargingView") }
        val evaluator = ArgbEvaluator()
        var palette = IosBatteryPalette.read(MainModule.mPrefs)
        val instances = WeakHashMap<View, IosBatteryInk>()
        val leftSpacing = MainModule.mPrefs.getInt("system_statusbar_ios_battery_leftmargin", 4)
        val rightSpacing = MainModule.mPrefs.getInt("system_statusbar_ios_battery_rightmargin", 2)
        val level = field("mLevel", integer); val style = field("mBatteryStyle", integer)
        val legacy = field("mUseLegacyDrawable", boolean); val performance = field("mPerformanceMode", boolean)
        val quick = field("mQuickCharging", boolean); val charging = field("mCharging", boolean)
        val saver = field("mPowerSave", boolean); val low = field("mLow", boolean)
        val useTint = field("mUseTint", boolean); val tint = field("mTintColor", integer)
        val light = field("mLightColor", integer); val dark = field("mDarkColor", integer)
        val intensity = field("mDarkIntensity", Float::class.javaPrimitiveType!!)
        val areas = field("mTintAreas", java.util.ArrayList::class.java)
        val dispatcher = Class.forName("com.android.systemui.plugins.DarkIconDispatcher", false, owner.classLoader)
        val getTint = dispatcher.getDeclaredMethod("getTint", java.util.ArrayList::class.java, View::class.java, integer)
        val inAreas = dispatcher.getDeclaredMethod("isInAreas", java.util.ArrayList::class.java, View::class.java)
        require(Modifier.isStatic(getTint.modifiers) && getTint.returnType == integer &&
            Modifier.isStatic(inAreas.modifiers) && inAreas.returnType == boolean)
        val draw = owner.getDeclaredMethod("onDraw", Canvas::class.java)
        val update = owner.getDeclaredMethod("onDarkChangeInternal")
        require(listOf(draw, update).all { !Modifier.isStatic(it.modifiers) && it.returnType == Void.TYPE })
        val spacingReady = (leftSpacing != 0 || rightSpacing != 0) &&
            StatusIconSpacing.install(param.classLoader).isActive
        fun sync(view: View, ink: IosBatteryInk) {
            ink.active = false
            val nativeStyle = style.getInt(view)
            // Style 0 is icon only, 1 has an inline number, 3 has the native external percentage.
            val slot = StatusIconSpacing.slot(view, "com.android.systemui.statusbar.views.MiuiBatteryMeterView")
            val meter = slot.takeIf { digitOwner?.isInstance(it) == true }
            val number = if (nativeStyle == 1 && meter != null) digitField?.get(meter) as? TextView else null
            val isCharging = charging.getBoolean(view)
            val insideCharge = meter?.let { internalBolt?.get(it) as? View }
            val outsideCharge = meter?.let { externalBolt?.get(it) as? View }
            val overlay = if (nativeStyle == 1) outsideCharge else insideCharge
            val nativeLevel = level.getInt(view)
            val admitted = !legacy.getBoolean(view) && !performance.getBoolean(view) &&
                (nativeStyle == 0 || nativeStyle == 3 || nativeStyle == 1 && number != null) && nativeLevel in 0..100
            if (!admitted) {
                ink.children.release(nativeStyle, isCharging, legacy.getBoolean(view))
                StatusIconSpacing.restore(slot)
                return
            }
            val regions = areas.get(view)
            val base = if (useTint.getBoolean(view)) getTint.invoke(null, regions, view, tint.getInt(view)) as Int
                else if (inAreas.invoke(null, regions, view) == true)
                    evaluator.evaluate(intensity.getFloat(view).coerceIn(0f, 1f), light.getInt(view), dark.getInt(view)) as Int
                else light.getInt(view)
            val state = IosBatteryState.resolve(nativeLevel, saver.getBoolean(view), low.getBoolean(view),
                isCharging, quick.getBoolean(view))
            // Keep the Android charging mark when this ROM has no verified native child to replace.
            val drawBolt = isCharging && overlay != null
            ink.update(nativeLevel, base, state, palette, number != null, drawBolt, view.layoutDirection == View.LAYOUT_DIRECTION_RTL)
            ink.children.number(number)
            ink.children.charging(if (drawBolt) overlay else null, nativeStyle)
            ink.active = true
            StatusIconSpacing.update(slot, if (spacingReady) leftSpacing else 0, if (spacingReady) rightSpacing else 0)
        }
        fun clear(view: View, ink: IosBatteryInk?, failure: Throwable? = null) {
            val cleanup = CleanupActions(failure)
            cleanup.run { ink?.let { it.active = false; it.children.release(style.getInt(view), charging.getBoolean(view), legacy.getBoolean(view)) } }
            cleanup.run { StatusIconSpacing.restore(StatusIconSpacing.slot(view,
                "com.android.systemui.statusbar.views.MiuiBatteryMeterView")) }
            cleanup.finish()
        }
        fun ink(view: View): IosBatteryInk {
            (XposedHelpers.getAdditionalInstanceField(view, OWNER) as? IosBatteryInk)?.let { return it }
            val created = IosBatteryInk()
            try {
                sync(view, created)
                XposedHelpers.setAdditionalInstanceField(view, OWNER, created)
                instances[view] = created
                return created
            } catch (error: Throwable) {
                // First sync can fail after installing the native child visibility or
                // slot spacing, before this ink has been published on its View.
                clear(view, created, error)
                throw error
            }
        }
        val result = PreparedHookBatch().install(listOf(
            update to object : MethodHook() {
                override fun intercept(chain: XposedInterface.Chain): Any? {
                    val result = chain.proceed()
                    try {
                        val view = chain.thisObject as View
                        if (view.javaClass == owner) {
                            val existing = XposedHelpers.getAdditionalInstanceField(view, OWNER) as? IosBatteryInk
                            if (existing != null) sync(view, existing) else ink(view)
                        }
                    } catch (error: Throwable) {
                        val view = chain.thisObject as View
                        try { clear(view, XposedHelpers.getAdditionalInstanceField(view, OWNER) as? IosBatteryInk, error) }
                        catch (released: Throwable) { XposedHelpers.log(released) }
                    }
                    return result
                }
            },
            draw to object : MethodHook() {
                override fun intercept(chain: XposedInterface.Chain): Any? {
                    val drawn = try {
                        val view = chain.thisObject as View
                        view.javaClass == owner && ink(view).draw(chain.getArg(0) as Canvas, view)
                    } catch (error: Throwable) {
                        val view = chain.thisObject as View
                        try { clear(view, XposedHelpers.getAdditionalInstanceField(view, OWNER) as? IosBatteryInk, error) }
                        catch (released: Throwable) { XposedHelpers.log(released) }
                        false
                    }
                    return if (drawn) null else chain.proceed()
                }
            },
        ))
        if (result.isActive) {
            val main = Handler(Looper.getMainLooper())
            val refresh = Runnable {
                val next = IosBatteryPalette.read(MainModule.mPrefs)
                if (palette != next) {
                    palette = next
                    for ((view, ink) in instances) {
                        try { sync(view, ink) }
                        catch (failure: Throwable) { ModuleHelper.guarded { clear(view, ink, failure) } }
                        view.invalidate()
                    }
                }
            }
            ModuleHelper.observePreferenceChange(object : ModuleHelper.PreferenceObserver {
                override fun onChange(key: String?) {
                    if (key == null || key in IosBatteryPalette.keys) {
                        main.removeCallbacks(refresh)
                        main.post(refresh)
                    }
                }
            }, IosBatteryHooks)
        }
        return result
    }
}
