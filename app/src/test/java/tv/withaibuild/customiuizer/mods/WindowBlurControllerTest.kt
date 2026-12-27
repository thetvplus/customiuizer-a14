package tv.withaibuild.customiuizer.mods

import android.content.Context
import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import io.github.libxposed.api.XposedInterface
import org.junit.After
import org.junit.Before
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowContentResolver
import tv.withaibuild.customiuizer.MainModule
import tv.withaibuild.customiuizer.PrefsProvider
import tv.withaibuild.customiuizer.mods.utils.FeatureInstallRegistry
import tv.withaibuild.customiuizer.mods.utils.ModuleHelper
import tv.withaibuild.customiuizer.mods.utils.PreferenceBootstrap
import tv.withaibuild.customiuizer.mods.utils.PreferenceObserverRegistry
import tv.withaibuild.customiuizer.mods.utils.SystemServerInstaller
import tv.withaibuild.customiuizer.mods.utils.SystemServerPreferenceInvalidation
import tv.withaibuild.customiuizer.mods.utils.XposedHelpers
import tv.withaibuild.customiuizer.utils.FakeSharedPreferences

/** Executes the production policy against a Host port of the independently decoded ROM inputs. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class WindowBlurControllerTest {
    private val key = "system_disable_window_blurs"
    private val prefs = MainModule.mPrefs
    private val saved = prefs.getAll()
    private val context: Context = RuntimeEnvironment.getApplication()
    private val savedSetting = Settings.Global.getString(context.contentResolver, "disable_window_blurs")
    private val policy = SystemDisplayHooks.WindowBlurPolicy(NativeController::class.java)

    @Before fun setup() {
        Settings.Global.putInt(context.contentResolver, "disable_window_blurs", 0)
        prefs.remove(key)
        ModuleHelper.observePreferenceChange(policy)
    }

    @After fun close() {
        PreferenceObserverRegistry.observers.remove(policy)
        Settings.Global.putString(context.contentResolver, "disable_window_blurs", savedSetting)
        prefs.replaceSnapshot(saved)
    }

    // A14's settings observer writes the input before taking the update lock.
    private class NativeController(val checksPowerSave: Boolean = true) {
        @JvmField val mLock = Any()
        @Volatile @JvmField var mBlurEnabled = false
        var mBlurDisabledSetting = false
        var supported = true
        var powerSave = false
        var thermal = false
        var tunnel = false
        val notifications = mutableListOf<Boolean>()
        var updates = 0

        fun updateBlurEnabled() {
            synchronized(mLock) {
                updates++
                val next = supported && !mBlurDisabledSetting && !(checksPowerSave && powerSave) && !thermal && !tunnel
                if (mBlurEnabled == next) return
                mBlurEnabled = next
                notifyBlurEnabledChangedLocked(next)
            }
        }

        private fun notifyBlurEnabledChangedLocked(enabled: Boolean) {
            check(Thread.holdsLock(mLock))
            check(mBlurEnabled == enabled)
            notifications += enabled
        }
    }

    private fun module(disabled: Boolean?, notify: String? = "pref_key_$key") {
        if (disabled == null) prefs.remove(key) else prefs.put(key, disabled)
        ModuleHelper.handlePreferenceChanged(notify)
    }

    private inner class Update(val controller: NativeController, val failure: Throwable? = null) : XposedInterface.Chain {
        var calls = 0
        override fun getExecutable() = policy.update
        override fun getThisObject() = controller
        override fun getArg(index: Int): Any? = error("no arguments")
        override fun getArgs(): List<Any?> = error("no arguments")
        override fun proceed(): Any? {
            calls++
            check(Thread.holdsLock(controller.mLock))
            failure?.let { throw it }
            controller.updateBlurEnabled()
            return null
        }
        override fun proceed(args: Array<Any?>): Any? = error("do not change the call")
        override fun proceedWith(receiver: Any): Any? = error("unused")
        override fun proceedWith(receiver: Any, args: Array<Any>): Any? = error("unused")
    }

    private fun apply(controller: NativeController) {
        val chain = Update(controller)
        assertNull(policy.intercept(chain))
        assertEquals(if (prefs.getBoolean(key)) 0 else 1, chain.calls)
    }

    @Test fun modulePolicyOnlyAddsAReasonToDisableBlur() {
        for (disabled in listOf(false, true)) {
            module(disabled)
            for (system in listOf(false, true)) {
                val controller = NativeController()
                controller.mBlurDisabledSetting = system
                apply(controller)
                assertEquals(!system && !disabled, controller.mBlurEnabled)
                assertEquals(system, controller.mBlurDisabledSetting)
            }
        }
    }

    @Test fun firstLoadedSnapshotCatchesUpAnAlreadyConstructedController() {
        val controller = NativeController()
        apply(controller)
        val remote = FakeSharedPreferences().apply { put(PrefsProvider.WINDOW_BLUR_DISABLED, true) }
        val bootstrap = PreferenceBootstrap.create(prefs) { remote }
        val installer = SystemServerInstaller::class.java
        val registry = XposedHelpers.findField(installer, "registry")
        val done = XposedHelpers.findField(installer, "catchUpDone")
        val previousRegistry = registry.get(null)
        val previousDone = done.getBoolean(null)
        val previousBootstrap = MainModule.sPreferenceBootstrap
        try {
            registry.set(null, FeatureInstallRegistry())
            done.setBoolean(null, false)
            MainModule.sPreferenceBootstrap = bootstrap
            SystemServerInstaller.installPendingIfPrefsLoaded()
            assertTrue(controller.mBlurEnabled)
            assertTrue(bootstrap.bootstrap())
            assertTrue(controller.mBlurEnabled) // Initial publication is silent.
            SystemServerInstaller.installPendingIfPrefsLoaded()
            assertFalse(controller.mBlurEnabled)
            SystemServerInstaller.installPendingIfPrefsLoaded()
            assertEquals(listOf(true, false), controller.notifications)
        } finally {
            MainModule.sPreferenceBootstrap = previousBootstrap
            registry.set(null, previousRegistry)
            done.setBoolean(null, previousDone)
        }
    }

    @Test fun delayedSystemReadCannotReinstateTheModuleAfterTurningItOff() {
        val controller = NativeController()
        apply(controller)
        module(true)
        val pending = Settings.Global.getInt(context.contentResolver, "disable_window_blurs", 0) == 1
        module(false)
        assertTrue(controller.mBlurEnabled)
        controller.mBlurDisabledSetting = pending
        apply(controller)
        assertTrue(controller.mBlurEnabled)
        assertEquals(listOf(true, false, true), controller.notifications)
    }

    @Test fun forcingBlurOffLeavesTheNativeDeveloperChoiceIntact() {
        val controller = NativeController()
        apply(controller)
        module(true)
        assertFalse(controller.mBlurEnabled)
        assertFalse(controller.mBlurDisabledSetting)
        assertEquals(0, Settings.Global.getInt(context.contentResolver, "disable_window_blurs"))
        controller.mBlurDisabledSetting = false
        apply(controller)
        assertFalse(controller.mBlurEnabled)
        assertEquals(listOf(true, false), controller.notifications)
    }

    @Test fun togglingModuleRestoresTheLatestDeveloperSettingWithoutWritingIt() {
        val controller = NativeController()
        apply(controller)
        module(true)
        Settings.Global.putInt(context.contentResolver, "disable_window_blurs", 1)
        controller.mBlurDisabledSetting = true
        apply(controller)
        module(false)
        assertTrue(controller.mBlurDisabledSetting)
        assertFalse(controller.mBlurEnabled)
        assertEquals(1, Settings.Global.getInt(context.contentResolver, "disable_window_blurs"))
        Settings.Global.putInt(context.contentResolver, "disable_window_blurs", 0)
        controller.mBlurDisabledSetting = false
        apply(controller)
        assertTrue(controller.mBlurEnabled)
        assertEquals(listOf(true, false, true), controller.notifications)
    }

    @Test fun powerThermalAndTunnelRestrictionsRemainNativeAcrossDisableAndRestore() {
        for (reason in 0..3) {
            val controller = NativeController()
            apply(controller)
            module(true)
            controller.powerSave = reason == 0
            controller.thermal = reason == 1
            controller.tunnel = reason == 2
            controller.supported = reason != 3
            apply(controller)
            module(false)
            assertFalse(controller.mBlurDisabledSetting)
            assertFalse(controller.mBlurEnabled)
            assertEquals(reason == 0, controller.powerSave)
            assertEquals(reason == 1, controller.thermal)
            assertEquals(reason == 2, controller.tunnel)
            assertEquals(reason != 3, controller.supported)
            controller.powerSave = false
            controller.thermal = false
            controller.tunnel = false
            controller.supported = true
            apply(controller)
            assertTrue(controller.mBlurEnabled)
            assertEquals(listOf(true, false, true), controller.notifications)
        }
    }

    @Test fun nativeVariantCanAllowBlurDuringPowerSave() {
        val controller = NativeController(checksPowerSave = false)
        controller.powerSave = true
        module(true)
        apply(controller)
        assertFalse(controller.mBlurEnabled)
        module(null, null)
        assertTrue(controller.powerSave)
        assertTrue(controller.mBlurEnabled)
        assertEquals(listOf(true), controller.notifications)
    }

    @Test fun replacementControllersUseCurrentPolicyAndRepeatedRefreshDoesNotNotifyAgain() {
        val old = NativeController()
        apply(old)
        module(true)
        val replacement = NativeController()
        apply(replacement)
        repeat(20) { module(true, null) }
        assertTrue(replacement.notifications.isEmpty())
        assertEquals(0, replacement.updates)
        module(false, "unrelated")
        assertFalse(replacement.mBlurEnabled)
        module(false)
        repeat(20) { module(false) }
        assertTrue(replacement.mBlurEnabled)
        assertEquals(1, replacement.updates)
        assertEquals(listOf(true), replacement.notifications)
        assertFalse(old.mBlurEnabled)
        apply(old)
        assertTrue(old.mBlurEnabled)
    }

    @Test fun disabledPolicyPropagatesNativeExceptionsOnce() {
        for (failure in listOf(IllegalStateException(), OutOfMemoryError(), ThreadDeath())) {
            val chain = Update(NativeController(), failure)
            assertSame(failure, assertThrows(Throwable::class.java) { policy.intercept(chain) })
            assertEquals(1, chain.calls)
        }
    }

    @Test fun committedMirrorOverridesStaleCacheAndAnUnavailableReadKeepsCurrentPolicy() {
        val mirror = object : ContentProvider() {
            var value: Boolean? = true
            override fun onCreate() = true
            override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
                assertEquals(PrefsProvider.COMMITTED_WINDOW_BLUR, method)
                return value?.let { Bundle().apply { putBoolean(PrefsProvider.WINDOW_BLUR_DISABLED, it) } }
            }
            override fun query(uri: Uri, p: Array<String>?, s: String?, a: Array<String>?, order: String?): Cursor? = null
            override fun getType(uri: Uri): String? = null
            override fun insert(uri: Uri, values: ContentValues?): Uri? = null
            override fun delete(uri: Uri, s: String?, a: Array<String>?) = 0
            override fun update(uri: Uri, values: ContentValues?, s: String?, a: Array<String>?) = 0
        }
        ShadowContentResolver.registerProviderInternal(PrefsProvider.AUTHORITY, mirror)
        module(false)
        assertTrue(SystemServerPreferenceInvalidation.committedWindowBlur(context,
            PrefsProvider.WINDOW_BLUR_DISABLED)[PrefsProvider.WINDOW_BLUR_DISABLED] as Boolean)
        module(true)
        mirror.value = null
        assertTrue(SystemServerPreferenceInvalidation.committedWindowBlur(context, null)
            [PrefsProvider.WINDOW_BLUR_DISABLED] as Boolean)
        mirror.value = false
        assertFalse(SystemServerPreferenceInvalidation.committedWindowBlur(context, null)
            [PrefsProvider.WINDOW_BLUR_DISABLED] as Boolean)
        assertTrue(SystemServerPreferenceInvalidation.committedWindowBlur(context, "unrelated").isEmpty())
    }
}
