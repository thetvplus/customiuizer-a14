package tv.withaibuild.customiuizer.mods.volume

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.ColorFilter
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import java.lang.ref.WeakReference
import java.lang.reflect.Field
import java.lang.reflect.Method
import tv.withaibuild.customiuizer.mods.utils.FatalErrors
import tv.withaibuild.customiuizer.mods.utils.HookerClassHelper.AfterHookCallback
import tv.withaibuild.customiuizer.mods.utils.HookerClassHelper.BeforeHookCallback
import tv.withaibuild.customiuizer.mods.utils.HookerClassHelper.MethodHook
import tv.withaibuild.customiuizer.mods.utils.ModuleHelper
import tv.withaibuild.customiuizer.mods.utils.XposedHelpers

internal object VolumeModeButtons {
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

    private const val VOLUME_MODE_BUTTON_STATE_FIELD_NAME = "mState"

    /**
     * Resolves the ROM helper's active-state field once when the plugin ClassLoader is installed.
     * The resolved [Field] is captured as prepared/cold state so the hot [updateState] callback
     * can call [Field.getBoolean] directly without field discovery. If the field cannot be found
     * or is not a boolean, color styling fails open and the ROM owns the inactive appearance.
     */
    private fun resolveVolumeModeButtonStateField(pluginLoader: ClassLoader): Field? {
        val helperClassName =
            "com.android.systemui.miui.volume.MiuiRingerModeLayout\$RingerButtonHelper"

        return try {
            val helperClass = XposedHelpers.findClassIfExists(helperClassName, pluginLoader)
                ?: return null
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
    fun install(pluginLoader: ClassLoader, classicVolumeInstalled: Boolean) {
        val footerClass = XposedHelpers.findClass("com.android.systemui.miui.volume.MiuiVolumeDialogView", pluginLoader)
        val footerMode = XposedHelpers.findField(footerClass, "mRingerModeLayout")
        footerClass.getDeclaredMethod("updateFooterVisibility", Boolean::class.javaPrimitiveType)
            .also { require(it.returnType == Void.TYPE) }
        val isExpanded = footerClass.getMethod("isExpanded")
        val stateGroupClass = XposedHelpers.findClass("com.android.systemui.miui.ViewStateGroup", pluginLoader)
        stateGroupClass.getDeclaredMethod("apply", ViewGroup::class.java)
            .also { require(it.returnType == Void.TYPE) }
        VolumeModeButtonPreferences.install()
        val mainHandler = Handler(Looper.getMainLooper())

        val mStateField = resolveVolumeModeButtonStateField(pluginLoader)
        if (mStateField == null) {
            XposedHelpers.log("VolumeModeButtonColors: mState field not resolved; color styling disabled")
        }

        val helperClassName =
            "com.android.systemui.miui.volume.MiuiRingerModeLayout\$RingerButtonHelper"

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
                    callback.getArgs()[colorsIndex] = colors
                    if (background) owner.backgroundBlended = true else owner.iconBlended = true
                }
            }
        }
        if (mStateField != null && VolumeModeButtonPreferences.colors?.enabled == true) {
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
                val snapshot = VolumeModeButtonPreferences.visibilitySnapshot(classicVolumeInstalled) ?: return@guarded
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
                    applyVolumeModeSharedVisibility(sharedState, snapshot.hideMute, snapshot.hideDnd, classicVolumeInstalled)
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
                colorState.snapshot = VolumeModeButtonPreferences.colors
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
                val layout = try {
                    callback.getArgs().getOrNull(0) as? View
                } catch (oom: OutOfMemoryError) {
                    throw oom
                } catch (t: Throwable) {
                    FatalErrors.rethrowIfFatal(t)
                    null
                }
                val root = try {
                    callback.getArgs().getOrNull(1) as? View
                } catch (oom: OutOfMemoryError) {
                    throw oom
                } catch (t: Throwable) {
                    FatalErrors.rethrowIfFatal(t)
                    null
                }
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
                        if (!VolumeModeButtonPreferences.affectsVisibility(key)) return
                        mainHandler.post {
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

        ModuleHelper.hookAllConstructors(
            helperClassName,
            pluginLoader,
            constructorHook
        )
        ModuleHelper.hookAllMethods(
            helperClassName,
            pluginLoader,
            "updateState",
            updateStateHook
        )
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
                    val snapshot = VolumeModeButtonPreferences.visibilitySnapshot(classicVolumeInstalled) ?: return@guarded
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
                    if (callback.getThrowable() != null) return@guarded
                    val snapshot = VolumeModeButtonPreferences.visibilitySnapshot(classicVolumeInstalled) ?: return@guarded
                    val state = XposedHelpers.getAdditionalInstanceField(
                        footerMode.get(callback.getThisObject()), VOLUME_MODE_SHARED_VISIBILITY_STATE_FIELD
                    ) as? VolumeModeSharedVisibilityState ?: return@guarded
                    state.expanded = isExpanded.invoke(callback.getThisObject()) as Boolean
                    applyVolumeModeSharedVisibility(state, snapshot.hideMute, snapshot.hideDnd, classicVolumeInstalled, layoutNativeWritten = true)
                }
            }
        )
    }

    private fun applyVolumeModeSharedVisibility(
        state: VolumeModeSharedVisibilityState,
        hideMute: Boolean,
        hideDnd: Boolean,
        classicVolumeInstalled: Boolean,
        layoutNativeWritten: Boolean = false
    ) {
        val layout = state.layoutRef.get() ?: return
        if (layoutNativeWritten) {
            state.layoutOwnership.romVisibility = layout.visibility
            state.layoutOwnership.customHidden = false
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
}
