package tv.withaibuild.customiuizer.mods

import android.animation.ObjectAnimator
import android.annotation.SuppressLint
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.ColorFilter
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import androidx.core.content.res.ResourcesCompat
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModuleInterface.PackageReadyParam
import java.lang.ref.WeakReference
import miui.process.ProcessManager
import tv.withaibuild.customiuizer.MainModule
import tv.withaibuild.customiuizer.R
import tv.withaibuild.customiuizer.mods.utils.HookerClassHelper
import tv.withaibuild.customiuizer.mods.utils.HookerClassHelper.AfterHookCallback
import tv.withaibuild.customiuizer.mods.utils.HookerClassHelper.BeforeHookCallback
import tv.withaibuild.customiuizer.mods.utils.HookerClassHelper.MethodHook
import tv.withaibuild.customiuizer.mods.volume.IosVolumeStyle
import tv.withaibuild.customiuizer.mods.volume.SideVolumeMaterial
import tv.withaibuild.customiuizer.mods.volume.VolumePercentageFeedback
import tv.withaibuild.customiuizer.mods.island.DynamicIslandStatusBarFade
import tv.withaibuild.customiuizer.mods.utils.FeatureInstallResult
import tv.withaibuild.customiuizer.mods.utils.PreparedHookBatch
import tv.withaibuild.customiuizer.mods.utils.HookDiagnostics
import tv.withaibuild.customiuizer.mods.utils.ModuleHelper
import tv.withaibuild.customiuizer.mods.utils.ResourceHooks
import tv.withaibuild.customiuizer.mods.utils.StepCounterController
import tv.withaibuild.customiuizer.mods.utils.XposedHelpers
import java.util.ArrayList
import java.util.Locale
import java.lang.System
import java.lang.reflect.Field
import java.lang.reflect.Method
import tv.withaibuild.customiuizer.utils.HookUtils
import tv.withaibuild.customiuizer.mods.utils.ControlCenterPluginRuntime
import tv.withaibuild.customiuizer.mods.volumedialogautohide.VolumeDialogAutohideDelayHook
import tv.withaibuild.customiuizer.mods.utils.FatalErrors
import tv.withaibuild.customiuizer.mods.utils.VolumeTimerValues
import tv.withaibuild.customiuizer.mods.utils.gesture.GestureEntry
import tv.withaibuild.customiuizer.mods.utils.gesture.GestureEvent
import tv.withaibuild.customiuizer.mods.utils.gesture.GestureMachine
import tv.withaibuild.customiuizer.mods.utils.gesture.StatusBarGestureDependenciesResolver
import tv.withaibuild.customiuizer.mods.utils.gesture.StatusBarGestureEffectExecutor

/**
 * Control centre, volume dialog and brightness UI hooks.
 * StatusBarGesturesHook lives here rather than with the status bar: the status bar
 * brightness slide and the control centre brightness overlay share the same slider
 * state, so they cannot be separated without inventing shared mutable state.
 */
object SystemUIControlCenterHooks {

    private const val EXTERNAL_PERCENT = 3

    internal fun installBatteryPercent(loader: ClassLoader): FeatureInstallResult {
        val meter = XposedHelpers.findClassIfExists("com.android.systemui.statusbar.views.MiuiBatteryMeterView", loader)
            ?: return FeatureInstallResult.FAILED_PERMANENT
        val callback = meter.getDeclaredMethod("onBatteryStyleChanged", Int::class.javaPrimitiveType)
        if (callback.returnType != Void.TYPE || !View::class.java.isAssignableFrom(meter) ||
            java.lang.reflect.Modifier.isStatic(callback.modifiers)) return FeatureInstallResult.FAILED_PERMANENT

        val hook = ModuleHelper.hookMethod(callback, object : MethodHook() {
            override fun intercept(chain: XposedInterface.Chain): Any? {
                val style = chain.getArg(0) as Int
                val adjusted = controlCenterBatteryStyle(chain.thisObject as View, style)
                return if (adjusted == style) chain.proceed() else chain.proceed(arrayOf(adjusted))
            }
        })
        return if (hook != null) FeatureInstallResult.INSTALLED else FeatureInstallResult.FAILED_PERMANENT
    }

    // Initial style arrives on attach. The closing animation has a separate meter.
    internal fun controlCenterBatteryStyle(meter: View, style: Int): Int {
        if (style !in 0..2) return style
        var parent = meter.parent
        while (parent is View) {
            when (parent.javaClass.name) {
                "com.android.systemui.controlcenter.phone.widget.ControlCenterStatusBarIcon",
                "com.android.systemui.controlcenter.phone.widget.ControlCenterFakeStatusIcons" -> return EXTERNAL_PERCENT
            }
            parent = parent.parent
        }
        return style
    }

    /**
     * Extract the miui.systemui.plugin ClassLoader from a PluginFactory instance.
     * Tolerates field-name changes by falling back to type-based reflection.
     *
     * The [getObjectField] and [callInstanceMethod] parameters are test seams so fatal-error
     * boundaries can be exercised without depending on real SystemUI internals.
     */
    @JvmStatic
    internal fun extractPluginLoader(
        factory: Any?,
        getObjectField: (Any, String) -> Any? = { obj, name -> XposedHelpers.getObjectField(obj, name) },
        callInstanceMethod: (Any, String) -> Any? = { obj, name -> XposedHelpers.callMethod(obj, name) }
    ): ClassLoader? {
        val safeFactory = factory ?: return null
        val clazz = safeFactory.javaClass
        val appInfo = try {
            getObjectField(safeFactory, "mAppInfo") as? ApplicationInfo
        } catch (e: Throwable) {
            FatalErrors.unwrapAndRethrowIfFatal(e)
            try {
                val field = clazz.declaredFields.firstOrNull { it.type == ApplicationInfo::class.java } ?: return null
                field.isAccessible = true
                field.get(safeFactory) as? ApplicationInfo
            } catch (nested: Throwable) {
                FatalErrors.unwrapAndRethrowIfFatal(nested)
                null
            }
        } ?: return null
        if (appInfo.packageName != "miui.systemui.plugin") return null

        val loaderFactory = try {
            getObjectField(safeFactory, "mClassLoaderFactory")
        } catch (e: Throwable) {
            FatalErrors.unwrapAndRethrowIfFatal(e)
            try {
                val field = clazz.declaredFields.firstOrNull { f ->
                    f.name.contains("ClassLoader", ignoreCase = true) && try {
                        f.type.getMethod("get").parameterTypes.isEmpty()
                    } catch (e: NoSuchMethodException) {
                        false
                    }
                } ?: return null
                field.isAccessible = true
                field.get(safeFactory)
            } catch (nested: Throwable) {
                FatalErrors.unwrapAndRethrowIfFatal(nested)
                null
            }
        } ?: return null
        return try {
            val loader = if (loaderFactory is java.util.function.Supplier<*>) loaderFactory.get()
            else callInstanceMethod(loaderFactory, "get")
            loader as? ClassLoader
        } catch (e: Throwable) {
            FatalErrors.unwrapAndRethrowIfFatal(e)
            null
        }
    }

    @JvmStatic
    fun VolumeDialogAutohideDelayHook(classLoader: ClassLoader) {
        VolumeDialogAutohideDelayHook.install(classLoader)
    }

    internal data class VolumeBlurSnapshot(
        val collapsed: Float = 0f,
        val expanded: Float = 0f
    )

    @Volatile
    private var volumeBlurSnapshot = VolumeBlurSnapshot()

    private var volumeBlurObserverRegistered = false

    private val VOLUME_BLUR_COLLAPSED_KEY = "system_volumeblur_collapsed"
    private val VOLUME_BLUR_EXPANDED_KEY = "system_volumeblur_expanded"

    internal fun refreshVolumeBlurSnapshot() {
        val collapsed = MainModule.mPrefs.getInt(VOLUME_BLUR_COLLAPSED_KEY, 0) / 100f
        val expanded = MainModule.mPrefs.getInt(VOLUME_BLUR_EXPANDED_KEY, 0) / 100f
        volumeBlurSnapshot = VolumeBlurSnapshot(collapsed, expanded)
    }

    internal fun onVolumeBlurPreferenceChanged(key: String?) {
        if (key == null) {
            refreshVolumeBlurSnapshot()
        } else if (key == VOLUME_BLUR_COLLAPSED_KEY || key == VOLUME_BLUR_EXPANDED_KEY) {
            refreshVolumeBlurSnapshot()
        }
    }

    internal fun getVolumeBlurSnapshot(): VolumeBlurSnapshot = volumeBlurSnapshot

    private val volumeBlurPreferenceObserver = object : ModuleHelper.PreferenceObserver {
        override fun onChange(key: String?) = ModuleHelper.guarded {
            onVolumeBlurPreferenceChanged(key)
        }
    }

    @JvmStatic
    fun BlurVolumeDialogBackgroundHook(classLoader: ClassLoader) {
        refreshVolumeBlurSnapshot()
        if (!volumeBlurObserverRegistered) {
            volumeBlurObserverRegistered = true
            ModuleHelper.observePreferenceChange(volumeBlurPreferenceObserver)
        }
        ModuleHelper.findAndHookMethod("com.android.systemui.miui.volume.MiuiVolumeDialogImpl", classLoader,
            "updateDialogWindowH", Boolean::class.javaPrimitiveType!!, VolumeBlurWindowHook())
        ModuleHelper.findAndHookMethod("com.android.systemui.miui.volume.MiuiVolumeDialogImpl", classLoader, "showVolumeDialogH", Int::class.javaPrimitiveType!!, object : MethodHook() {
            override fun after(callback: AfterHookCallback) {
                if (callback.getThrowable() != null) return
                val snapshot = volumeBlurSnapshot
                val window = XposedHelpers.getObjectField(callback.getThisObject(), "mWindow") as? Window ?: return
                if (snapshot.collapsed > 0f || snapshot.expanded > 0f ||
                    XposedHelpers.getAdditionalInstanceField(window, VOLUME_BLUR_OWNED_FIELD) == true) {
                    // Re-read native flags and dim amounts on an actual show, including async shows.
                    XposedHelpers.callMethod(callback.getThisObject(), "updateDialogWindowH", false)
                }
            }
        })
    }

    private const val VOLUME_BLUR_OWNED_FIELD = "a14_volume_blur_owned"

    internal class VolumeBlurWindowHook : MethodHook() {
        override fun after(callback: AfterHookCallback) {
            if (callback.getThrowable() != null) return
            val dialog = callback.getThisObject()
            val window = XposedHelpers.getObjectField(dialog, "mWindow") as? Window ?: return
            val expanded = XposedHelpers.getBooleanField(dialog, "mExpanded")
            val snapshot = volumeBlurSnapshot
            val blurRatio = if (expanded && !(callback.getArg(0) as Boolean)) snapshot.expanded else snapshot.collapsed
            if (blurRatio > 0f) {
                window.setDimAmount(0f)
                if (!expanded) window.clearFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
                XposedHelpers.setAdditionalInstanceField(window, VOLUME_BLUR_OWNED_FIELD, true)
                XposedHelpers.callMethod(dialog, "startBlurAnim", 0f, blurRatio, 0)
            } else if (XposedHelpers.getAdditionalInstanceField(window, VOLUME_BLUR_OWNED_FIELD) == true) {
                // The original method has restored dim/focus and expanded blur. It does not clear
                // a collapsed blur that we previously added, so release only that owned effect.
                if (!expanded) {
                    XposedHelpers.callMethod(dialog, "startBlurAnim", 0f, 0f, 0)
                }
                XposedHelpers.removeAdditionalInstanceField(window, VOLUME_BLUR_OWNED_FIELD)
            }
        }
    }

    internal data class VolumeModeButtonColorSnapshot(
        val enabled: Boolean,
        val backgroundColor: Int,
        val iconColor: Int
    ) {
        // The target ROM's selected blends are (ARGB, SRC_OVER), prepared off the update path.
        val backgroundBlendColors = intArrayOf(backgroundColor, 3)
        val iconBlendColors = intArrayOf(iconColor, 3)
        val backgroundColors: ColorStateList? = ColorStateList.valueOf(backgroundColor)
    }

    internal data class VolumeModeButtonVisibilitySnapshot(
        val hideMute: Boolean,
        val hideDnd: Boolean
    )

    @Volatile
    private var volumeModeButtonColorSnapshot: VolumeModeButtonColorSnapshot? = null

    @Volatile
    private var volumeModeButtonVisibilitySnapshot: VolumeModeButtonVisibilitySnapshot? = null
    private var classicVolumeInstalled = false

    private var volumeModeButtonObserverRegistered = false

    private const val VOLUME_MODE_BUTTON_COLORS_ENABLED_KEY =
        "system_volume_mode_button_colors"
    private const val VOLUME_MODE_BUTTON_BACKGROUND_COLOR_KEY =
        "system_volume_mode_button_background_color"
    private const val VOLUME_MODE_BUTTON_ICON_COLOR_KEY =
        "system_volume_mode_button_icon_color"

    private const val VOLUME_MODE_BUTTON_HIDE_MUTE_KEY =
        "system_volume_hide_mute_shortcut"
    private const val VOLUME_MODE_BUTTON_HIDE_DND_KEY =
        "system_volume_hide_dnd_shortcut"

    private const val VOLUME_MODE_BUTTON_ROLE_FIELD = "customiuizer_volumeModeButtonRole"
    private const val VOLUME_MODE_BUTTON_ROOT_FIELD = "customiuizer_volumeModeButtonRoot"
    private const val VOLUME_MODE_BUTTON_VISIBILITY_OWNERSHIP_FIELD =
        "customiuizer_volumeModeButtonVisibilityOwnership"
    private const val VOLUME_MODE_SHARED_VISIBILITY_STATE_FIELD =
        "customiuizer_volumeModeSharedVisibilityState"
    private const val VOLUME_MODE_BUTTON_COLOR_STATE_FIELD =
        "customiuizer_volumeModeButtonColorState"
    private const val VOLUME_MODE_BUTTON_BACKGROUND_OWNER_FIELD =
        "customiuizer_volumeModeButtonBackgroundOwner"
    private const val VOLUME_MODE_BUTTON_ICON_OWNER_FIELD =
        "customiuizer_volumeModeButtonIconOwner"

    internal enum class VolumeModeButtonRole {
        MUTE, DND, UNKNOWN
    }

    internal fun volumeModeButtonRoleFromIsZen(isZen: Boolean?): VolumeModeButtonRole =
        when (isZen) {
            true -> VolumeModeButtonRole.DND
            false -> VolumeModeButtonRole.MUTE
            else -> VolumeModeButtonRole.UNKNOWN
        }

    internal const val NO_VISIBILITY_WRITE = Int.MIN_VALUE

    internal data class VolumeModeButtonVisibilityOwnership(
        var romVisibility: Int,
        var customHidden: Boolean = false
    )

    internal fun reconcileVolumeModeButtonVisibility(
        ownership: VolumeModeButtonVisibilityOwnership,
        shouldHide: Boolean,
        currentVisibility: Int
    ): Int {
        if (!shouldHide) {
            if (ownership.customHidden) {
                if (currentVisibility == View.GONE) {
                    ownership.customHidden = false
                    val target = ownership.romVisibility
                    return if (target != View.GONE) target else NO_VISIBILITY_WRITE
                }
                ownership.romVisibility = currentVisibility
                ownership.customHidden = false
                return NO_VISIBILITY_WRITE
            }
            return NO_VISIBILITY_WRITE
        }

        if (ownership.customHidden) {
            if (currentVisibility == View.GONE) {
                return NO_VISIBILITY_WRITE
            }
            ownership.romVisibility = currentVisibility
            return View.GONE
        }

        if (currentVisibility == View.GONE) {
            ownership.romVisibility = View.GONE
            return NO_VISIBILITY_WRITE
        }

        ownership.romVisibility = currentVisibility
        ownership.customHidden = true
        return View.GONE
    }

    internal class VolumeModeSharedVisibilityState(layout: View) {
        val layoutRef = WeakReference<View>(layout)
        private fun find(name: String): View? {
            val layout = layoutRef.get() ?: return null
            val id = layout.resources.getIdentifier(name, "id", layout.context.packageName)
            return if (id != 0) layout.findViewById(id) else null
        }
        val dividerRef = WeakReference(find("miui_volume_ringer_divider"))
        private val holderRef = WeakReference(find("miui_ringer_state_layout"))
        private val buttonsRef = WeakReference(find("miui_ringer_btn_layout") as? LinearLayout)
        var expanded = false
        private var nativeWidth: Int? = null
        private var nativeHeight: Int? = null
        val layoutOwnership = VolumeModeButtonVisibilityOwnership(romVisibility = layout.visibility)
        val dividerOwnership = VolumeModeButtonVisibilityOwnership(
            romVisibility = dividerRef.get()?.visibility ?: View.VISIBLE
        )

        fun reflow(hideMute: Boolean, hideDnd: Boolean, nativeDimensionsWritten: Boolean = false) {
            val holder = holderRef.get() ?: return
            val buttons = buttonsRef.get() ?: return
            val params = holder.layoutParams ?: return
            // Native state application writes both dimensions, including on rotation/collapse.
            if (nativeDimensionsWritten) {
                nativeWidth = null
                nativeHeight = null
            }
            val shrink = expanded && hideMute != hideDnd
            val shrinkWidth = shrink && buttons.orientation == LinearLayout.HORIZONTAL
            val shrinkHeight = shrink && buttons.orientation == LinearLayout.VERTICAL
            var changed = false
            if (shrinkWidth) {
                if (nativeWidth == null || params.width != ViewGroup.LayoutParams.WRAP_CONTENT) {
                    nativeWidth = params.width
                }
                if (params.width != ViewGroup.LayoutParams.WRAP_CONTENT) {
                    params.width = ViewGroup.LayoutParams.WRAP_CONTENT
                    changed = true
                }
            } else {
                nativeWidth?.let {
                    if (params.width == ViewGroup.LayoutParams.WRAP_CONTENT && params.width != it) {
                        params.width = it
                        changed = true
                    }
                }
                nativeWidth = null
            }
            if (shrinkHeight) {
                if (nativeHeight == null || params.height != ViewGroup.LayoutParams.WRAP_CONTENT) {
                    nativeHeight = params.height
                }
                if (params.height != ViewGroup.LayoutParams.WRAP_CONTENT) {
                    params.height = ViewGroup.LayoutParams.WRAP_CONTENT
                    changed = true
                }
            } else {
                nativeHeight?.let {
                    if (params.height == ViewGroup.LayoutParams.WRAP_CONTENT && params.height != it) {
                        params.height = it
                        changed = true
                    }
                }
                nativeHeight = null
            }
            if (changed) holder.layoutParams = params
        }
    }

    internal fun shouldHideVolumeModeDivider(hideMute: Boolean, hideDnd: Boolean): Boolean =
        hideMute || hideDnd

    internal fun shouldHideVolumeModeContainer(hideMute: Boolean, hideDnd: Boolean): Boolean =
        hideMute && hideDnd

    internal class VolumeModeButtonColorState(helper: Any) {
        val standardViewRef = WeakReference<View>(
            XposedHelpers.getObjectField(helper, "mStandardView") as? View
        )
        val iconRef = WeakReference<ImageView>(
            XposedHelpers.getObjectField(helper, "mIcon") as? ImageView
        )

        var iconFilter: PorterDuffColorFilter? = null
        var lastIconColor: Int = 0
        var isSelected = false
        var snapshot: VolumeModeButtonColorSnapshot? = null
        var backgroundBlended = false
        var iconBlended = false
        var coloredDrawableRef: WeakReference<GradientDrawable>? = null
        var originalBackgroundColors: ColorStateList? = null
        var appliedBackgroundColors: ColorStateList? = null
        var originalIconFilter: ColorFilter? = null
        var iconFilterApplied = false

        fun getOrCreateIconFilter(color: Int): PorterDuffColorFilter {
            val existing = iconFilter
            if (existing != null && lastIconColor == color) return existing
            lastIconColor = color
            return PorterDuffColorFilter(color, PorterDuff.Mode.SRC_IN).also {
                iconFilter = it
            }
        }

        /** Undo only our own writes before the ROM prepares its next state or theme. */
        fun restoreOwnedColors() {
            val drawable = coloredDrawableRef?.get()
            if (drawable != null && drawable.color === appliedBackgroundColors) {
                drawable.color = originalBackgroundColors
            }
            if (drawable == null) coloredDrawableRef = null
            originalBackgroundColors = null
            appliedBackgroundColors = null
            val icon = iconRef.get()
            if (iconFilterApplied && icon != null && icon.colorFilter === iconFilter) {
                icon.colorFilter = originalIconFilter
            }
            iconFilterApplied = false
            originalIconFilter = null
            backgroundBlended = false
            iconBlended = false
        }
    }

    internal fun volumeModeBlendColors(
        snapshot: VolumeModeButtonColorSnapshot,
        selected: Boolean,
        background: Boolean
    ): IntArray? = if (!snapshot.enabled || !selected) null
        else if (background) snapshot.backgroundBlendColors else snapshot.iconBlendColors

    internal fun volumeModeGradientDrawable(
        drawable: Drawable?,
        smoothChildMethod: Method?
    ): GradientDrawable? {
        if (drawable is GradientDrawable) return drawable.mutate() as? GradientDrawable
        if (drawable == null || smoothChildMethod == null ||
            !smoothChildMethod.declaringClass.isInstance(drawable)) return null
        return try {
            (smoothChildMethod.invoke(drawable) as? GradientDrawable)?.mutate() as? GradientDrawable
        } catch (t: Throwable) {
            FatalErrors.unwrapAndRethrowIfFatal(t)
            null
        }
    }

    internal fun refreshVolumeModeButtonColorSnapshot() {
        val enabled = MainModule.mPrefs.getBoolean(VOLUME_MODE_BUTTON_COLORS_ENABLED_KEY, false)
        val backgroundColor = MainModule.mPrefs.getInt(
            VOLUME_MODE_BUTTON_BACKGROUND_COLOR_KEY,
            0xffffffff.toInt()
        )
        val iconColor = MainModule.mPrefs.getInt(
            VOLUME_MODE_BUTTON_ICON_COLOR_KEY,
            0xff277af7.toInt()
        )
        volumeModeButtonColorSnapshot = VolumeModeButtonColorSnapshot(
            enabled = enabled,
            backgroundColor = backgroundColor,
            iconColor = iconColor
        )
    }

    internal fun onVolumeModeButtonColorPreferenceChanged(key: String?) {
        if (key == null ||
            key == VOLUME_MODE_BUTTON_COLORS_ENABLED_KEY ||
            key == VOLUME_MODE_BUTTON_BACKGROUND_COLOR_KEY ||
            key == VOLUME_MODE_BUTTON_ICON_COLOR_KEY
        ) {
            refreshVolumeModeButtonColorSnapshot()
        }
    }

    internal fun getVolumeModeButtonColorSnapshot(): VolumeModeButtonColorSnapshot {
        if (volumeModeButtonColorSnapshot == null) refreshVolumeModeButtonColorSnapshot()
        return volumeModeButtonColorSnapshot!!
    }

    internal fun refreshVolumeModeButtonVisibilitySnapshot() {
        volumeModeButtonVisibilitySnapshot = VolumeModeButtonVisibilitySnapshot(
            hideMute = !classicVolumeInstalled && MainModule.mPrefs.getBoolean(VOLUME_MODE_BUTTON_HIDE_MUTE_KEY, false),
            hideDnd = !classicVolumeInstalled && MainModule.mPrefs.getBoolean(VOLUME_MODE_BUTTON_HIDE_DND_KEY, false)
        )
    }

    internal fun onVolumeModeButtonVisibilityPreferenceChanged(key: String?) {
        if (key == null ||
            key == VOLUME_MODE_BUTTON_HIDE_MUTE_KEY ||
            key == VOLUME_MODE_BUTTON_HIDE_DND_KEY
        ) {
            refreshVolumeModeButtonVisibilitySnapshot()
        }
    }

    internal fun getVolumeModeButtonVisibilitySnapshot(): VolumeModeButtonVisibilitySnapshot {
        if (volumeModeButtonVisibilitySnapshot == null) refreshVolumeModeButtonVisibilitySnapshot()
        return volumeModeButtonVisibilitySnapshot!!
    }

    internal fun installVolumeModeButtonColorSnapshot() {
        refreshVolumeModeButtonColorSnapshot()
        installVolumeModeButtonObserver()
    }

    internal fun installVolumeModeButtonVisibilitySnapshot() {
        refreshVolumeModeButtonVisibilitySnapshot()
        installVolumeModeButtonObserver()
    }

    private val volumeModeButtonPreferenceObserver = object : ModuleHelper.PreferenceObserver {
        override fun onChange(key: String?) = ModuleHelper.guarded {
            onVolumeModeButtonColorPreferenceChanged(key)
            onVolumeModeButtonVisibilityPreferenceChanged(key)
        }
    }

    private fun installVolumeModeButtonObserver() {
        if (!volumeModeButtonObserverRegistered) {
            volumeModeButtonObserverRegistered = true
            ModuleHelper.observePreferenceChange(volumeModeButtonPreferenceObserver)
        }
    }

    @JvmStatic
    fun BlurMTKVolumeBarHook(classLoader: ClassLoader) {
        ModuleHelper.findAndHookMethod("com.android.systemui.miui.volume.Util", classLoader, "isSupportBlurS", HookerClassHelper.returnConstant(true))
    }

    @JvmStatic
    fun initControlCenter(loader: ClassLoader) {
        fun recordVolumeInstall(owner: Class<*>, key: String, result: FeatureInstallResult) {
            HookDiagnostics.record(
                HookDiagnostics.currentProcessName.orEmpty(), HookDiagnostics.Kind.FEATURE, owner.name, key,
                status = if (result.isActive) HookDiagnostics.Status.INSTALLED else HookDiagnostics.Status.INSTALL_FAILED,
                exceptionType = result.name
            )
        }
        // A replacement plugin loader must not inherit a previous loader's classic panel.
        var iosVolumeInstalled = false
        classicVolumeInstalled = false
        if (MainModule.mPrefs.getBoolean(IosVolumeStyle.KEY)) {
            val result = ModuleHelper.guarded(FeatureInstallResult.FAILED_TRANSIENT) {
                val classic = MainModule.mPrefs.getString(IosVolumeStyle.STYLE_KEY, "1") == "2"
                IosVolumeStyle.install(loader, classic).also { classicVolumeInstalled = classic && it.isActive }
            }
            iosVolumeInstalled = result.isActive
            recordVolumeInstall(IosVolumeStyle::class.java, IosVolumeStyle.KEY, result)
        }
        if (MainModule.mPrefs.getBoolean("system_nosilentvibrate")) {
            ModuleHelper.hookAllMethods("com.android.systemui.miui.volume.MiuiVolumeDialogImpl", loader, "vibrateH", HookerClassHelper.DO_NOTHING)
        }
        if (MainModule.mPrefs.getInt("system_volumedialogdelay_collapsed", 0) > 0 || MainModule.mPrefs.getInt("system_volumedialogdelay_expanded", 0) > 0) {
            VolumeDialogAutohideDelayHook(loader)
        }
        if (MainModule.mPrefs.getInt("system_volumeblur_collapsed", 0) > 0 || MainModule.mPrefs.getInt("system_volumeblur_expanded", 0) > 0) {
            BlurVolumeDialogBackgroundHook(loader)
        }
        if (MainModule.mPrefs.getBoolean("system_volumebar_blur_mtk")) {
            BlurMTKVolumeBarHook(loader)
        }
        val sideVolumeBlur = MainModule.mPrefs.getInt(SideVolumeMaterial.KEY, SideVolumeMaterial.DEFAULT)
        if (!iosVolumeInstalled && SideVolumeMaterial.overridesNative(sideVolumeBlur)) {
            val result = ModuleHelper.guarded(FeatureInstallResult.FAILED_TRANSIENT) {
                SideVolumeMaterial.install(loader, sideVolumeBlur)
            }
            recordVolumeInstall(SideVolumeMaterial::class.java, SideVolumeMaterial.KEY, result)
        }
        if (MainModule.mPrefs.getBoolean("system_volumetimer")) {
            VolumeTimerValuesRes(loader)
        }
        if (classicVolumeInstalled || MainModule.mPrefs.getBoolean("system_volume_mode_button_colors") ||
            MainModule.mPrefs.getBoolean(VOLUME_MODE_BUTTON_HIDE_MUTE_KEY) ||
            MainModule.mPrefs.getBoolean(VOLUME_MODE_BUTTON_HIDE_DND_KEY)
        ) {
            ModuleHelper.guarded { VolumeModeButtonColorsHook(loader) }
        }
        if (MainModule.mPrefs.getBoolean("system_cc_volume_showpct")) {
            ShowVolumePctHook(loader)
        }
        val hideOperator = MainModule.mPrefs.getBoolean("system_qs_hideoperator")
        val hideDelimiter = MainModule.mPrefs.getBoolean("system_cc_hideoperator_delimiter")
        val showSteps = MainModule.mPrefs.getBoolean("system_cc_show_stepcount")
        if (hideOperator || hideDelimiter || showSteps) {
            CCHeaderHook(loader, hideOperator, hideDelimiter, showSteps)
        }
        val gridColumns = MainModule.mPrefs.getInt("system_ccgridcolumns", 4)
        val customGrid = hookPanelContent(
            loader,
            gridColumns,
            hideEdit = MainModule.mPrefs.getBoolean("system_cc_hide_edit"),
            hideSecurity = MainModule.mPrefs.getBoolean("system_cc_hide_profile_monitoring"),
        )
        if (MainModule.mPrefs.getBoolean("system_cc_tile_roundedrect")) {
            CCTileCornerHook(loader, if (customGrid) 4f / gridColumns else 1f)
        }
        if (MainModule.mPrefs.getBoolean("system_cc_btandtorch_ascard")) {
            CCBluetoothAsCardHook(loader)
        }
        if (MainModule.mPrefs.getBoolean("system_cc_tile_enabled_color")) {
            CCTileColorHook()
        }
        if (MainModule.mPrefs.getBoolean("system_cc_card_enabled_color")) {
            CCCardColorHook(loader)
        }
        if (MainModule.mPrefs.getBoolean("system_cc_slider_color_enable")) {
            CCSliderColorHook()
        }
    }

    internal fun CCHeaderHook(classLoader: ClassLoader, hideOperator: Boolean, hideDelimiter: Boolean, showStep: Boolean) =
        ModuleHelper.guarded {
            val controller = XposedHelpers.findClass("miui.systemui.controlcenter.panel.main.header.StatusHeaderController", classLoader)
            if (hideOperator || hideDelimiter) {
                val setCarrierText = controller.getDeclaredMethod(
                    "onCreate\$lambda-2\$lambda-0", controller, String::class.java,
                )
                ModuleHelper.hookMethod(setCarrierText, object : MethodHook() {
                    override fun before(callback: BeforeHookCallback) {
                        val text = callback.getArg(1) as String?
                        if (hideOperator) {
                            if (text != "") callback.getArgs()[1] = ""
                        } else if (text?.contains(" | ") == true) {
                            callback.getArgs()[1] = text.replace(" | ", "")
                        }
                    }
                })
            }
            if (showStep) hookHeaderSteps(classLoader, controller)
        }

    private const val HEADER_STEP_VIEW = "controlCenterStepView"

    @SuppressLint("AppCompatCustomView") // Created programmatically inside the SystemUI plugin with its native theme.
    private class HeaderStepView(val carrier: TextView) : TextView(carrier.context)

    private fun hookHeaderSteps(loader: ClassLoader, controller: Class<*>) {
        val getView = controller.getMethod("getView")
        val ids = XposedHelpers.findClass("miui.systemui.controlcenter.R\$id", loader)
        val carrierId = ids.getDeclaredField("header_carrier_view").getInt(null)
        val iconsId = ids.getDeclaredField("header_status_bar_icons").getInt(null)
        val styles = XposedHelpers.findClass("miui.systemui.controlcenter.R\$style", loader)
        val textAppearance = styles.getDeclaredField("TextAppearance_Header_Text").getInt(null)
        val layoutParams = XposedHelpers.findClass("androidx.constraintlayout.widget.ConstraintLayout\$LayoutParams", loader)
        val newParams = layoutParams.getConstructor(Int::class.javaPrimitiveType, Int::class.javaPrimitiveType)
        val bottomToTop = layoutParams.getDeclaredField("bottomToTop")
        val endToStart = layoutParams.getDeclaredField("endToStart")
        val stepViewId = ResourceHooks.getFakeResId("cc_step_view")

        fun boundStep(owner: Any?) =
            (XposedHelpers.getAdditionalInstanceField(owner, HEADER_STEP_VIEW) as? WeakReference<*>)?.get() as? HeaderStepView

        val createStep = object : MethodHook() {
            override fun after(callback: AfterHookCallback) {
                if (callback.getThrowable() != null) return
                val owner = callback.getThisObject()
                val header = getView.invoke(owner) as ViewGroup
                if (boundStep(owner)?.parent === header) return
                val carrier = header.findViewById<TextView>(carrierId) ?: return
                val stepView = HeaderStepView(carrier).apply {
                    id = stepViewId
                    visibility = View.GONE
                    setTextAppearance(textAppearance)
                }
                val wrapContent = ViewGroup.LayoutParams.WRAP_CONTENT
                val params = newParams.newInstance(wrapContent, wrapContent) as ViewGroup.MarginLayoutParams
                bottomToTop.setInt(params, iconsId)
                endToStart.setInt(params, carrierId)
                header.addView(stepView, params)
                XposedHelpers.setAdditionalInstanceField(owner, HEADER_STEP_VIEW, WeakReference(stepView))
                StepCounterController.bindStepView(stepView)
            }
        }
        val adjustVisibility = object : MethodHook() {
            override fun after(callback: AfterHookCallback) {
                if (callback.getThrowable() != null) return
                val step = boundStep(callback.getThisObject()) ?: return
                val carrier = step.carrier
                // Only the vertical carrier is anchored above the icons. Its visibility already reflects privacy prompts.
                val aboveIcons = bottomToTop.getInt(carrier.layoutParams) == iconsId
                val visibility = if (aboveIcons && carrier.visibility == View.VISIBLE) View.VISIBLE else View.GONE
                if (step.visibility != visibility) step.visibility = visibility
            }
        }
        val adjustMargins = object : MethodHook() {
            override fun after(callback: AfterHookCallback) {
                if (callback.getThrowable() != null) return
                val step = boundStep(callback.getThisObject()) ?: return
                val carrierParams = step.carrier.layoutParams as ViewGroup.MarginLayoutParams
                if (bottomToTop.getInt(carrierParams) != iconsId) return
                val params = step.layoutParams as ViewGroup.MarginLayoutParams
                val endMargin = (4f * step.resources.displayMetrics.density).toInt()
                if (params.bottomMargin == carrierParams.bottomMargin && params.marginEnd == endMargin) return
                params.bottomMargin = carrierParams.bottomMargin
                params.marginEnd = endMargin
                step.layoutParams = params
            }
        }
        val translateStep = object : MethodHook() {
            override fun intercept(chain: XposedInterface.Chain): Any? {
                val result = chain.proceed()
                ModuleHelper.guarded {
                    val step = boundStep(chain.thisObject) ?: return@guarded
                    val translation = chain.getArg(0) as Float
                    if (step.translationY != translation) step.translationY = translation
                }
                return result
            }
        }
        check(PreparedHookBatch().install(listOf(
            controller.getDeclaredMethod("createStatusBarViews") to createStep,
            controller.getDeclaredMethod("adjustCarrierOrPrompt") to adjustVisibility,
            controller.getDeclaredMethod("updateConstraint") to adjustMargins,
            controller.getDeclaredMethod("onExpandChange", Float::class.javaPrimitiveType) to translateStep,
        )).isActive)
    }

    @JvmStatic
    fun hasControlCenterModifications(): Boolean {
        return MainModule.mPrefs.getBoolean("system_nosilentvibrate")
            || MainModule.mPrefs.getBoolean(tv.withaibuild.customiuizer.mods.volume.IosVolumeStyle.KEY)
            || MainModule.mPrefs.getInt("system_volumedialogdelay_collapsed", 0) > 0
            || MainModule.mPrefs.getInt("system_volumedialogdelay_expanded", 0) > 0
            || MainModule.mPrefs.getInt("system_volumeblur_collapsed", 0) > 0
            || MainModule.mPrefs.getInt("system_volumeblur_expanded", 0) > 0
            || SideVolumeMaterial.overridesNative(MainModule.mPrefs.getInt(SideVolumeMaterial.KEY, SideVolumeMaterial.DEFAULT))
            || MainModule.mPrefs.getBoolean("system_volumebar_blur_mtk")
            || MainModule.mPrefs.getBoolean("system_volumetimer")
            || MainModule.mPrefs.getBoolean("system_volume_mode_button_colors")
            || MainModule.mPrefs.getBoolean(VOLUME_MODE_BUTTON_HIDE_MUTE_KEY)
            || MainModule.mPrefs.getBoolean(VOLUME_MODE_BUTTON_HIDE_DND_KEY)
            || MainModule.mPrefs.getBoolean("system_cc_tile_roundedrect")
            || MainModule.mPrefs.getBoolean("system_cc_volume_showpct")
            || MainModule.mPrefs.getBoolean("system_qs_hideoperator")
            || MainModule.mPrefs.getBoolean("system_cc_hideoperator_delimiter")
            || MainModule.mPrefs.getBoolean("system_cc_show_stepcount")
            || MainModule.mPrefs.getInt("system_ccgridcolumns", 4) > 4
            || MainModule.mPrefs.getBoolean("system_cc_hide_edit")
            || MainModule.mPrefs.getBoolean("system_cc_hide_profile_monitoring")
            || MainModule.mPrefs.getBoolean("system_cc_btandtorch_ascard")
            || MainModule.mPrefs.getBoolean("system_cc_tile_enabled_color")
            || MainModule.mPrefs.getBoolean("system_cc_card_enabled_color")
            || MainModule.mPrefs.getBoolean("system_cc_slider_color_enable")
    }

    private const val VOLUME_MODE_BUTTON_STATE_FIELD_NAME = "mState"

    /**
     * Resolves the ROM helper's active-state field once when the plugin ClassLoader is installed.
     * The resolved [Field] is captured as prepared/cold state so the hot [updateState] callback
     * can call [Field.getBoolean] directly without field discovery. If the field cannot be found
     * or is not a boolean, color styling fails open and the ROM owns the inactive appearance.
     */
    private fun resolveVolumeModeButtonStateField(helperClass: Class<*>): Field? {
        return try {
            val field = XposedHelpers.findFieldIfExists(helperClass, VOLUME_MODE_BUTTON_STATE_FIELD_NAME)
            if (field?.type == Boolean::class.javaPrimitiveType) {
                field
            } else {
                null
            }
        } catch (oom: OutOfMemoryError) {
            throw oom
        } catch (t: Throwable) {
            FatalErrors.rethrowIfFatal(t)
            null
        }
    }

    /**
     * Styles and/or hides the ROM-owned silent and DND shortcuts at their state-update boundary.
     * Colors and visibility are captured once when the plugin ClassLoader is installed, keeping
     * preference and resource lookups out of the volume panel's hot update path.
     */
    @JvmStatic
    fun VolumeModeButtonColorsHook(pluginLoader: ClassLoader) {
        val footerClass=XposedHelpers.findClass("com.android.systemui.miui.volume.MiuiVolumeDialogView",pluginLoader)
        val footerMode=XposedHelpers.findField(footerClass,"mRingerModeLayout")
        footerClass.getDeclaredMethod("updateFooterVisibility",Boolean::class.javaPrimitiveType)
            .also { require(it.returnType==Void.TYPE) }
        val isExpanded = footerClass.getMethod("isExpanded")
        val stateGroupClass = XposedHelpers.findClass("com.android.systemui.miui.ViewStateGroup", pluginLoader)
        stateGroupClass.getDeclaredMethod("apply", ViewGroup::class.java)
            .also { require(it.returnType == Void.TYPE) }
        val helperClassName =
            "com.android.systemui.miui.volume.MiuiRingerModeLayout\$RingerButtonHelper"
        val helperClass = XposedHelpers.findClass(helperClassName, pluginLoader)
        val signature = XposedHelpers.findConstructorExactIfExists(helperClass, footerMode.type, View::class.java,
            java.lang.Boolean.TYPE, java.lang.Boolean.TYPE)?.parameterTypes ?: helperClass.declaredConstructors.singleOrNull { constructor ->
            val args = constructor.parameterTypes
            args.size >= 2 && View::class.java.isAssignableFrom(args[0]) && View::class.java.isAssignableFrom(args[1])
        }?.parameterTypes ?: return
        if (helperClass.getDeclaredMethod("updateState").returnType != Void.TYPE) return
        installVolumeModeButtonColorSnapshot()
        installVolumeModeButtonVisibilitySnapshot()

        val mStateField = resolveVolumeModeButtonStateField(helperClass)
        if (mStateField == null) {
            XposedHelpers.log("VolumeModeButtonColors: mState field not resolved; color styling disabled")
        }

        val smoothChildMethod = try {
            XposedHelpers.findClassIfExists("miuix.smooth.SmoothContainerDrawable", pluginLoader)
                ?.getDeclaredMethod("getChildDrawable")
        } catch (t: Throwable) {
            FatalErrors.unwrapAndRethrowIfFatal(t)
            null
        }

        // Replace native selected blend inputs instead of stacking a second tint over them.
        // Only views bound to these two ROM helpers participate; all other volume views pass.
        fun blendHook(colorsIndex: Int) = object : MethodHook() {
            override fun before(callback: BeforeHookCallback) {
                ModuleHelper.guarded {
                    val view = callback.getArg(0) as? View ?: return@guarded
                    val backgroundOwner = XposedHelpers.getAdditionalInstanceField(
                        view, VOLUME_MODE_BUTTON_BACKGROUND_OWNER_FIELD
                    ) as? VolumeModeButtonColorState
                    val owner = backgroundOwner ?: XposedHelpers.getAdditionalInstanceField(
                        view, VOLUME_MODE_BUTTON_ICON_OWNER_FIELD
                    ) as? VolumeModeButtonColorState ?: return@guarded
                    val snapshot = owner.snapshot ?: return@guarded
                    val background = backgroundOwner != null
                    val colors = volumeModeBlendColors(snapshot, owner.isSelected, background)
                        ?: return@guarded
                    if (callback.getArg(colorsIndex) !== colors) callback.getArgs()[colorsIndex] = colors
                    if (background) owner.backgroundBlended = true else owner.iconBlended = true
                }
            }
        }
        if (mStateField != null && volumeModeButtonColorSnapshot?.enabled == true) {
            ModuleHelper.findAndHookMethod(
                "com.android.systemui.miui.volume.Util", pluginLoader,
                "setMiViewBlurAndBlendColor", View::class.java,
                Boolean::class.javaPrimitiveType, Context::class.java,
                Int::class.javaPrimitiveType, IntArray::class.java,
                Boolean::class.javaPrimitiveType, blendHook(4)
            )
            ModuleHelper.findAndHookMethod(
                "com.android.systemui.miui.volume.Util", pluginLoader,
                "setMiViewBlurAndBlendColor", View::class.java,
                Int::class.javaPrimitiveType, IntArray::class.java, blendHook(2)
            )
        }

        val applyVisibility = { helper: Any ->
            ModuleHelper.guarded {
                val snapshot = volumeModeButtonVisibilitySnapshot ?: return@guarded
                val sharedState = XposedHelpers.getAdditionalInstanceField(
                    helper,
                    VOLUME_MODE_SHARED_VISIBILITY_STATE_FIELD
                ) as? VolumeModeSharedVisibilityState

                val role = XposedHelpers.getAdditionalInstanceField(
                    helper,
                    VOLUME_MODE_BUTTON_ROLE_FIELD
                ) as? VolumeModeButtonRole ?: return@guarded
                if (role == VolumeModeButtonRole.UNKNOWN) return@guarded
                val shouldHide = when (role) {
                    VolumeModeButtonRole.MUTE -> snapshot.hideMute
                    VolumeModeButtonRole.DND -> snapshot.hideDnd
                    VolumeModeButtonRole.UNKNOWN -> false
                }
                val rootRef = XposedHelpers.getAdditionalInstanceField(
                    helper,
                    VOLUME_MODE_BUTTON_ROOT_FIELD
                ) as? WeakReference<*>
                val root = rootRef?.get() as? View ?: return@guarded
                val ownership = XposedHelpers.getAdditionalInstanceField(
                    helper,
                    VOLUME_MODE_BUTTON_VISIBILITY_OWNERSHIP_FIELD
                ) as? VolumeModeButtonVisibilityOwnership ?: return@guarded
                val newVisibility = reconcileVolumeModeButtonVisibility(
                    ownership,
                    shouldHide,
                    root.visibility
                )
                if (newVisibility != NO_VISIBILITY_WRITE) {
                    root.visibility = newVisibility
                }

                if (sharedState != null) {
                    applyVolumeModeSharedVisibility(sharedState, snapshot.hideMute, snapshot.hideDnd)
                }
            }
        }

        val applyColors = { helper: Any ->
            ModuleHelper.guarded {
                val colorState = XposedHelpers.getAdditionalInstanceField(
                    helper,
                    VOLUME_MODE_BUTTON_COLOR_STATE_FIELD
                ) as? VolumeModeButtonColorState ?: return@guarded
                val snapshot = colorState.snapshot ?: return@guarded
                if (!snapshot.enabled) return@guarded
                if (!colorState.isSelected) return@guarded
                val standardView = colorState.standardViewRef.get() ?: return@guarded
                val icon = colorState.iconRef.get() ?: return@guarded

                if (!colorState.backgroundBlended) {
                    // Non-blur ROM path: change the solid fill inside its original smooth mask.
                    // This preserves corners/animation and uses the requested alpha once.
                    val background = standardView.background?.mutate()
                    // SmoothContainerDrawable does not mutate its child on this ROM.
                    // Isolate the actual GradientDrawable ConstantState before changing its fill.
                    val gradient = volumeModeGradientDrawable(background, smoothChildMethod)
                    val colors = snapshot.backgroundColors
                    if (gradient != null && colors != null) {
                        colorState.originalBackgroundColors = gradient.color
                        colorState.appliedBackgroundColors = colors
                        if (colorState.coloredDrawableRef?.get() !== gradient) {
                            colorState.coloredDrawableRef = WeakReference(gradient)
                        }
                        if (gradient.color !== colors) gradient.color = colors
                    }
                }
                if (!colorState.iconBlended) {
                    colorState.originalIconFilter = icon.colorFilter
                    val filter = colorState.getOrCreateIconFilter(snapshot.iconColor)
                    if (icon.colorFilter !== filter) icon.colorFilter = filter
                    colorState.iconFilterApplied = true
                }
            }
        }

        val prepareColors = { helper: Any ->
            ModuleHelper.guarded {
                val colorState = XposedHelpers.getAdditionalInstanceField(
                    helper, VOLUME_MODE_BUTTON_COLOR_STATE_FIELD
                ) as? VolumeModeButtonColorState ?: return@guarded
                colorState.isSelected = false
                colorState.snapshot = volumeModeButtonColorSnapshot
                colorState.restoreOwnedColors()
                if (colorState.snapshot?.enabled != true) return@guarded
                // Resolve the field once per plugin loader, read it before the ROM paints.
                colorState.isSelected = mStateField?.getBoolean(helper) == true
            }
        }

        val constructorHook = object : MethodHook() {
            override fun after(callback: AfterHookCallback) {
                if (callback.getThrowable() != null) return
                val helper = callback.getThisObject() ?: return
                val layout = callback.getArg(0) as? View
                val root = callback.getArg(1) as? View
                bindVolumeModeButtonRole(helper, root)
                bindVolumeModeButtonSharedState(helper, layout)
                bindVolumeModeButtonColorState(helper)
                prepareColors(helper)
                applyColors(helper)
                applyVisibility(helper)
                // Reuse the existing preference dispatch. The owner and queued work retain no
                // native helper/view; a rebuilt panel naturally releases its old observer.
                val helperRef = WeakReference(helper)
                ModuleHelper.observePreferenceChange(object : ModuleHelper.PreferenceObserver {
                    override fun onChange(key: String?) {
                        if (key != null && key != VOLUME_MODE_BUTTON_HIDE_MUTE_KEY &&
                            key != VOLUME_MODE_BUTTON_HIDE_DND_KEY) return
                        Handler(Looper.getMainLooper()).post {
                            helperRef.get()?.let(applyVisibility)
                        }
                    }
                }, helper)
            }
        }

        val updateStateHook = object : MethodHook() {
            override fun before(callback: BeforeHookCallback) {
                callback.getThisObject()?.let(prepareColors)
            }

            override fun after(callback: AfterHookCallback) {
                if (callback.getThrowable() != null) return
                callback.getThisObject()?.let { helper ->
                    applyColors(helper)
                    applyVisibility(helper)
                }
            }
        }

        ModuleHelper.findAndHookConstructor(helperClassName, pluginLoader, *signature, constructorHook)
        ModuleHelper.findAndHookMethod(helperClass, "updateState", updateStateHook)
        // The ROM reapplies fixed resource sizes independently of helper/footer visibility.
        // Reflow once after that write, before traversal; never poll or correct frame by frame.
        ModuleHelper.findAndHookMethod(
            stateGroupClass.name, pluginLoader, "apply", ViewGroup::class.java,
            object : MethodHook() {
                override fun after(callback: AfterHookCallback) = ModuleHelper.guarded {
                    if (callback.getThrowable() != null) return@guarded
                    val dialog = callback.getArg(0) ?: return@guarded
                    if (!footerClass.isInstance(dialog)) return@guarded
                    val state = XposedHelpers.getAdditionalInstanceField(
                        footerMode.get(dialog), VOLUME_MODE_SHARED_VISIBILITY_STATE_FIELD
                    ) as? VolumeModeSharedVisibilityState ?: return@guarded
                    val snapshot = volumeModeButtonVisibilitySnapshot ?: return@guarded
                    state.expanded = isExpanded.invoke(dialog) as Boolean
                    state.reflow(snapshot.hideMute, snapshot.hideDnd, nativeDimensionsWritten = true)
                }
            }
        )
        // Native footer updates run independently of the helpers' state changes.
        // Keep the native more button; only reassert the owned mode container.
        ModuleHelper.findAndHookMethod(
            footerClass.name, pluginLoader,
            "updateFooterVisibility", Boolean::class.javaPrimitiveType,
            object : MethodHook() {
                override fun after(callback: AfterHookCallback) = ModuleHelper.guarded {
                    if(callback.getThrowable()!=null) return@guarded
                    val snapshot=volumeModeButtonVisibilitySnapshot ?: return@guarded
                    val state=XposedHelpers.getAdditionalInstanceField(
                        footerMode.get(callback.getThisObject()), VOLUME_MODE_SHARED_VISIBILITY_STATE_FIELD
                    ) as? VolumeModeSharedVisibilityState ?: return@guarded
                    state.expanded = isExpanded.invoke(callback.getThisObject()) as Boolean
                    applyVolumeModeSharedVisibility(state,snapshot.hideMute,snapshot.hideDnd,true)
                }
            }
        )
    }

    private fun applyVolumeModeSharedVisibility(
        state: VolumeModeSharedVisibilityState,
        hideMute: Boolean,
        hideDnd: Boolean,
        layoutNativeWritten: Boolean=false
    ) {
        val layout = state.layoutRef.get() ?: return
        if(layoutNativeWritten) {
            state.layoutOwnership.romVisibility=layout.visibility
            state.layoutOwnership.customHidden=false
        }
        val layoutNewVisibility = reconcileVolumeModeButtonVisibility(
            state.layoutOwnership,
            (classicVolumeInstalled && !state.expanded) || shouldHideVolumeModeContainer(hideMute, hideDnd),
            layout.visibility
        )
        if (layoutNewVisibility != NO_VISIBILITY_WRITE) {
            layout.visibility = layoutNewVisibility
        }

        state.reflow(hideMute, hideDnd)

        val divider = state.dividerRef.get() ?: return
        val dividerNewVisibility = reconcileVolumeModeButtonVisibility(
            state.dividerOwnership,
            shouldHideVolumeModeDivider(hideMute, hideDnd),
            divider.visibility
        )
        if (dividerNewVisibility != NO_VISIBILITY_WRITE) {
            divider.visibility = dividerNewVisibility
        }
    }

    private fun bindVolumeModeButtonRole(helper: Any, root: View?) {
        if (root == null) return
        val isZen = try {
            XposedHelpers.getBooleanField(helper, "mIsZen")
        } catch (oom: OutOfMemoryError) {
            throw oom
        } catch (t: Throwable) {
            FatalErrors.rethrowIfFatal(t)
            null
        }
        val role = volumeModeButtonRoleFromIsZen(isZen)
        XposedHelpers.setAdditionalInstanceField(helper, VOLUME_MODE_BUTTON_ROLE_FIELD, role)
        if (role != VolumeModeButtonRole.UNKNOWN) {
            XposedHelpers.setAdditionalInstanceField(
                helper,
                VOLUME_MODE_BUTTON_ROOT_FIELD,
                WeakReference(root)
            )
            XposedHelpers.setAdditionalInstanceField(
                helper,
                VOLUME_MODE_BUTTON_VISIBILITY_OWNERSHIP_FIELD,
                VolumeModeButtonVisibilityOwnership(romVisibility = root.visibility)
            )
        }
    }

    private fun bindVolumeModeButtonSharedState(helper: Any, layout: View?) {
        if (layout == null) return
        val state = XposedHelpers.getAdditionalInstanceField(
            layout,
            VOLUME_MODE_SHARED_VISIBILITY_STATE_FIELD
        ) as? VolumeModeSharedVisibilityState
            ?: VolumeModeSharedVisibilityState(layout).also {
                XposedHelpers.setAdditionalInstanceField(
                    layout,
                    VOLUME_MODE_SHARED_VISIBILITY_STATE_FIELD,
                    it
                )
            }
        XposedHelpers.setAdditionalInstanceField(helper, VOLUME_MODE_SHARED_VISIBILITY_STATE_FIELD, state)
    }

    private fun bindVolumeModeButtonColorState(helper: Any) {
        if (XposedHelpers.getAdditionalInstanceField(helper, VOLUME_MODE_BUTTON_COLOR_STATE_FIELD) != null) {
            return
        }
        val state = VolumeModeButtonColorState(helper)
        XposedHelpers.setAdditionalInstanceField(
            helper,
            VOLUME_MODE_BUTTON_COLOR_STATE_FIELD,
            state
        )
        state.standardViewRef.get()?.let {
            XposedHelpers.setAdditionalInstanceField(it, VOLUME_MODE_BUTTON_BACKGROUND_OWNER_FIELD, state)
        }
        state.iconRef.get()?.let {
            XposedHelpers.setAdditionalInstanceField(it, VOLUME_MODE_BUTTON_ICON_OWNER_FIELD, state)
        }
    }

    @JvmStatic
    fun ControlCenterPluginHook(lpparam: PackageReadyParam) {
        ControlCenterPluginRuntime.hookIfNeeded(lpparam)
    }

    private fun prepareGridTileSizing(pluginLoader: ClassLoader, scale: Float): List<Pair<Method, MethodHook>> {
        val tileClass = XposedHelpers.findClass("miui.systemui.controlcenter.qs.tileview.QSTileItemView", pluginLoader)
        val resourceIds = XposedHelpers.findClass("miui.systemui.controlcenter.R\$id", pluginLoader)
        val iconFrameId = resourceIds.getDeclaredField("icon_frame").getInt(null)
        val findCachedView = tileClass.getDeclaredMethod("_\$_findCachedViewById", Int::class.javaPrimitiveType)
        val containerHeight = tileClass.getDeclaredField("containerHeight").apply { isAccessible = true }
        val changeExpand = tileClass.getDeclaredMethod("changeExpand").apply { isAccessible = true }
        val iconDp = 68f * scale
        val heightDp = 85f * scale + 1f

        fun resizeIconFrame(tile: View) {
            val iconFrame = findCachedView.invoke(tile, iconFrameId) as? View ?: return
            val size = (iconDp * tile.resources.displayMetrics.density).toInt()
            val params = iconFrame.layoutParams
            if (params.width == size && params.height == size) return
            params.width = size
            params.height = size
        }

        val updateSize = object : MethodHook() {
            override fun after(callback: AfterHookCallback) {
                if (callback.getThrowable() == null) resizeIconFrame(callback.getThisObject() as View)
            }
        }
        val finishInflate = object : MethodHook() {
            override fun after(callback: AfterHookCallback) {
                if (callback.getThrowable() != null) return
                val tile = callback.getThisObject() as View
                resizeIconFrame(tile)
                // Unlike updateSize, onFinishInflate does not apply the resolved height.
                changeExpand.invoke(tile)
            }
        }
        val updateHeight = object : MethodHook() {
            override fun after(callback: AfterHookCallback) {
                if (callback.getThrowable() != null) return
                val tile = callback.getThisObject() as View
                containerHeight.setInt(tile, (heightDp * tile.resources.displayMetrics.density).toInt())
            }
        }
        return listOf(
            tileClass.getDeclaredMethod("updateSize") to updateSize,
            tileClass.getDeclaredMethod("onFinishInflate") to finishInflate,
            tileClass.getDeclaredMethod("updateContainerHeight") to updateHeight,
        )
    }

    private fun prepareGridFullRowSpans(pluginLoader: ClassLoader, columns: Int): List<Pair<Method, MethodHook>> {
        val columnsReplaceHook = object : MethodHook() {
            override fun before(callback: BeforeHookCallback) { callback.returnAndSkip(columns) }
        }
        val panelPackage = "miui.systemui.controlcenter.panel.main"
        return listOf(
            "$panelPackage.header.HeaderSpaceController",
            "$panelPackage.security.SecurityFooterController",
            "$panelPackage.qs.EditButtonController",
            "$panelPackage.qs.QSListController\$EditModeDividerTextItem",
        ).map { name ->
            XposedHelpers.findClass(name, pluginLoader).getDeclaredMethod("getSpanSize") to columnsReplaceHook
        }
    }

    private fun prepareGridPanelLayout(pluginLoader: ClassLoader): List<Pair<Method, MethodHook>> {
        val controller = XposedHelpers.findClass("miui.systemui.controlcenter.panel.main.MainPanelController", pluginLoader)
        val leftPanel = controller.getDeclaredField("leftMainPanel")
        val rightPanel = controller.getDeclaredField("rightMainPanel")
        val parentPanel = controller.getDeclaredField("horizontalMainPanel")
        val panelWidth = controller.getDeclaredField("panelWidth")
        val separated = controller.getDeclaredField("useSeparatedPanels")
        val setSeparated = controller.getDeclaredMethod("setUseSeparatedPanels", Boolean::class.javaObjectType)
        val updatePanelSize = controller.getDeclaredMethod("updatePanelSize")

        val positionPanels = object : MethodHook() {
            override fun before(callback: BeforeHookCallback) {
                val horizontal = callback.getArg(0) as Boolean? ?: return
                val owner = callback.getThisObject()
                if (horizontal == separated.get(owner)) return

                val parent = parentPanel.get(owner) as LinearLayout
                val left = leftPanel.get(owner) as View
                if (horizontal) {
                    // The ROM adds the left panel at index 0 and resolves the new configuration's margin.
                    if (left.parent === parent) parent.removeView(left)
                    parent.orientation = LinearLayout.HORIZONTAL
                    return
                }

                if (left.parent !== parent) {
                    parent.addView(left)
                } else if (parent.indexOfChild(left) != parent.childCount - 1) {
                    parent.bringChildToFront(left)
                }
                val params = left.layoutParams as ViewGroup.MarginLayoutParams
                if (params.marginEnd != 0) {
                    params.marginEnd = 0
                    left.layoutParams = params
                }
                parent.orientation = LinearLayout.VERTICAL
                separated.set(owner, false)
                callback.returnAndSkip(null)
            }
        }
        val sizePanels = object : MethodHook() {
            override fun before(callback: BeforeHookCallback) {
                val owner = callback.getThisObject()
                if (separated.get(owner) == true) return
                val width = panelWidth.getInt(owner)
                resizeStackedPanel(leftPanel.get(owner) as View, width)
                resizeStackedPanel(rightPanel.get(owner) as View, width)
                callback.returnAndSkip(null)
            }
        }
        return listOf(setSeparated to positionPanels, updatePanelSize to sizePanels)
    }

    private fun resizeStackedPanel(panel: View, width: Int) {
        val params = panel.layoutParams ?: return
        if (params.width == width && params.height == ViewGroup.LayoutParams.WRAP_CONTENT) return
        params.width = width
        params.height = ViewGroup.LayoutParams.WRAP_CONTENT
        if (!panel.isLayoutRequested) panel.requestLayout()
    }

    private fun prepareGridPanelAnimation(pluginLoader: ClassLoader): List<Pair<Method, MethodHook>> {
        val controller = XposedHelpers.findClass("miui.systemui.controlcenter.panel.main.MainPanelAnimController", pluginLoader)
        val commonUtils = XposedHelpers.findClass("miui.systemui.util.CommonUtils", pluginLoader)
        val utils = commonUtils.getDeclaredField("INSTANCE").get(null)
        val isVertical = commonUtils.getDeclaredMethod("getInVerticalMode", Context::class.java)
        val getContext = controller.getMethod("getContext")
        val leftPanel = controller.getDeclaredField("leftMainPanel").apply { isAccessible = true }
        val rightPanel = controller.getDeclaredField("rightMainPanel").apply { isAccessible = true }

        fun inVerticalMode(owner: Any?) = isVertical.invoke(utils, getContext.invoke(owner)) as Boolean

        val updateVisibility = object : MethodHook() {
            override fun after(callback: AfterHookCallback) {
                if (callback.getThrowable() != null) return
                val owner = callback.getThisObject()
                if (!inVerticalMode(owner)) return
                val left = leftPanel.get(owner) as View
                val visibility = callback.getArg(0) as Int
                if (left.visibility != visibility) left.visibility = visibility
            }
        }
        val forceToShow = object : MethodHook() {
            override fun after(callback: AfterHookCallback) {
                if (callback.getThrowable() != null) return
                val left = leftPanel.get(callback.getThisObject()) as View
                if (left.alpha != 1f) left.alpha = 1f
            }
        }
        val updateAlpha = object : MethodHook() {
            override fun intercept(chain: XposedInterface.Chain): Any? {
                val result = chain.proceed()
                ModuleHelper.guarded {
                    val owner = chain.thisObject
                    val left = leftPanel.get(owner) as View
                    val alpha = (rightPanel.get(owner) as View).alpha
                    if (left.alpha != alpha && inVerticalMode(owner)) left.alpha = alpha
                }
                return result
            }
        }
        val configurationChanged = object : MethodHook() {
            override fun after(callback: AfterHookCallback) {
                if (callback.getThrowable() != null) return
                val changes = callback.getArg(0) as Int
                if (changes and ActivityInfo.CONFIG_ORIENTATION == 0) return
                val owner = callback.getThisObject()
                val left = leftPanel.get(owner) as View
                val vertical = inVerticalMode(owner)
                val right = if (vertical) rightPanel.get(owner) as View else null
                val alpha = right?.alpha ?: 1f
                val visibility = right?.visibility ?: View.VISIBLE
                if (left.alpha != alpha) left.alpha = alpha
                if (left.visibility != visibility) left.visibility = visibility
            }
        }
        return listOf(
            controller.getDeclaredMethod("updateVisibility", Int::class.javaPrimitiveType) to updateVisibility,
            controller.getDeclaredMethod("forceToShow", Any::class.java) to forceToShow,
            controller.getDeclaredMethod("onAnimUpdate") to updateAlpha,
            controller.getDeclaredMethod("onConfigurationChanged", Int::class.javaPrimitiveType) to configurationChanged,
        )
    }

    private class PanelGrid(val hooks: List<Pair<Method, MethodHook>>, val bindLeft: (Any) -> Unit) {
        val batch = PreparedHookBatch()
    }

    private const val LEFT_GRID_BOUND = "a14LeftGridBound"
    private const val LEFT_GRID_ADAPTER = "a14LeftGridAdapter"

    internal fun hookPanelContent(
        pluginLoader: ClassLoader,
        columns: Int,
        hideEdit: Boolean,
        hideSecurity: Boolean,
    ): Boolean = ModuleHelper.guarded(false) {
        if (columns <= 4 && !hideEdit && !hideSecurity) return@guarded false
        val panelPackage = "miui.systemui.controlcenter.panel.main"
        val distributor = XposedHelpers.findClass("$panelPackage.MainPanelContentDistributor", pluginLoader)
        val editButton = if (hideEdit) {
            XposedHelpers.findClass("$panelPackage.qs.EditButtonController", pluginLoader)
        } else null
        val securityFooter = if (hideSecurity) {
            XposedHelpers.findClass("$panelPackage.security.SecurityFooterController", pluginLoader)
        } else null
        val childControllers = if (hideEdit || hideSecurity) distributor.getDeclaredField("childControllers") else null
        val grid = if (columns > 4) preparePanelGrid(distributor, pluginLoader, columns) else null
        if (grid == null && childControllers == null) return@guarded false
        val constructor = distributor.declaredConstructors.single()
        val initialize = object : MethodHook() {
            override fun after(callback: AfterHookCallback) {
                if (callback.getThrowable() != null) return
                val owner = callback.getThisObject() ?: return
                if (childControllers != null) {
                    val children = childControllers.get(owner) as ArrayList<*>
                    for (index in children.lastIndex downTo 0) {
                        val type = children[index]?.javaClass
                        if ((hideEdit && type == editButton) || (hideSecurity && type == securityFooter)) {
                            children.removeAt(index)
                        }
                    }
                }
                if (grid != null && grid.batch.isActive) {
                    grid.bindLeft(owner)
                    XposedHelpers.setAdditionalInstanceField(owner, LEFT_GRID_BOUND, true)
                }
            }
        }
        check(ModuleHelper.findAndHookConstructor(
            distributor.name, pluginLoader, *constructor.parameterTypes, initialize,
        ) != null)
        grid != null && grid.batch.install(grid.hooks).isActive
    }

    private fun preparePanelGrid(distributor: Class<*>, pluginLoader: ClassLoader, columns: Int): PanelGrid? =
        ModuleHelper.guarded(null) {
            // The native vertical layout detaches the left panel. Keep its layout and content changes in one batch.
            val hooks = prepareGridPanelLayout(pluginLoader).toMutableList()
            val bindLeft = prepareGridSpanLookup(distributor, pluginLoader, columns, hooks)
            val panelPackage = "miui.systemui.controlcenter.panel.main"
            val qsList = XposedHelpers.findClass("$panelPackage.qs.QSListController", pluginLoader)
            val editButton = XposedHelpers.findClass("$panelPackage.qs.EditButtonController", pluginLoader)
            val securityFooter = XposedHelpers.findClass("$panelPackage.security.SecurityFooterController", pluginLoader)
            val footerSpace = XposedHelpers.findClass("$panelPackage.footer.FooterSpaceController", pluginLoader)
            val inited = XposedHelpers.findField(distributor, "inited")
            val leftContent = distributor.getDeclaredField("leftPanelContent")
            val rightContent = distributor.getDeclaredField("rightPanelContent")
            val distributePanels = distributor.getDeclaredMethod("distributePanels", Boolean::class.javaPrimitiveType)
            hooks += distributePanels to object : MethodHook() {
                @Suppress("UNCHECKED_CAST")
                override fun after(callback: AfterHookCallback) {
                    if (callback.getThrowable() != null || callback.getArg(0) as Boolean) return
                    val owner = callback.getThisObject()
                    if (!inited.getBoolean(owner) || XposedHelpers.getAdditionalInstanceField(owner, LEFT_GRID_BOUND) != true) return
                    val left = leftContent.get(owner) as ArrayList<Any>
                    val right = rightContent.get(owner) as ArrayList<Any>
                    // The ROM clears both lists first and emits the vertical items in priority order.
                    var retained = 0
                    for (index in right.indices) {
                        val controller = right[index]
                        when (controller.javaClass) {
                            qsList, editButton, securityFooter -> left.add(controller)
                            footerSpace -> Unit
                            else -> {
                                if (retained != index) right[retained] = controller
                                retained++
                            }
                        }
                    }
                    for (index in right.lastIndex downTo retained) right.removeAt(index)
                }
            }
            hooks += prepareGridPanelAnimation(pluginLoader)
            hooks += prepareGridTileSizing(pluginLoader, 4f / columns)
            hooks += prepareGridFullRowSpans(pluginLoader, columns)
            PanelGrid(hooks, bindLeft)
        }

    private fun prepareGridSpanLookup(
        distributor: Class<*>,
        pluginLoader: ClassLoader,
        columns: Int,
        hooks: MutableList<Pair<Method, MethodHook>>,
    ): (Any) -> Unit {
        val adapter = distributor.getDeclaredField("leftAdapter")
        val adapterClass = adapter.type
        val layoutManager = adapterClass.getDeclaredField("layoutManager")
        val lookupClass = XposedHelpers.findClass(adapterClass.name + "\$layoutManager\$1\$1", pluginLoader)
        val lookupMethod = layoutManager.type.getMethod("getSpanSizeLookup")
        val setSpanCount = layoutManager.type.getMethod("setSpanCount", Int::class.javaPrimitiveType)
        val contentMap = adapterClass.getDeclaredField("contentMap")
        val companionField = adapterClass.getDeclaredField("Companion")
        val companion = companionField.get(null)
        val getItem = companionField.type.getDeclaredMethod("getItem", Map::class.java, Int::class.javaPrimitiveType)
            .apply { isAccessible = true }
        val itemSpanSize = getItem.returnType.getMethod("getSpanSize")

        val getSpanSize = lookupClass.getDeclaredMethod("getSpanSize", Int::class.javaPrimitiveType)
        hooks += getSpanSize to object : MethodHook() {
            override fun intercept(chain: XposedInterface.Chain): Any? {
                val owner = (XposedHelpers.getAdditionalInstanceField(chain.thisObject, LEFT_GRID_ADAPTER) as? WeakReference<*>)?.get()
                    ?: return chain.proceed()
                val span = ModuleHelper.guarded<Int?>(null) {
                    val position = chain.getArg(0) as Int
                    if (position < 0) return@guarded columns
                    // The ROM replaces contentMap on rebuild. Always use the current map.
                    val item = getItem.invoke(companion, contentMap.get(owner), position) ?: return@guarded columns
                    (itemSpanSize.invoke(item) as Int).coerceIn(1, columns)
                }
                return span ?: chain.proceed()
            }
        }

        return { owner ->
            val leftAdapter = adapter.get(owner)
            val manager = layoutManager.get(leftAdapter)
            val lookup = lookupMethod.invoke(manager)
            check(lookupClass.isInstance(lookup))
            setSpanCount.invoke(manager, columns)
            // The adapter retains its lookup. Keep the association weak in the other direction.
            XposedHelpers.setAdditionalInstanceField(lookup, LEFT_GRID_ADAPTER, WeakReference(leftAdapter))
        }
    }

    @JvmStatic
    fun CCBluetoothAsCardHook(pluginLoader: ClassLoader) {
        ModuleHelper.findAndHookMethod("miui.systemui.controlcenter.qs.QSController", pluginLoader, "getCardStyleTileSpecs", object : MethodHook() {
            override fun before(callback: BeforeHookCallback) {
                callback.returnAndSkip(listOf("wifi", "cell", "bt", "flashlight"))
            }
        })
    }

    @JvmStatic
    fun CCTileColorHook() {
        val customColor = MainModule.mPrefs.getInt("system_cc_tile_enabled_color_custom", 0xff277af7.toInt())
        MainModule.getResourceHooks().setThemeValueReplacement("miui.systemui.plugin", "color", "qs_enabled_color", customColor)
        MainModule.getResourceHooks().setThemeValueReplacement("miui.systemui.plugin", "color", "qs_warning_color", customColor)

        val iconColor = MainModule.mPrefs.getInt("system_cc_tile_enabled_iconcolor_custom", 0xffffffff.toInt())
        MainModule.getResourceHooks().setThemeValueReplacement("miui.systemui.plugin", "color", "qs_icon_enabled_color", iconColor)
    }

    @JvmStatic
    fun CCCardColorHook(loader: ClassLoader) {
        val customColor = MainModule.mPrefs.getInt("system_cc_card_enabled_color_custom", 0xff3482ff.toInt())
        MainModule.getResourceHooks().setThemeValueReplacement("miui.systemui.plugin", "color", "qs_card_cellular_color", customColor)
        MainModule.getResourceHooks().setThemeValueReplacement("miui.systemui.plugin", "color", "qs_card_enabled_color", customColor)
        MainModule.getResourceHooks().setThemeValueReplacement("miui.systemui.plugin", "color", "qs_card_flashlight_color", customColor)

        val primaryColor = MainModule.mPrefs.getInt("system_cc_card_enabled_primary_textcolor", 0xffffffff.toInt())
        MainModule.getResourceHooks().setThemeValueReplacement("miui.systemui.plugin", "color", "qs_card_primary_text_enabled_color", primaryColor)
        val secondaryColor = MainModule.mPrefs.getInt("system_cc_card_enabled_secondary_textcolor", 0x80ffffff.toInt())
        MainModule.getResourceHooks().setThemeValueReplacement("miui.systemui.plugin", "color", "qs_card_secondary_text_enabled_color", secondaryColor)

        val iconColor = MainModule.mPrefs.getInt("system_cc_card_enabled_iconcolor_custom", 0xffffffff.toInt())
        if (iconColor != 0xffffffff.toInt()) {
            ModuleHelper.findAndHookMethod("miui.systemui.controlcenter.qs.tileview.QSCardItemIconView", loader, "updateResources", object : MethodHook() {
                override fun after(callback: AfterHookCallback) {
                    XposedHelpers.setObjectField(callback.getThisObject(), "iconColor", iconColor)
                }
            })
        }
    }

    @JvmStatic
    fun CCSliderColorHook() {
        val customColor = MainModule.mPrefs.getInt("system_cc_slider_progress_color", 0xffffffff.toInt())
        MainModule.getResourceHooks().setThemeValueReplacement("miui.systemui.plugin", "color", "toggle_slider_progress_color", customColor)
        val blendColors = intArrayOf(customColor, 3)
        MainModule.getResourceHooks().setThemeValueReplacement("miui.systemui.plugin", "integer-array", "toggle_slider_progress_blend_colors", blendColors)

        val iconColor = MainModule.mPrefs.getInt("system_cc_slider_icon_color", 0xff959595.toInt())
        if (iconColor != 0xff959595.toInt()) {
            MainModule.getResourceHooks().setThemeValueReplacement("miui.systemui.plugin", "color", "toggle_slider_icon_color", iconColor)
            val iconBlendColors = intArrayOf(iconColor, 3)
            MainModule.getResourceHooks().setThemeValueReplacement("miui.systemui.plugin", "integer-array", "toggle_slider_icon_blend_colors", iconBlendColors)
        }
    }

    @JvmStatic
    fun VolumeTimerValuesRes(pluginLoader: ClassLoader) = ModuleHelper.guarded {
        val volumePackage = "com.android.systemui.miui.volume"
        val helperClass = XposedHelpers.findClass("$volumePackage.MiuiVolumeTimerDrawableHelper", pluginLoader)
        val itemClass = XposedHelpers.findClass("$volumePackage.TimerItem", pluginLoader)
        val seekBarClass = XposedHelpers.findClass("$volumePackage.MiuiVolumeTimerSeekBar", pluginLoader)
        val dimens = XposedHelpers.findClass("$volumePackage.R\$dimen", pluginLoader)
        val margin = dimens.getDeclaredField("miui_volume_timer_seekbar_margin_left").getInt(null)
        check(PreparedHookBatch().install(listOf(
            helperClass.getDeclaredMethod("initTimerString") to VolumeTimerLabelsHook(helperClass, seekBarClass),
            itemClass.getDeclaredMethod("getTimePos", Int::class.javaPrimitiveType) to VolumeTimerPositionHook(itemClass, margin),
            helperClass.getDeclaredMethod("updateDrawables") to VolumeTimerSegmentHook(helperClass),
        )).isActive)
    }

    internal class VolumeTimerPositionHook(itemClass: Class<*>, private val marginId: Int) : MethodHook() {
        private val timeView = XposedHelpers.findField(itemClass, "mTimerTime")
        private val context = XposedHelpers.findField(itemClass, "mContext")
        private val widthId = XposedHelpers.findField(itemClass, "mTimerSeekbarWidth")
        private val segment = XposedHelpers.findField(itemClass, "mDeterminedSegment")

        override fun before(callback: BeforeHookCallback) {
            val item = callback.getThisObject()
            val label = timeView.get(item) as View
            val resources = (context.get(item) as Context).resources
            val interval = resources.getDimension(widthId.getInt(item)) / VolumeTimerValues.lastSegment
            val margin = resources.getDimensionPixelSize(marginId)
            callback.returnAndSkip(interval * segment.getInt(item) + margin - label.width * .5f)
        }
    }

    internal class VolumeTimerLabelsHook(helperClass: Class<*>, private val seekBarClass: Class<*>) : MethodHook() {
        private val context = XposedHelpers.findField(helperClass, "mContext")
        private val timer = XposedHelpers.findField(helperClass, "mTimer")
        private val segmentTitles = XposedHelpers.findField(helperClass, "mTimeSegmentTitle")
        private val setTimeSegments = seekBarClass.getMethod("setTimeSegments", IntArray::class.java)
        // Only durations are shared. Each helper owns its array and its original off label.
        @Volatile private var localizedDurations: Pair<Locale, Array<String>>? = null

        override fun after(callback: AfterHookCallback) {
            if (callback.getThrowable() != null) return
            val helper = callback.getThisObject()
            val seekBar = timer.get(helper)
            if (!seekBarClass.isInstance(seekBar)) return
            val nativeTitles = segmentTitles.get(helper) as? Array<*> ?: return
            val offLabel = nativeTitles.firstOrNull() as? String ?: return
            val titles = ModuleHelper.guarded<Array<String>?>(null) {
                val locale = (context.get(helper) as Context).resources.configuration.locales[0] ?: return@guarded null
                val cached = localizedDurations
                val durations = if (cached?.first == locale) cached.second else
                    VolumeTimerValues.labels(locale, "").also { localizedDurations = locale to it }
                durations.copyOf().apply { this[0] = offLabel }
            } ?: VolumeTimerValues.labels(null, offLabel)
            setTimeSegments.invoke(seekBar, VolumeTimerValues.segments())
            segmentTitles.set(helper, titles)
        }
    }

    internal class VolumeTimerSegmentHook(helperClass: Class<*>) : MethodHook() {
        private val currentSegment = XposedHelpers.findField(helperClass, "mCurrentSegment")
        private val determinedSegment = XposedHelpers.findField(helperClass, "mDeterminedSegment")

        override fun intercept(chain: XposedInterface.Chain): Any? {
            val helper = ModuleHelper.guarded<Any?>(null) { chain.thisObject }
            val previous = if (helper == null) null else ModuleHelper.guarded<Int?>(null) {
                val segment = currentSegment.getInt(helper)
                if (segment in 1..2 || (segment == 3 && determinedSegment.getInt(helper) == 3)) {
                    currentSegment.setInt(helper, 0)
                    segment
                } else null
            }

            // This temporary draw-only value belongs to one invocation, including reentry.
            // The shared before/after adapter deliberately skips after on fatal failures.
            try {
                return chain.proceed()
            } catch (t: Throwable) {
                throw FatalErrors.unwrapAndRethrowIfFatal(t)
            } finally {
                if (helper != null && previous != null) {
                    ModuleHelper.guarded {
                        // Preserve a newer segment written by the ROM or another hook.
                        if (currentSegment.getInt(helper) == 0) currentSegment.setInt(helper, previous)
                    }
                }
            }
        }
    }

    private fun CCTileCornerHook(pluginLoader: ClassLoader, scale: Float) {
        val radiusDp = 20f * scale
        ModuleHelper.findAndHookMethod("miui.systemui.controlcenter.qs.tileview.QSTileItemIconView", pluginLoader, "getCornerRadius", object : MethodHook() {
            override fun before(callback: BeforeHookCallback) {
                callback.returnAndSkip(HookUtils.dp2px(radiusDp))
            }
        })
        val radiusHook = object : MethodHook() {
            override fun after(callback: AfterHookCallback) {
                val drawable = callback.getResult()
                val gradientDrawable = drawable as? GradientDrawable
                if (gradientDrawable != null) {
                    gradientDrawable.cornerRadius = HookUtils.dp2px(radiusDp)
                }
            }
        }
        ModuleHelper.hookAllMethods("miui.systemui.controlcenter.qs.tileview.QSTileItemIconView", pluginLoader, "getDisabledBackgroundDrawable", radiusHook)
        ModuleHelper.hookAllMethods("miui.systemui.controlcenter.qs.tileview.QSTileItemIconView", pluginLoader, "getActiveBackgroundDrawable", radiusHook)
    }

    internal fun statusBarTouchHook(dispatch: (GestureEvent, View) -> Unit) = object : MethodHook() {
        override fun before(callback: BeforeHookCallback) {
            val owner = callback.getThisObject() as? View ?: return
            val event = callback.getArg(0) as? MotionEvent ?: return
            val gestureEvent = GestureEvent(
                entry = GestureEntry.STATUS_BAR_TOUCH,
                actionMasked = event.actionMasked,
                downTime = event.downTime,
                eventTime = event.eventTime,
                x = event.x,
                y = event.y,
                pointerCount = event.pointerCount,
                ownerId = System.identityHashCode(owner),
                deviceId = event.deviceId,
                source = event.source,
            )
            ModuleHelper.guarded { dispatch(gestureEvent, owner) }
        }
    }

    @JvmStatic
    fun StatusBarGesturesHook(lpparam: PackageReadyParam) {
        val runtime = ControlCenterPluginRuntime
        runtime.configPublisher.publish()

        val statusBarObserver = object : ModuleHelper.PreferenceObserver {
            override fun onChange(key: String?) = ModuleHelper.guarded {
                runtime.configPublisher.publish()
            }
        }
        ModuleHelper.observePreferenceChange(statusBarObserver)

        val statusBarMachine = GestureMachine(
            classLoaderIdentity = lpparam.packageName.orEmpty(),
            configResolver = { runtime.configPublisher.get() },
            depsResolver = StatusBarGestureDependenciesResolver(lpparam.classLoader),
            effectExecutor = StatusBarGestureEffectExecutor(),
            arbiter = runtime.arbiter(),
        )
        val statusBarHook = statusBarTouchHook { event, owner -> statusBarMachine.dispatch(event, owner) }

        // Interception never advanced state or produced effects. Observe only the
        // authoritative touch entry; leave native interception entirely to the host.
        ModuleHelper.findAndHookMethod("com.android.systemui.statusbar.phone.PhoneStatusBarView", lpparam.classLoader, "onTouchEvent", MotionEvent::class.java, statusBarHook)
        ModuleHelper.findAndHookMethod("com.android.systemui.statusbar.phone.PhoneStatusBarView", lpparam.classLoader, "onAttachedToWindow", object : MethodHook() {
            override fun before(callback: BeforeHookCallback) {
                val thisObject = callback.getThisObject() as? View ?: return
                ModuleHelper.guarded {
                    statusBarMachine.prepare(System.identityHashCode(thisObject), thisObject)
                }
            }
        })
        ModuleHelper.findAndHookMethod("com.android.systemui.statusbar.phone.PhoneStatusBarView", lpparam.classLoader, "onDetachedFromWindow", object : MethodHook() {
            override fun before(callback: BeforeHookCallback) {
                val thisObject = callback.getThisObject() as? View ?: return
                ModuleHelper.guarded {
                    statusBarMachine.clear(System.identityHashCode(thisObject))
                }
            }
        })

        runtime.hookIfNeeded(lpparam)
    }

    internal data class SecureQsSnapshot(
        val wifi: Boolean = false,
        val bt: Boolean = false,
        val cell: Boolean = false,
        val airplane: Boolean = false,
        val gps: Boolean = false,
        val hotspot: Boolean = false,
        val nfc: Boolean = false,
        val sync: Boolean = false,
        val custom: Boolean = false,
        val keepOpened: Boolean = false,
    )

    private val secureQsOff = SecureQsSnapshot()
    @Volatile
    private var secureQsSnapshot = secureQsOff

    private val SECURE_QS_KEYS = setOf(
        "system_secureqs",
        "system_secureqs_wifi",
        "system_secureqs_bt",
        "system_secureqs_mobiledata",
        "system_secureqs_airplane",
        "system_secureqs_location",
        "system_secureqs_hotspot",
        "system_secureqs_nfc",
        "system_secureqs_sync",
        "system_secureqs_custom",
        "system_secureqs_keepopened",
    )

    @Synchronized
    internal fun refreshSecureQsSnapshot() {
        val prefs = MainModule.mPrefs.getAll()
        if (prefs["system_secureqs"] != true) {
            secureQsSnapshot = secureQsOff
            return
        }
        // The tile switches default to checked even before their settings page is opened.
        val next = SecureQsSnapshot(
            wifi = prefs["system_secureqs_wifi"] != false,
            bt = prefs["system_secureqs_bt"] != false,
            cell = prefs["system_secureqs_mobiledata"] != false,
            airplane = prefs["system_secureqs_airplane"] != false,
            gps = prefs["system_secureqs_location"] != false,
            hotspot = prefs["system_secureqs_hotspot"] != false,
            nfc = prefs["system_secureqs_nfc"] != false,
            sync = prefs["system_secureqs_sync"] != false,
            custom = prefs["system_secureqs_custom"] != false,
            keepOpened = prefs["system_secureqs_keepopened"] == true,
        )
        if (next != secureQsSnapshot) secureQsSnapshot = next
    }

    internal fun isSecureQsTile(name: String, snapshot: SecureQsSnapshot = secureQsSnapshot): Boolean =
        when (name) {
            "wifi" -> snapshot.wifi
            "bt" -> snapshot.bt
            "cell" -> snapshot.cell
            "airplane" -> snapshot.airplane
            "gps" -> snapshot.gps
            "hotspot" -> snapshot.hotspot
            "nfc" -> snapshot.nfc
            "sync" -> snapshot.sync
            "intent", "custom" -> snapshot.custom
            else -> false
        }

    private object SecureQsObserver : ModuleHelper.PreferenceObserver {
        override fun onChange(key: String?) {
            if (key == null || key in SECURE_QS_KEYS) refreshSecureQsSnapshot()
        }
    }

    @JvmStatic
    fun SecureQSTilesHook(lpparam: PackageReadyParam) {
        ModuleHelper.observePreferenceChange(SecureQsObserver)
        refreshSecureQsSnapshot()
        val clickHook = object : MethodHook(XposedInterface.PRIORITY_HIGHEST) {
            override fun before(callback: BeforeHookCallback) {
                val snapshot = secureQsSnapshot
                if (snapshot === secureQsOff) return
                val tileName = XposedHelpers.getObjectField(callback.getThisObject(), "mTileSpec") as? String ?: return
                var name = tileName
                if (name.startsWith("intent(")) name = "intent"
                else if (name.startsWith("custom(")) name = "custom"
                if (isSecureQsTile(name, snapshot)) {
                    val mContext = XposedHelpers.getObjectField(callback.getThisObject(), "mContext") as Context
                    val kgMgr = mContext.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
                    if (!kgMgr.isKeyguardLocked || !kgMgr.isKeyguardSecure) return
                    val activityStater = ModuleHelper.getDepInstance(lpparam.classLoader, "com.android.systemui.plugins.ActivityStarter")
                    val selectedName = name
                    val reopen = secureQsReopener(mContext).begin {
                        val current = secureQsSnapshot
                        current === snapshot && current.keepOpened && isSecureQsTile(selectedName, current)
                    }
                    XposedHelpers.callMethod(activityStater, "postQSRunnableDismissingKeyguard", true, reopen)
                    val mStatusBar = ModuleHelper.getDepInstance(lpparam.classLoader, "com.android.systemui.statusbar.CommandQueue")
                    XposedHelpers.callMethod(mStatusBar, "animateCollapsePanels", 0, false)
                    callback.returnAndSkip(null)
                }
            }
        }
        ModuleHelper.findAndHookMethod("com.android.systemui.qs.tileimpl.QSTileImpl", lpparam.classLoader, "click", View::class.java, clickHook)
        ModuleHelper.findAndHookMethod("com.android.systemui.qs.tileimpl.QSTileImpl", lpparam.classLoader, "longClick", View::class.java, clickHook)
        ModuleHelper.findAndHookMethod("com.android.systemui.qs.tileimpl.QSTileImpl", lpparam.classLoader, "secondaryClick", View::class.java, clickHook)
    }

    private var qsReopener: tv.withaibuild.customiuizer.mods.utils.SecureQsReopener? = null

    @Synchronized
    private fun secureQsReopener(context: Context): tv.withaibuild.customiuizer.mods.utils.SecureQsReopener {
        qsReopener?.let { return it }
        val application = context.applicationContext
        val keyguard = application.getSystemService(KeyguardManager::class.java)
        return tv.withaibuild.customiuizer.mods.utils.SecureQsReopener(Handler(application.mainLooper),
            { keyguard != null && !keyguard.isKeyguardLocked }, {
                val intent = Intent(GlobalActions.ACTION_PREFIX + "ExpandSettings").setPackage("com.android.systemui")
                application.sendBroadcast(intent)
            }).also { qsReopener = it }
    }

    private var mPctRef: WeakReference<TextView>? = null
    private var mPctOwnerRef: WeakReference<Any>? = null
    private var volumePctFeedback: VolumePercentageFeedback? = null
    private var pctValue = -1
    private var volumePctStream = -1

    private val mPct: TextView?
        get() = mPctRef?.get()

    private const val PCT_SOURCE_BRIGHTNESS = 2
    private const val PCT_SOURCE_VOLUME = 3

    /**
     * Volume percentage sits in the volume overlay, which can draw under the status bar. Its top
     * edge is the live statusBars inset, not a stored dp preference, so a custom status bar height
     * moves the next overlay instead of leaving the number inside the bar.
     */
    @JvmStatic
    internal fun resolveVolumePctTopMarginPx(statusBarBottomPx: Int): Int =
        statusBarBottomPx.coerceAtLeast(0)

    private fun statusBarBottomPx(view: View, supplied: WindowInsets? = view.rootWindowInsets): Int {
        val insets = supplied
            ?: view.context.getSystemService(WindowManager::class.java)
                ?.currentWindowMetrics?.windowInsets
        return maxOf(DynamicIslandStatusBarFade.measuredStatusBarBottomPx(),
            insets?.getInsetsIgnoringVisibility(WindowInsets.Type.statusBars())?.top ?: 0)
    }

    private fun applyPctTopMargin(pct: TextView, container: View, source: Int) {
        val lp = (pct.layoutParams as? FrameLayout.LayoutParams) ?: return
        val top = if (source == PCT_SOURCE_VOLUME) {
            resolveVolumePctTopMarginPx(statusBarBottomPx(container))
        } else {
            Math.round(
                MainModule.mPrefs.getInt("system_showpct_top", 28) *
                    pct.resources.displayMetrics.density
            )
        }
        if (lp.topMargin != top) {
            lp.topMargin = top
            pct.layoutParams = lp
        }
    }

    private fun ownedPct(owner: Any?, source: Int): TextView? {
        if (owner == null || mPctOwnerRef?.get() !== owner) return null
        return mPct?.takeIf { it.tag == source }
    }

    private fun initPct(container: ViewGroup, source: Int, context: Context, owner: Any): TextView {
        val res = context.resources
        var pct = mPct
        if (pct != null && (pct.parent !== container || ownedPct(owner, source) !== pct)) {
            removePct(pct)
            pct = null
        }
        if (pct == null) {
            pct = TextView(if (source == PCT_SOURCE_VOLUME) context else container.context)
            pct.setTextSize(TypedValue.COMPLEX_UNIT_SP, 40f)
            pct.gravity = Gravity.CENTER
            val density = res.displayMetrics.density
            val lp = FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT)
            lp.gravity = Gravity.CENTER_HORIZONTAL or Gravity.TOP
            pct.setPadding(Math.round(20 * density), Math.round(10 * density), Math.round(18 * density), Math.round(12 * density))
            pct.layoutParams = lp
            if (source == PCT_SOURCE_VOLUME) {
                val appearance = res.getIdentifier("TextAppearance.Toast", "style", "android")
                if (appearance != 0) pct.setTextAppearance(appearance)
            }
            try {
                val modRes = ModuleHelper.getModuleRes(context)
                pct.setTextColor(modRes.getColor(R.color.color_on_surface_variant, context.theme))
                pct.background = ResourcesCompat.getDrawable(modRes, R.drawable.input_background, context.theme)
            } catch (err: Throwable) {
                FatalErrors.rethrowIfFatal(err)
                XposedHelpers.log(err)
            }
            if (source == PCT_SOURCE_VOLUME) {
                pct.setTextSize(TypedValue.COMPLEX_UNIT_SP, 26f)
                pct.includeFontPadding = false
                pct.setSingleLine()
                pct.minWidth = Math.round(64 * density)
                pct.minHeight = Math.round(40 * density)
                pct.setPadding(Math.round(12 * density), Math.round(4 * density), Math.round(12 * density), Math.round(4 * density))
                // Use the plugin's own transient volume material and theme-aware text palette.
                val background = res.getIdentifier("miui_volume_dnd_toast_backgroud", "drawable", "miui.systemui.plugin")
                val color = res.getIdentifier("miui_dnd_toast_text_color", "color", "miui.systemui.plugin")
                if (background != 0 && color != 0) {
                    pct.background = context.getDrawable(background)
                    pct.setTextColor(res.getColorStateList(color, context.theme))
                }
                pct.setOnApplyWindowInsetsListener { view, insets ->
                    ModuleHelper.guarded(insets) {
                        val params = view.layoutParams as? FrameLayout.LayoutParams
                        val top = resolveVolumePctTopMarginPx(statusBarBottomPx(view, insets))
                        if (params != null && params.topMargin != top) {
                            params.topMargin = top
                            view.layoutParams = params
                        }
                        insets
                    }
                }
                if (MainModule.mPrefs.getStringAsInt(VolumePercentageFeedback.KEY, 0) == 1) {
                    volumePctFeedback = VolumePercentageFeedback(container.display?.displayId ?: 0)
                }
            }
            pct.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(view: View) = Unit
                override fun onViewDetachedFromWindow(view: View) {
                    if (mPctRef?.get() === view) {
                        view.visibility = View.GONE
                        mPctOwnerRef = null
                        volumePctFeedback?.close()
                        volumePctFeedback = null
                        // Keep the weak handle so replacement can remove this child after the
                        // parent's detach traversal, without adding another overlay on reattach.
                    }
                }
            })
            container.addView(pct)
            mPctRef = WeakReference(pct)
            mPctOwnerRef = WeakReference(owner)
            pctValue = -1
        }
        applyPctTopMargin(pct, container, source)
        pct.setTag(source)
        pct.visibility = View.GONE
        if (source == PCT_SOURCE_VOLUME) { pctValue = -1; volumePctStream = -1 }
        return pct
    }

    private fun removePct(mPctText: TextView?) {
        if (mPctText != null) {
            if (mPctRef?.get() === mPctText) {
                volumePctFeedback?.close()
                volumePctFeedback = null
            }
            mPctText.visibility = View.GONE
            (mPctText.parent as? ViewGroup)?.removeView(mPctText)
            if (mPctRef?.get() === mPctText) {
                mPctRef = null
                mPctOwnerRef = null
            }
        }
    }

    private fun removePct(owner: Any?, source: Int) {
        removePct(ownedPct(owner, source))
    }

    @JvmStatic
    fun BrightnessPctHook(lpparam: PackageReadyParam) {
        val loader = lpparam.classLoader
        val controller = XposedHelpers.findClass("com.android.systemui.controlcenter.policy.MiuiBrightnessController", loader)
        val slider = XposedHelpers.findClass("com.android.systemui.plugins.miui.controlcenter.ToggleSliderBase", loader)
        val brightnessUtils = XposedHelpers.findClass("com.android.systemui.controlcenter.policy.BrightnessUtils", loader)
        val gammaMaxField = XposedHelpers.findField(brightnessUtils, "GAMMA_SPACE_MAX")
        var gammaMax = 0
        val context = XposedHelpers.findField(controller, "mContext")
        val managerName = "com.android.systemui.controlcenter.phone.ControlPanelWindowManager"
        val windowView = XposedHelpers.findField(XposedHelpers.findClass(managerName, loader), "windowView")
        val intType = Int::class.javaPrimitiveType
        val boolType = Boolean::class.javaPrimitiveType
        val onStart = controller.getDeclaredMethod("onStart", intType)
        val onStop = controller.getDeclaredMethod("onStop", intType)
        val onChanged = controller.getDeclaredMethod("onChanged", slider, boolType, boolType, intType, boolType)

        fun updateBrightness(pct: TextView, level: Int) {
            val percent = level.coerceIn(0, gammaMax) * 100 / gammaMax
            if (pctValue == percent) return
            pctValue = percent
            pct.text = "$percent%"
        }

        val start = object : MethodHook() {
            override fun after(callback: AfterHookCallback) {
                if (callback.getThrowable() != null) return
                val owner = callback.getThisObject() ?: return
                val manager = ModuleHelper.getDepInstance(loader, managerName) ?: return
                val window = windowView.get(manager) ?: return
                val container = XposedHelpers.callMethod(window, "getView") as? ViewGroup ?: return
                // Reading the static field initializes BrightnessUtils, which can require the host Application.
                if (gammaMax == 0) {
                    val max = gammaMaxField.getInt(null)
                    if (max <= 0) return
                    gammaMax = max
                }
                val pct = initPct(container, PCT_SOURCE_BRIGHTNESS, context.get(owner) as Context, owner)
                updateBrightness(pct, callback.getArg(0) as Int)
                pct.visibility = View.VISIBLE
            }
        }
        val changed = object : MethodHook() {
            override fun after(callback: AfterHookCallback) {
                if (callback.getThrowable() != null) return
                val pct = ownedPct(callback.getThisObject(), PCT_SOURCE_BRIGHTNESS) ?: return
                updateBrightness(pct, callback.getArg(3) as Int)
            }
        }
        val stop = object : MethodHook() {
            override fun after(callback: AfterHookCallback) {
                removePct(callback.getThisObject(), PCT_SOURCE_BRIGHTNESS)
            }
        }
        check(PreparedHookBatch().install(listOf(onStart to start, onChanged to changed, onStop to stop)).isActive)
    }

    @JvmStatic
    fun ShowVolumePctHook(pluginLoader: ClassLoader) {
        val MiuiVolumeDialogImpl = XposedHelpers.findClassIfExists("com.android.systemui.miui.volume.MiuiVolumeDialogImpl", pluginLoader) ?: return
        val listenerClass = XposedHelpers.findClassIfExists("com.android.systemui.miui.volume.MiuiVolumeDialogImpl\$VolumeSeekBarChangeListener", pluginLoader) ?: return
        val ownerField = XposedHelpers.findFieldIfExists(listenerClass, "this\$0") ?: return
        if (!MiuiVolumeDialogImpl.isAssignableFrom(ownerField.type)) return
        val dialogView = XposedHelpers.findField(MiuiVolumeDialogImpl, "mDialogView")
        val columns = XposedHelpers.findField(MiuiVolumeDialogImpl, "mColumns")
        val progressHook = VolumePercentageProgressHook(ownerField)
        val slider = XposedHelpers.findField(progressHook.columnType, "slider")
        ModuleHelper.findAndHookMethod(MiuiVolumeDialogImpl, "showVolumeDialogH", Int::class.javaPrimitiveType!!, object : MethodHook() {
            override fun after(callback: AfterHookCallback) {
                if (callback.getThrowable() != null) return
                val owner = callback.getThisObject() ?: return
                val mDialogView = dialogView.get(owner) as View
                val windowView = mDialogView.parent as? ViewGroup ?: return
                progressHook.clearTracking()
                val pct = initPct(windowView, PCT_SOURCE_VOLUME, mDialogView.context, owner)
                // Native state can be unchanged on show, so no SeekBar callback is guaranteed.
                for (column in (columns.get(owner) as? List<*>).orEmpty()) {
                    if (column != null) (slider.get(column) as? SeekBar)?.let {
                        progressHook.update(pct, owner, column, it)
                    }
                }
            }
        })

        ModuleHelper.findAndHookMethod(MiuiVolumeDialogImpl, "dismissH", Int::class.javaPrimitiveType!!, VolumePercentageDismissHook())

        ModuleHelper.findAndHookMethod(listenerClass, "onProgressChanged", SeekBar::class.java,
            Int::class.javaPrimitiveType, Boolean::class.javaPrimitiveType, progressHook)
        for (event in listOf("onStartTrackingTouch", "onStopTrackingTouch")) {
            ModuleHelper.findAndHookMethod(listenerClass, event, SeekBar::class.java, object : MethodHook() {
                override fun after(callback: AfterHookCallback) {
                    if (callback.getThrowable() == null) callback.getThisObject()?.let {
                        progressHook.track(it, event == "onStartTrackingTouch")
                    }
                }
            })
        }
        ModuleHelper.findAndHookMethod(MiuiVolumeDialogImpl, "updateColumnH", progressHook.columnType,
            object : MethodHook() {
                override fun after(callback: AfterHookCallback) = ModuleHelper.guarded {
                    if (callback.getThrowable() != null) return@guarded
                    val owner = callback.getThisObject() ?: return@guarded
                    val pct = ownedPct(owner, PCT_SOURCE_VOLUME) ?: return@guarded
                    val column = callback.getArg(0) ?: return@guarded
                    val seekBar = slider.get(column) as? SeekBar ?: return@guarded
                    progressHook.update(pct, owner, column, seekBar)
                }
            })
        ModuleHelper.findAndHookMethod(MiuiVolumeDialogImpl, "destroy", object : MethodHook() {
            override fun before(callback: BeforeHookCallback) { removePct(callback.getThisObject(), PCT_SOURCE_VOLUME) }
        })
    }

    internal class VolumePercentageDismissHook : MethodHook() {
        override fun after(callback: AfterHookCallback) {
            if (callback.getThrowable() == null && !XposedHelpers.getBooleanField(callback.getThisObject(), "mShowing")) {
                removePct(callback.getThisObject(), PCT_SOURCE_VOLUME)
            }
        }
    }

    internal class VolumePercentageProgressHook(private val ownerField: Field) : MethodHook() {
        private val columnField = XposedHelpers.findField(ownerField.declaringClass, "mColumn")
        val columnType: Class<*> = columnField.type
        private val stateField = XposedHelpers.findField(columnType, "ss")
        private val streamField = XposedHelpers.findField(columnType, "stream")
        private val animField = XposedHelpers.findField(columnType, "anim")
        private val targetField = XposedHelpers.findField(columnType, "animTargetProgress")
        private val minimumField = XposedHelpers.findField(stateField.type, "levelMin")
        private val levelField = XposedHelpers.findField(stateField.type, "level")
        private val activeField = XposedHelpers.findField(ownerField.type, "mActiveStream")
        private var tracking = WeakReference<Any>(null)

        fun clearTracking() { tracking.clear() }
        fun track(listener: Any, started: Boolean) {
            val owner = ownerField.get(listener) ?: return
            if (ownedPct(owner, PCT_SOURCE_VOLUME) == null) return
            val column = columnField.get(listener) ?: return
            if (started) tracking = WeakReference(column)
            else if (tracking.get() === column) tracking.clear()
        }

        override fun after(callback: AfterHookCallback) {
            if (callback.getThrowable() != null) return
            val listener = callback.getThisObject() ?: return
            val owner = ownerField.get(listener) ?: return
            val pct = ownedPct(owner, PCT_SOURCE_VOLUME) ?: return
            val column = columnField.get(listener) ?: return
            val userProgress = if (callback.getArg(2) == true) callback.getArg(1) as Int else null
            update(pct, owner, column, callback.getArg(0) as SeekBar, userProgress)
        }

        fun update(pct: TextView, owner: Any, column: Any, seekBar: SeekBar, userProgress: Int? = null) {
            val stream = streamField.getInt(column)
            if (stream == 10) return
            val dragged = tracking.get()
            if (userProgress == null && (if (dragged != null) dragged !== column else stream != activeField.getInt(owner))) return
            val ss = stateField.get(column) ?: return
            val currentLevel = userProgress ?: if ((animField.get(column) as? ObjectAnimator)?.isRunning == true) targetField.getInt(column)
                else levelField.getInt(ss) * 1000
            val levelMin = minimumField.getInt(ss)
            var adjustedLevel = currentLevel
            if (levelMin > 0 && adjustedLevel < levelMin * 1000) {
                adjustedLevel = levelMin * 1000
            }
            val max = seekBar.max
            val maxLevel = max / 1000
            if (maxLevel <= 0) {
                pct.visibility = View.GONE
                volumePctFeedback?.release()
                pctValue = -1
                return
            }
            adjustedLevel = adjustedLevel.coerceIn(0, max)
            if (adjustedLevel != 0) {
                val i3 = maxLevel - 1
                adjustedLevel = if (adjustedLevel == max) maxLevel else ((adjustedLevel.toFloat() / max) * i3).toInt() + 1
            }
            val percent = (adjustedLevel * 100) / maxLevel
            if (pctValue == percent && volumePctStream == stream) {
                // No new text, layout or animation for repeated animation frames. A preempted
                // or expired external surface still exposes the already prepared native hint.
                if (pct.visibility == View.GONE && volumePctFeedback?.isPresented() != true) {
                    volumePctFeedback?.release()
                    pct.visibility = View.VISIBLE
                }
                return
            }
            pctValue = percent
            volumePctStream = stream
            val text = "$percent%"
            if (pct.text.toString() != text) pct.text = text
            val accepted = ModuleHelper.guarded(false) { volumePctFeedback?.update(text, stream) == true }
            pct.visibility = if (accepted) View.GONE else View.VISIBLE
        }
    }

    @JvmStatic
    fun HideSafeVolumeDlgHook(lpparam: PackageReadyParam) {
        val workerClass = XposedHelpers.findClass(
            "com.android.systemui.volume.VolumeDialogControllerImpl\$W", lpparam.classLoader,
        )
        val hook = SafeVolumeWarningHook(workerClass)
        ModuleHelper.findAndHookMethod(workerClass, "handleMessage", Message::class.java, hook)
    }

    internal class SafeVolumeWarningHook(workerClass: Class<*>) : MethodHook() {
        // Resolve only against this host ClassLoader, before installing any callback.
        private val ownerField = workerClass.getDeclaredField("this\$0").apply { isAccessible = true }
        private val warningField = ownerField.type.getDeclaredField("mShowSafetyWarning").apply { isAccessible = true }
        private val audioField = ownerField.type.getDeclaredField("mAudio").apply { isAccessible = true }
        private val disableWarning = audioField.type.getDeclaredMethod("disableSafeMediaVolume").apply { isAccessible = true }

        override fun intercept(chain: XposedInterface.Chain): Any? {
            val acknowledged = ModuleHelper.guarded(false) {
                val message = chain.getArg(0) as? Message ?: return@guarded false
                // A14 host W: 14 = SHOW_SAFETY_WARNING; 17 = SHOW_CSD_WARNING stays native.
                if (message.what != 14) return@guarded false
                val owner = ownerField.get(chain.thisObject) ?: return@guarded false
                if (!warningField.getBoolean(owner)) return@guarded false
                val audio = audioField.get(owner) ?: return@guarded false
                // Acknowledge each re-armed warning, including native pending-volume replay.
                // Leave the native gate intact so a service/permission failure can show its dialog.
                disableWarning.invoke(audio)
                true
            }
            return if (acknowledged) null else chain.proceed()
        }
    }

    @JvmStatic
    fun LongClickTileOpenInFreeFormHook(lpparam: PackageReadyParam) {
        val tile = XposedHelpers.findClass("com.android.systemui.qs.tileimpl.QSTileImpl", lpparam.classLoader)
        val utils = XposedHelpers.findClass("com.android.systemui.controlcenter.utils.ControlCenterUtils", lpparam.classLoader)
        val click = tile.getDeclaredMethod("handleLongClick", View::class.java)
        val context = XposedHelpers.findField(tile, "mContext")
        val split = utils.getDeclaredMethod("getSettingsSplitIntent", Context::class.java, Intent::class.java)
        check(split.returnType == Intent::class.java)
        val scope = NotificationLaunchScope<Context>()
        val state = object : ModuleHelper.PreferenceObserver {
            @Volatile var enabled = false
            override fun onChange(key: String?) {
                if (key == null || key == "system_cc_freeform_when_longclick")
                    enabled = MainModule.mPrefs.getBoolean("system_cc_freeform_when_longclick")
            }
        }
        val longClick = object : MethodHook() {
            override fun intercept(chain: XposedInterface.Chain): Any? {
                if (!state.enabled) return chain.proceed()
                val owner = ModuleHelper.guarded<Context?>(null) { context.get(chain.thisObject) as? Context }
                return scope.within(owner) { chain.proceed() }
            }
        }
        // The tile already resolved this intent. Bluetooth, hotspot and Wi-Fi also use
        // this helper outside long clicks and must never arm a freeform request.
        val resolved = object : MethodHook() {
            override fun intercept(chain: XposedInterface.Chain): Any? {
                val result = chain.proceed()
                val owner = scope.consumeIf { it === chain.getArg(0) } ?: return result
                if (!state.enabled || result !is Intent) return result
                ModuleHelper.guarded {
                    val component = result.component ?: return@guarded
                    if (result.action?.startsWith("android.settings") == true ||
                        ProcessManager.getForegroundInfo()?.mForegroundPackageName == "com.miui.home") return@guarded
                    owner.sendBroadcast(FreeformRequest.intent(component, ModuleHelper.getUserId()))
                }
                return result
            }
        }
        check(PreparedHookBatch().install(listOf(click to longClick, split to resolved)).isActive)
        ModuleHelper.observePreferenceChange(state)
        state.onChange(null)
    }

    @JvmStatic
    fun CollapseCCAfterClickHook(lpparam: PackageReadyParam) {
        val tileClass=XposedHelpers.findClass("com.android.systemui.qs.tileimpl.QSTileImpl",lpparam.classLoader)
        // A14 click arms this native one-shot before queuing handleClick. The
        // refresh path consumes it only when state changes; callbacks and explicit
        // showStateMessage calls also carry accessibility / unrelated feedback.
        val click=tileClass.getDeclaredMethod("click",View::class.java)
        val pending=XposedHelpers.findField(tileClass,"mPendingShowStateMessage")
        val event=XposedHelpers.findField(tileClass,"mClickEventId")
        check(pending.type==Boolean::class.javaPrimitiveType && event.type==Int::class.javaPrimitiveType)
        fun collapses(tile: Any?): Boolean {
            val state=XposedHelpers.callMethod(tile,"getState")
            return XposedHelpers.getIntField(state,"state")!=0 && XposedHelpers.callMethod(tile,"getTileSpec")!="edit"
        }
        val collapse=object : MethodHook() {
            override fun after(callback: AfterHookCallback) = ModuleHelper.guarded {
                val tile=callback.getThisObject()
                if (callback.getThrowable()==null && collapses(tile)) {
                    val id=event.getInt(tile)
                    val host=XposedHelpers.getObjectField(tile,"mHost")
                    XposedHelpers.callMethod(host,"collapsePanels")
                    // A failed collapse leaves native feedback armed. Never
                    // disarm a newer click if collapse reentered native input.
                    if(event.getInt(tile)==id) pending.setBoolean(tile,false)
                }
            }
        }
        check(PreparedHookBatch().install(listOf(click to collapse)).isActive)
    }

    @JvmStatic
    fun SwitchCCAndNotificationHook(lpparam: PackageReadyParam) {
        val loader = lpparam.classLoader
        val barClass = XposedHelpers.findClass("com.android.systemui.statusbar.phone.MiuiPhoneStatusBarView", loader)
        val managerClass = XposedHelpers.findClass("com.android.systemui.controlcenter.phone.ControlPanelWindowManager", loader)
        val handleEvent = barClass.getDeclaredMethod("handleEvent", MotionEvent::class.java)
        val dispatchEvent = managerClass.getDeclaredMethod("dispatchToControlPanel", MotionEvent::class.java, Float::class.javaPrimitiveType)
        val barUsesControlCenter = barClass.getDeclaredField("mUseControlCenter").apply { isAccessible = true }
        val motionToControlCenter = barClass.getDeclaredField("mMotionToControlCenter").apply { isAccessible = true }
        val added = managerClass.getDeclaredField("added").apply { isAccessible = true }
        val controller = managerClass.getDeclaredField("controlCenterController").apply { isAccessible = true }
        val useControlCenter = controller.type.getDeclaredField("useControlCenter").apply { isAccessible = true }
        val downX = managerClass.getDeclaredField("downX").apply { isAccessible = true }
        val window = managerClass.getDeclaredField("windowView").apply { isAccessible = true }
        val handleMotionEvent = window.type.getMethod("handleMotionEvent", MotionEvent::class.java, Boolean::class.javaPrimitiveType)

        class DownDispatch(val event: MotionEvent) { var accepted = false }
        val activeDown = ThreadLocal<DownDispatch>()

        val statusBar = object : MethodHook() {
            override fun intercept(chain: XposedInterface.Chain): Any? {
                val event = chain.getArg(0) as? MotionEvent ?: return chain.proceed()
                if (event.actionMasked != MotionEvent.ACTION_DOWN) return chain.proceed()
                val bar = chain.thisObject as View
                val fromLeft = ModuleHelper.guarded<Boolean?>(null) {
                    if (!barUsesControlCenter.getBoolean(bar)) return@guarded null
                    // The ROM only sets this latch on a right DOWN. Seed it for a left DOWN
                    // so the original still processes focused notifications and owns UP/CANCEL.
                    (event.rawX < bar.width / 2f).also { if (it) motionToControlCenter.setBoolean(bar, true) }
                }
                if (fromLeft == null) return chain.proceed()

                // The native status bar returns its latch, ignoring the manager's dispatch result.
                val down = if (fromLeft) DownDispatch(event) else null
                val previous = activeDown.get()
                activeDown.set(down)
                var accepted = false
                try {
                    accepted = chain.proceed() == true && down?.accepted == true
                    return accepted
                } finally {
                    if (previous == null) activeDown.remove() else activeDown.set(previous)
                    if (!accepted) ModuleHelper.guarded { motionToControlCenter.setBoolean(bar, false) }
                }
            }
        }
        val windowManager = object : MethodHook() {
            override fun intercept(chain: XposedInterface.Chain): Any? = ModuleHelper.guarded(false) {
                val manager = chain.thisObject
                if (!added.getBoolean(manager) || !useControlCenter.getBoolean(controller.get(manager))) return@guarded false
                val event = chain.getArg(0) as MotionEvent
                val isDown = event.actionMasked == MotionEvent.ACTION_DOWN
                val startX = if (isDown) {
                    event.rawX.also { downX.setFloat(manager, it) }
                } else {
                    downX.getFloat(manager)
                }
                val width = chain.getArg(1) as Float
                val fromLeft = startX < width / 2f
                if (!fromLeft) return@guarded false
                val view = window.get(manager) ?: return@guarded false
                val accepted = handleMotionEvent.invoke(view, event, true) as Boolean
                if (accepted && isDown) {
                    val down = activeDown.get()
                    if (down?.event === event) down.accepted = true
                }
                accepted
            }
        }
        check(PreparedHookBatch().install(listOf(handleEvent to statusBar, dispatchEvent to windowManager)).isActive)
    }

}
