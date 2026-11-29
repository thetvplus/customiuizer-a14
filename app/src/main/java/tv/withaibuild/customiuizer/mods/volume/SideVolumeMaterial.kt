package tv.withaibuild.customiuizer.mods.volume

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.view.View
import java.lang.reflect.Method
import tv.withaibuild.customiuizer.mods.utils.HookerClassHelper.AfterHookCallback
import tv.withaibuild.customiuizer.mods.utils.HookerClassHelper.BeforeHookCallback
import tv.withaibuild.customiuizer.mods.utils.HookerClassHelper.MethodHook
import tv.withaibuild.customiuizer.mods.utils.ModuleHelper
import tv.withaibuild.customiuizer.mods.utils.PreparedHookBatch
import tv.withaibuild.customiuizer.mods.utils.ResourceHooks
import tv.withaibuild.customiuizer.mods.utils.XposedHelpers
import kotlin.math.roundToInt

/** Uses the plugin's local backdrop for the folded column and ringer shortcuts. */
internal object SideVolumeMaterial {
    const val KEY = "system_side_volume_blur"
    const val DEFAULT = -1
    private const val PACKAGE = "com.android.systemui.miui.volume."
    private const val DRAWABLE_RADIUS = "customiuizer_side_volume_drawable_radius"
    private val backgroundTag = ResourceHooks.getFakeResId("side_volume_original_background")
    private val miBlurTag = ResourceHooks.getFakeResId("side_volume_original_mi_blur")
    private val noBlendColors = intArrayOf()

    private class BackgroundState(var original: Drawable) {
        val transparent = ColorDrawable(Color.TRANSPARENT)
    }

    private data class MiBlurState(val mode: Int, val radius: Int, val appliedRadius: Int)

    // Full strength uses the same native material as the default selection.
    fun overridesNative(value: Int) = value in 0 until 100

    internal fun scaledRadius(nativeRadius: Int, percent: Int): Int =
        if (percent == 0 || nativeRadius <= 0) 0
        else (nativeRadius * (percent / 100f)).roundToInt().coerceAtLeast(1)

    fun install(loader: ClassLoader, percent: Int) {
        if (!overridesNative(percent)) return
        val util = XposedHelpers.findClass(PACKAGE + "Util", loader)
        val blurView = XposedHelpers.findClass(PACKAGE + "widget.VolumeBlurFrameLayout", loader)
        val entries = mutableListOf<Pair<Method, MethodHook>>()
        prepareWindowDrawableHook(util, loader, percent)?.let(entries::add)
        prepareMiViewBlurHook(util, loader, blurView, percent)?.let(entries::add)
        if (percent == 0) {
            val setEnabled = blurView.getMethod("setBlurEnabled", Boolean::class.javaPrimitiveType)
            entries += setEnabled to object : MethodHook() {
                override fun before(callback: BeforeHookCallback) {
                    if (blurView.isInstance(callback.getThisObject()) && callback.getArg(0) == true) {
                        callback.getArgs()[0] = false
                    }
                }
            }
            prepareTransparentBackgroundHooks(loader, entries)
        }
        PreparedHookBatch().install(entries)
    }

    private fun prepareMiViewBlurHook(
        util: Class<*>, loader: ClassLoader, blurView: Class<*>, percent: Int
    ): Pair<Method, MethodHook>? {
        val blend = XposedHelpers.findMethodExactIfExists(util, "setMiViewBlurAndBlendColor", View::class.java,
            Boolean::class.javaPrimitiveType, Context::class.java, Int::class.javaPrimitiveType,
            IntArray::class.java, Boolean::class.javaPrimitiveType) ?: return null
        if (percent == 0) {
            val compat = XposedHelpers.findClassIfExists("miui.systemui.util.MiBlurCompat", loader) ?: return null
            val setViewMode = XposedHelpers.findMethodExactIfExists(compat, "setMiViewBlurModeCompat", View::class.java,
                Int::class.javaPrimitiveType) ?: return null
            val setColors = XposedHelpers.findMethodExactIfExists(compat, "setMiBackgroundBlendColors",
                View::class.java, IntArray::class.java) ?: return null
            return blend to object : MethodHook() {
                override fun after(callback: AfterHookCallback) {
                    if (callback.getThrowable() != null || callback.getArg(1) != false || callback.getArg(3) != 1) return
                    val view = callback.getArg(0) as? View ?: return
                    if (!blurView.isInstance(view.parent)) return
                    // The original update also prepares the view's rounded outline.
                    setViewMode.invoke(null, view, 0)
                    setColors.invoke(null, view, noBlendColors)
                }
            }
        }

        val dialog = XposedHelpers.findClassIfExists(PACKAGE + "MiuiVolumeDialogView", loader) ?: return null
        val motion = XposedHelpers.findFieldIfExists(dialog, "mMotion") ?: return null
        val samplerRadius = XposedHelpers.findFieldIfExists(motion.type, "mBlurRadius") ?: return null
        if (samplerRadius.type != Int::class.javaPrimitiveType) return null
        val viewType = View::class.java
        val getMode = XposedHelpers.findMethodExactIfExists(viewType, "getMiBackgroundBlurMode") ?: return null
        val getRadius = XposedHelpers.findMethodExactIfExists(viewType, "getMiBackgroundBlurRadius") ?: return null
        val setMode = XposedHelpers.findMethodExactIfExists(viewType, "setMiBackgroundBlurMode",
            Int::class.javaPrimitiveType) ?: return null
        val setRadius = XposedHelpers.findMethodExactIfExists(viewType, "setMiBackgroundBlurRadius",
            Int::class.javaPrimitiveType) ?: return null
        return blend to object : MethodHook() {
            override fun after(callback: AfterHookCallback) {
                if (callback.getThrowable() != null || callback.getArg(3) != 1) return
                val view = callback.getArg(0) as? View ?: return
                if (!blurView.isInstance(view.parent)) return
                val saved = view.getTag(miBlurTag) as? MiBlurState
                if (callback.getArg(1) == true && saved == null) return
                val mode = getMode.invoke(view) as? Int ?: return
                val radius = getRadius.invoke(view) as? Int ?: return
                val owned = saved != null && mode == 1 && radius == saved.appliedRadius
                if (callback.getArg(1) == true) {
                    view.setTag(miBlurTag, null)
                    if (saved != null && owned) {
                        if (saved.mode != mode) setMode.invoke(view, saved.mode)
                        if (saved.radius != radius) setRadius.invoke(view, saved.radius)
                    }
                    return
                }
                if (owned || mode !in 0..1) return
                var owner = view.parent
                while (owner != null && !dialog.isInstance(owner)) owner = owner.parent
                val motionOwner = owner?.let { motion.get(it) } ?: return
                // Use the ROM's folded sampling radius and leave the shared window sampler alone.
                val nativeRadius = if (mode == 1 && radius > 0) radius else samplerRadius.getInt(motionOwner)
                if (nativeRadius <= 0) return
                val target = scaledRadius(nativeRadius, percent)
                if (mode == 1 && radius == target) return
                if (radius != target) setRadius.invoke(view, target)
                if (mode != 1) setMode.invoke(view, 1)
                view.setTag(miBlurTag, MiBlurState(mode, radius, target))
            }
        }
    }

    private fun prepareWindowDrawableHook(util: Class<*>, loader: ClassLoader, percent: Int): Pair<Method, MethodHook>? {
        val method = XposedHelpers.findMethodExactIfExists(util, "setViewBlurForS", View::class.java,
            Context::class.java, Boolean::class.javaPrimitiveType, Boolean::class.javaPrimitiveType) ?: return null
        if (percent == 0) return method to object : MethodHook() {
            override fun before(callback: BeforeHookCallback) {
                if (callback.getArg(2) != false) return
                val view = callback.getArg(0) as? View ?: return
                setTransparentBackground(view, true)
                callback.returnAndSkip(null)
            }

            override fun after(callback: AfterHookCallback) {
                if (callback.getThrowable() == null && !callback.isSkipped) {
                    setTransparentBackground(callback.getArg(0) as? View, false)
                }
            }
        }
        val drawable = XposedHelpers.findClassIfExists(
            "com.android.internal.graphics.drawable.BackgroundBlurDrawable", loader
        ) ?: return null
        val getRadius = XposedHelpers.findFieldIfExists(drawable, "mBlurRadius") ?: return null
        val setRadius = XposedHelpers.findMethodExactIfExists(drawable, "setBlurRadius", Int::class.javaPrimitiveType)
            ?: return null
        return method to object : MethodHook() {
            override fun after(callback: AfterHookCallback) {
                if (callback.getThrowable() != null || callback.getArg(2) != false) return
                val background = (callback.getArg(0) as? View)?.background
                if (!drawable.isInstance(background)) return
                val nativeRadius = getRadius.getInt(background)
                if (XposedHelpers.getAdditionalInstanceField(background, DRAWABLE_RADIUS) == nativeRadius) return
                val radius = scaledRadius(nativeRadius, percent)
                if (nativeRadius != radius) {
                    setRadius.invoke(background, radius)
                    XposedHelpers.setAdditionalInstanceField(background, DRAWABLE_RADIUS, radius)
                }
            }
        }
    }

    private fun prepareTransparentBackgroundHooks(loader: ClassLoader, entries: MutableList<Pair<Method, MethodHook>>) {
        val dialog = XposedHelpers.findClass(PACKAGE + "MiuiVolumeDialogImpl", loader)
        val column = XposedHelpers.findClass(PACKAGE + "MiuiVolumeDialogImpl\$VolumeColumn", loader)
        val backgrounds = ColumnBackgrounds(dialog, column)
        val update = XposedHelpers.findMethodExact(dialog, "updateColumnH", column)
        val updateTemp = XposedHelpers.findMethodExact(dialog, "updateTempColumnH",
            Boolean::class.javaPrimitiveType, Boolean::class.javaPrimitiveType)
        entries += update to afterNative(backgrounds::updateAll)
        entries += updateTemp to afterNative(backgrounds::updateTemp)
        val buttons = XposedHelpers.findClass(PACKAGE + "MiuiRingerModeLayout\$RingerButtonHelper", loader)
        val buttonsExpanded = XposedHelpers.findField(buttons, "mExpanded")
        val buttonBlur = XposedHelpers.findField(buttons, "mBlurView")
        val buttonFace = XposedHelpers.findField(buttons, "mStandardView")
        val updateButton = afterNative { owner ->
            val transparent = !buttonsExpanded.getBoolean(owner)
            setTransparentBackground(buttonBlur.get(owner) as? View, transparent)
            setTransparentBackground(buttonFace.get(owner) as? View, transparent)
        }
        entries += XposedHelpers.findMethodExact(buttons, "onExpanded", Boolean::class.javaPrimitiveType) to updateButton
        entries += buttons.getDeclaredMethod("updateState").apply { isAccessible = true } to updateButton
    }

    internal class ColumnBackgrounds(dialog: Class<*>, column: Class<*>) {
        private val expanded = XposedHelpers.findField(dialog, "mExpanded")
        private val columns = XposedHelpers.findField(dialog, "mColumns")
        private val temp = XposedHelpers.findField(dialog, "mTempColumn")
        private val tempContainer = XposedHelpers.findFieldIfExists(dialog, "mTempColumnContainer")
        private val columnView = XposedHelpers.findField(column, "view")
        private val slider = XposedHelpers.findField(column, "slider")

        fun updateAll(owner: Any) {
            val transparent = !expanded.getBoolean(owner)
            val all = columns.get(owner) as? List<*> ?: return
            for (i in all.indices) updateColumn(all[i], transparent)
            updateColumn(temp.get(owner), transparent)
            // updateExpandedH sets the container's own background before calling updateColumnH.
            setTransparentBackground(tempContainer?.get(owner) as? View, transparent)
        }

        fun updateTemp(owner: Any) {
            updateColumn(temp.get(owner), !expanded.getBoolean(owner))
        }

        private fun updateColumn(column: Any?, transparent: Boolean) {
            if (column == null) return
            setTransparentBackground(columnView.get(column) as? View, transparent)
            setTransparentBackground(slider.get(column) as? View, transparent)
        }
    }

    private fun afterNative(apply: (Any) -> Unit) = object : MethodHook() {
        override fun after(callback: AfterHookCallback) {
            if (callback.getThrowable() != null) return
            callback.getThisObject()?.let(apply)
        }
    }

    internal fun setTransparentBackground(view: View?, transparent: Boolean) {
        if (view == null) return
        val current = view.background
        val saved = view.getTag(backgroundTag) as? BackgroundState
        if (transparent) {
            if (current == null) return
            val state = saved ?: BackgroundState(current).also { view.setTag(backgroundTag, it) }
            if (current === state.transparent) return
            state.original = current
            view.background = state.transparent
        } else if (saved != null) {
            view.setTag(backgroundTag, null)
            if (current === saved.transparent) view.background = saved.original
        }
    }
}
