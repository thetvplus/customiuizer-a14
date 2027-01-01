package tv.withaibuild.customiuizer.mods

import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.View
import tv.withaibuild.customiuizer.mods.utils.ModuleHelper
import tv.withaibuild.customiuizer.mods.utils.XposedHelpers
import java.lang.ref.WeakReference

/** Owned by the SystemUI hook. Only a button holds its displaced native listeners. */
internal class LockScreenShortcutButtons(private val loader: ClassLoader) {
    private val main = Handler(Looper.getMainLooper())
    private var owner = WeakReference<Any>(null)
    private var torchOwner: WeakReference<Any>? = null
    private val refresh = Runnable {
        val current = owner.get()
        if (current == null) stopObservingTorch()
        else ModuleHelper.guarded { XposedHelpers.callMethod(current, "updateIcons") }
    }

    fun requestRefresh() {
        main.removeCallbacks(refresh)
        main.post(refresh)
    }

    fun bind(current: Any, config: SystemUILockScreenHooks.LockScreenConfigSnapshot) {
        if (owner.get() !== current) owner = WeakReference(current)
        val left = XposedHelpers.getObjectField(current, "mLeftButton") as? View
        val right = XposedHelpers.getObjectField(current, "mRightButton") as? View
        update(left, isLeft = true, enabled = config.leftTapAction)
        update(right, isLeft = false, enabled = config.rightAction > 1)
        if (!config.leftTapAction || left == null) {
            stopObservingTorch()
        } else if (torchOwner?.get() !== current) {
            val reference = WeakReference(current)
            val resolver = left.context.contentResolver
            val observer = SystemUILockScreenHooks.torchStateObserver(reference, main)
            resolver.registerContentObserver(Settings.Global.getUriFor("torch_state"), false, observer)
            val registered = ModuleHelper.replaceModuleRegistration(TORCH) {
                reference.clear()
                resolver.unregisterContentObserver(observer)
            }
            if (registered) torchOwner = reference
        }
    }

    private fun stopObservingTorch() {
        if (torchOwner == null) return
        torchOwner = null
        ModuleHelper.removeModuleRegistration(TORCH)
    }

    private fun update(button: View?, isLeft: Boolean, enabled: Boolean) {
        if (button == null || (!enabled && !button.isLongClickable && button.hasOnClickListeners())) return
        val info = XposedHelpers.getObjectField(button, "mListenerInfo")
        val hold = info?.let { XposedHelpers.getObjectField(it, "mOnLongClickListener") as? View.OnLongClickListener }
        if (!enabled && hold !is Press) return
        val tap = info?.let { XposedHelpers.getObjectField(it, "mOnClickListener") as? View.OnClickListener }
        if (enabled) {
            if (hold !is Press) {
                button.setOnLongClickListener(Press(isLeft, tap, hold, button.isLongClickable))
            } else if (tap != null) {
                // The panel may rebind the same View and install a fresh native listener.
                hold.originalTap = tap
            }
            if (tap != null) button.setOnClickListener(null)
        } else if (hold is Press) {
            button.setOnLongClickListener(hold.originalHold)
            button.isLongClickable = hold.wasLongClickable
            if (tap == null && hold.originalTap != null) button.setOnClickListener(hold.originalTap)
            if (isLeft && XposedHelpers.callMethod(button, "getCircleRadius") == TORCH_RADIUS) {
                XposedHelpers.callMethod(button, "setCircleRadiusWithoutAnimation", 0f)
            }
        }
    }

    private inner class Press(
        val isLeft: Boolean,
        var originalTap: View.OnClickListener?,
        val originalHold: View.OnLongClickListener?,
        val wasLongClickable: Boolean,
    ) : View.OnLongClickListener {
        override fun onLongClick(view: View): Boolean {
            val config = SystemUILockScreenHooks.lockScreenConfig
            val active = if (isLeft) config.leftTapAction else config.rightAction > 1
            if (!active) return false
            val current = owner.get() ?: return false
            return ModuleHelper.guarded(false) {
                val field = if (isLeft) "mLeftButton" else "mRightButton"
                if (XposedHelpers.getObjectField(current, field) !== view) return@guarded false
                if (isLeft) {
                    val torch = ModuleHelper.getDepInstance(loader, "com.android.systemui.statusbar.policy.FlashlightController")
                    val enabled = XposedHelpers.callMethod(torch, "isEnabled") as Boolean
                    XposedHelpers.callMethod(torch, "setFlashlight", !enabled)
                } else {
                    GlobalActions.handleResolvedAction(view.context, "system_lockscreenshortcuts_right", config.rightAction, skipLock = true)
                }
                true
            }
        }
    }

    companion object {
        const val TORCH_RADIUS = 66f
        private const val TORCH = "keyguardTorchObserver"
    }
}
