package tv.withaibuild.customiuizer.mods.volume

import android.view.View
import io.github.libxposed.api.XposedInterface
import java.lang.reflect.Method
import tv.withaibuild.customiuizer.mods.utils.CallbackGuard
import tv.withaibuild.customiuizer.mods.utils.HookerClassHelper.AfterHookCallback
import tv.withaibuild.customiuizer.mods.utils.HookerClassHelper.MethodHook
import tv.withaibuild.customiuizer.mods.utils.XposedHelpers

/** The plugin's window-drawable path for intermediate folded blur strengths. */
internal object SideVolumeWindowBlur {
    private const val DRAWABLE_RADIUS = "customiuizer_side_volume_drawable_radius"

    fun prepare(
        render: Method, drawable: Class<*>, percent: Int, dialog: Class<*>?, blurOpened: Method?,
        entries: MutableList<Pair<Method, MethodHook>>
    ) {
        val getRadius = XposedHelpers.findFieldIfExists(drawable, "mBlurRadius") ?: return
        val setRadius = XposedHelpers.findMethodExactIfExists(drawable, "setBlurRadius", Int::class.javaPrimitiveType)
            ?: return
        fun scale(view: View) {
            val background = view.background
            if (!drawable.isInstance(background)) return
            val nativeRadius = getRadius.getInt(background)
            if (XposedHelpers.getAdditionalInstanceField(background, DRAWABLE_RADIUS) == nativeRadius) return
            val radius = SideVolumeMaterial.scaledRadius(nativeRadius, percent)
            if (nativeRadius != radius) setRadius.invoke(background, radius)
            XposedHelpers.setAdditionalInstanceField(background, DRAWABLE_RADIUS, radius)
        }
        entries += render to object : MethodHook() {
            override fun after(callback: AfterHookCallback) {
                if (callback.getThrowable() == null && callback.getArg(2) == false) {
                    (callback.getArg(0) as? View)?.let(::scale)
                }
            }
        }

        if (dialog == null || blurOpened == null) return
        val bool = Boolean::class.javaPrimitiveType!!
        val update = XposedHelpers.findMethodExactIfExists(dialog, "updateExpandedH", bool, bool, bool) ?: return
        val expanded = XposedHelpers.findFieldIfExists(dialog, "mExpanded") ?: return
        if (expanded.type != bool) return
        val panelField = XposedHelpers.findFieldIfExists(dialog, "mDialogView") ?: return
        val motionField = XposedHelpers.findFieldIfExists(panelField.type, "mMotion") ?: return
        val motionClass = motionField.type
        val listener = XposedHelpers.findFieldIfExists(motionClass, "mTempColumnAttachListener") ?: return
        val targets = listOf("mTempColumnContainer", "mDialogContentView", "mRingerButton", "mDndButton")
            .mapNotNull { XposedHelpers.findFieldIfExists(motionClass, it) }.toTypedArray()
        if (targets.isEmpty()) return

        fun restore(owner: Any) {
            val panel = panelField.get(owner) as? View ?: return
            if (!panel.isAttachedToWindow || expanded.getBoolean(owner)) return
            val motion = motionField.get(panel) ?: return
            // Only this native route registers the four local window-blur attach listeners.
            if (listener.get(motion) == null || blurOpened.invoke(null, panel.context) != false) return
            for (field in targets) {
                val view = field.get(motion) as? View ?: continue
                if (!view.isAttachedToWindow) continue
                val current = view.background
                if (drawable.isInstance(current) &&
                    XposedHelpers.getAdditionalInstanceField(current, DRAWABLE_RADIUS) == getRadius.getInt(current)) continue
                // Re-enter the same hooked renderer as attachment for the current tint, corners and scaled radius.
                render.invoke(null, view, panel.context, false, false)
            }
        }
        entries += update to object : MethodHook() {
            override fun intercept(chain: XposedInterface.Chain): Any? {
                if (chain.getArg(0) != false) return chain.proceed()
                val owner = chain.getThisObject() ?: return chain.proceed()
                if (chain.getArg(2) != true && !CallbackGuard.guarded(false) { expanded.getBoolean(owner) }) {
                    return chain.proceed()
                }
                val result = chain.proceed()
                CallbackGuard.guarded { restore(owner) }
                return result
            }
        }
    }
}
