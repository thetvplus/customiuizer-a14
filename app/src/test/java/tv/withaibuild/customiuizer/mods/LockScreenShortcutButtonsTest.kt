package tv.withaibuild.customiuizer.mods

import android.os.Looper
import android.provider.Settings
import android.view.View
import com.android.keyguard.injector.KeyguardBottomAreaInjector
import com.android.systemui.Dependency
import com.android.systemui.statusbar.policy.FlashlightController
import io.github.libxposed.api.XposedInterface
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import tv.withaibuild.customiuizer.MainModule
import tv.withaibuild.customiuizer.mods.utils.ModuleHelper

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LockScreenShortcutButtonsTest {
    private val master = "system_lockscreenshortcuts"
    private val left = "system_lockscreenshortcuts_left_tapaction"
    private val right = "system_lockscreenshortcuts_right_action"
    private val prefs = MainModule.mPrefs
    private val saved = prefs.getAll()
    private val torch = Settings.Global.getUriFor("torch_state")

    @Before fun prepare() {
        prefs.clear()
        prefs.put(master, true)
        Dependency.flashlight = Torch
    }

    @After fun restore() {
        prefs.replaceSnapshot(saved)
        ModuleHelper.handlePreferenceChanged(null)
        idle()
        ModuleHelper.removeModuleRegistration("keyguardTorchObserver")
        Dependency.flashlight = null
        Torch.on = false
    }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    private fun change(key: String, value: Any) {
        prefs.put(key, value)
        ModuleHelper.handlePreferenceChanged(key)
    }

    private fun withShortcuts(block: (XposedInterface.Hooker) -> Unit) =
        withPackageHooks(javaClass.classLoader!!, SystemUILockScreenHooks::LockScreenShortcutHook) { hooks ->
            block(hooks.getValue(KeyguardBottomAreaInjector::class.java.getDeclaredMethod("updateIcons")))
        }

    private fun owner(hook: XposedInterface.Hooker) = KeyguardBottomAreaInjector().apply {
        onRefresh = { hook.intercept(LauncherGestureChain(this)) }
    }

    @Test fun enablingAfterInstallUpdatesTheCurrentOwnerAndRestoresBothNativeListeners() = withShortcuts { hook ->
        val host = owner(hook)
        val button = host.mLeftButton as KeyguardBottomAreaInjector.Button
        var taps = 0
        var holds = 0
        button.setOnClickListener { taps++ }
        button.setOnLongClickListener { holds++; true }
        host.updateIcons()
        assertTrue(button.performClick())
        change(left, true)
        idle()
        assertEquals(2, host.iconRefreshes)
        assertFalse(button.hasOnClickListeners())
        button.radius = 66f
        host.updateIcons()
        change(left, false)
        idle()
        assertEquals(0f, button.radius)
        assertTrue(button.performClick())
        assertTrue(button.performLongClick())
        assertEquals(2, taps)
        assertEquals(1, holds)
    }

    @Test fun rightActionCanBindWithoutALeftButtonAndRestoresTheLatestNativeClick() {
        prefs.put(right, 2)
        withShortcuts { hook ->
            val host = owner(hook)
            host.mLeftButton = null
            val button = host.mRightButton!!
            var hits = 0
            button.setOnClickListener { hits++ }
            host.updateIcons()
            assertTrue(button.isLongClickable)
            assertFalse(button.hasOnClickListeners())
            button.setOnClickListener { hits += 10 }
            host.updateIcons()
            assertFalse(button.hasOnClickListeners())
            change(right, 1)
            idle()
            assertFalse(button.isLongClickable)
            assertTrue(button.performClick())
            assertEquals(10, hits)
        }
    }

    // SystemUI supplies one controller per class loader, also cached by ReflectionCache.
    object Torch : FlashlightController {
        var on = false
        fun isEnabled() = on
        fun setFlashlight(enabled: Boolean) { on = enabled }
    }

    @Test fun iconHooksReadTheCurrentFlashlightAndIndependentVisibilityChoices() {
        prefs.put("system_lockscreenshortcuts_left_off", true)
        prefs.put("system_lockscreenshortcuts_right_off", true)
        withPackageHooks(javaClass.classLoader!!, SystemUILockScreenHooks::LockScreenShortcutHook) { hooks ->
            val host = KeyguardBottomAreaInjector()
            val a = host.mLeftButton as KeyguardBottomAreaInjector.Button
            val b = host.mRightButton!!
            fun showIcons() {
                a.visibility = View.VISIBLE
                b.visibility = View.VISIBLE
                for (name in listOf("updateLeftIcon", "updateRightIcon")) {
                    hooks.getValue(host.javaClass.getDeclaredMethod(name)).intercept(LauncherGestureChain(host))
                }
            }
            showIcons()
            assertEquals(View.GONE, a.visibility)
            assertEquals(View.GONE, b.visibility)
            change(left, true)
            Torch.on = true
            showIcons()
            assertEquals(View.VISIBLE, a.visibility)
            assertNotNull(a.drawable)
            assertEquals(66f, a.radius)
            assertEquals(View.GONE, b.visibility)
            change(right, 2)
            Torch.on = false
            showIcons()
            assertEquals(0f, a.radius)
            assertEquals(View.VISIBLE, b.visibility)
            assertNotNull(b.drawable)
            change(master, false)
            showIcons()
            assertEquals(View.VISIBLE, a.visibility)
            assertEquals(View.VISIBLE, b.visibility)
        }
    }

    @Test fun longPressUsesCurrentActionAndRejectsReplacedButtonsAndQueuedDisables() {
        prefs.put(left, true)
        prefs.put(right, 2)
        withShortcuts { hook ->
            val old = owner(hook)
            old.updateIcons()
            val current = owner(hook)
            current.updateIcons()
            old.mLeftButton!!.performLongClick()
            assertFalse(Torch.on)
            assertTrue(current.mLeftButton!!.performLongClick())
            assertTrue(Torch.on)
            val application = shadowOf(RuntimeEnvironment.getApplication())
            fun actions() = application.broadcastIntents.mapNotNull { it.action }
                .filter { it.startsWith(GlobalActions.ACTION_PREFIX) }
            assertTrue(current.mRightButton!!.performLongClick())
            change(right, 3)
            assertTrue(current.mRightButton!!.performLongClick())
            change(master, false)
            current.mLeftButton!!.performLongClick()
            current.mRightButton!!.performLongClick()
            assertTrue(Torch.on)
            assertEquals(listOf("ExpandNotifications", "ExpandSettings").map { GlobalActions.ACTION_PREFIX + it }, actions())
            idle()
            assertEquals(2, current.iconRefreshes)
        }
    }

    @Test fun torchRegistrationFollowsTheOwnerAndStopsOnDisable() {
        prefs.put(left, true)
        withShortcuts { hook ->
            val host = owner(hook)
            val resolver = shadowOf(host.mContext.contentResolver)
            host.updateIcons()
            val previous = resolver.getContentObservers(torch).single()
            host.updateIcons()
            assertSame(previous, resolver.getContentObservers(torch).single())
            val current = owner(hook)
            current.updateIcons()
            previous.onChange(false)
            assertEquals(0, host.leftRefreshes)
            val live = resolver.getContentObservers(torch).single()
            live.onChange(false)
            assertEquals(1, current.leftRefreshes)
            change(left, false)
            idle()
            assertTrue(resolver.getContentObservers(torch).isEmpty())
            assertFalse(current.mLeftButton!!.isLongClickable)
            live.onChange(false)
            assertEquals(1, current.leftRefreshes)
        }
    }

    @Test fun masterSwitchReleasesBothSidesAndRestoresTheSavedChoicesOnlyOnce() {
        prefs.put(left, true)
        prefs.put(right, 2)
        prefs.put("system_lockscreenshortcuts_left_off", true)
        withShortcuts { hook ->
            val host = owner(hook)
            val a = host.mLeftButton!!
            val b = host.mRightButton!!
            a.setOnClickListener { }
            b.setOnClickListener { }
            host.updateIcons()
            assertTrue(a.isLongClickable && b.isLongClickable && SystemUILockScreenHooks.swipeLeftOff)
            change(master, false)
            idle()
            assertFalse(SystemUILockScreenHooks.swipeLeftOff)
            assertFalse(a.isLongClickable || b.isLongClickable)
            assertTrue(a.hasOnClickListeners() && b.hasOnClickListeners())
            change(master, true)
            ModuleHelper.handlePreferenceChanged(null)
            change("system_albumartonlock_blur", 1)
            idle()
            assertTrue(a.isLongClickable && b.isLongClickable && SystemUILockScreenHooks.swipeLeftOff)
            assertEquals(3, host.iconRefreshes)
        }
    }
}
