package tv.withaibuild.customiuizer.mods

import android.app.Application
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.Looper
import android.provider.Settings
import android.view.View
import io.github.libxposed.api.XposedInterface
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import tv.withaibuild.customiuizer.R
import tv.withaibuild.customiuizer.mods.utils.FeatureInstallResult
import tv.withaibuild.customiuizer.mods.utils.ModuleHelper
import tv.withaibuild.customiuizer.utils.PrefMap
import java.lang.reflect.Executable

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class CustomTileTest {
    @Suppress("unused", "UNUSED_PARAMETER")
    class Tile {
        @JvmField var mContext: Context? = RuntimeEnvironment.getApplication()
        var refreshes = 0
        var failStale = false
        var destroys = 0

        fun refreshState() { refreshes++ }
        fun handleInitialize() {}
        fun handleStale() { check(!failStale) }
        fun destroy() { destroys++ }
        fun isAvailable() = false
        fun handleClick(view: View?) {}
        fun handleUpdateState(state: State, arg: Any?) {}
        fun handleUpdateState(unrelated: String) {}
        fun handleSetListening(value: Boolean) {}
        fun handleShowStateMessage() {}
        fun getTileLabel() = "NFC"
        fun getLongClickIntent() = null
    }

    @Suppress("unused", "UNUSED_PARAMETER")
    class Factory {
        @JvmField val nfcTileProvider = this
        var next = Tile()
        fun get() = next
        fun createTile(name: String) = Tile()
        companion object {
            @JvmStatic fun get(icon: Int) = icon
        }
    }

    class State {
        @JvmField var value = false
        @JvmField var state = 0
        @JvmField var label: CharSequence? = null
        @JvmField var contentDescription: CharSequence? = null
        @JvmField var expandedAccessibilityClassName: String? = null
        @JvmField var icon: Any? = null
    }

    private class Calls(val hooks: Map<Executable, XposedInterface.Hooker>) {
        val factory = Factory()
        fun create(name: String) = call(factory, "createTile", name) as Tile

        fun call(owner: Any, name: String, vararg args: Any?, original: (() -> Any?)? = null): Any? {
            val entry = hooks.entries.single { it.key.name == name }
            assertTrue("Hook owner for $name", entry.key.declaringClass.isInstance(owner))
            assertEquals("Hook signature for $name", args.size, entry.key.parameterCount)
            var proceeds = 0
            val chain = object : XposedInterface.Chain {
                override fun getExecutable() = entry.key
                override fun getThisObject() = owner
                override fun getArgs() = args.toList()
                override fun getArg(index: Int) = args[index]
                override fun proceed(): Any? { proceeds++; return original?.invoke() }
                override fun proceed(args: Array<Any?>) = error("rewrote arguments")
                override fun proceedWith(thisObject: Any) = error("changed owner")
                override fun proceedWith(thisObject: Any, args: Array<Any?>) = error("changed invocation")
            }
            return try {
                entry.value.intercept(chain)
            } finally {
                assertEquals("Native $name calls", if (original == null) 0 else 1, proceeds)
            }
        }
    }

    private fun withTiles(vararg keys: String, test: Calls.() -> Unit) {
        val loader = object : ClassLoader(javaClass.classLoader) {
            override fun loadClass(name: String) = when (name) {
                "com.android.systemui.SystemUIApplication" -> Application::class.java
                "com.android.systemui.qs.tileimpl.MiuiQSFactory" -> Factory::class.java
                "com.android.systemui.qs.tiles.MiuiNfcTile" -> Tile::class.java
                "com.android.systemui.plugins.qs.QSTile\$State" -> State::class.java
                "com.android.systemui.qs.tileimpl.QSTileImpl\$ResourceIcon" -> Factory::class.java
                else -> super.loadClass(name)
            }
        }
        val prefs = PrefMap().apply { for (key in keys) put(key, true) }
        withTileHooks(loader, install = {
            val expected = if (keys.isEmpty()) FeatureInstallResult.SKIPPED else FeatureInstallResult.INSTALLED
            assertEquals(expected, SystemUIMonitorAndTileHooks.installCustomTiles(it, prefs))
        }) { hooks -> Calls(hooks).test() }
    }

    @Test fun disabledTilesInstallNothing() = withTiles { assertTrue(hooks.isEmpty()) }

    @Test fun unrelatedSpecsAndRealNfcKeepNativeResultsAndExceptions() = withTiles("system_cc_floatingtimetile") {
        val nfc = Tile()
        for (name in listOf("nfc", "custom_external", "custom_5G", "custom_FPS")) {
            assertSame(nfc, call(factory, "createTile", name) { nfc })
        }
        val failure = IllegalStateException("native")
        assertSame(failure, assertThrows(IllegalStateException::class.java) {
            call(nfc, "handleClick", null) { throw failure }
        })
        val tile = create("custom_floatingtime")
        tile.mContext = null
        call(tile, "handleClick", null)
        assertNull(call(tile, "getLongClickIntent"))
    }

    @Test fun failedInitializationDoesNotLeaveAProxyOnTheProviderInstance() = withTiles("system_fivegtile") {
        val candidate = Tile().apply { failStale = true }
        factory.next = candidate
        val fallback = Tile()
        assertSame(fallback, call(factory, "createTile", "custom_5G") { fallback })
        assertEquals(1, candidate.destroys)
        assertEquals(false, call(candidate, "isAvailable") { false })
        factory.next = Tile()
        val tile = create("custom_5G")
        val intent = call(tile, "getLongClickIntent") as Intent
        assertEquals("com.android.phone.settings.MiuiFiveGNetworkSetting", intent.component!!.className)
    }

    @Test fun providerCannotRetagAnActiveProxy() = withTiles("system_fivegtile", "system_cc_fpstile") {
        val first = create("custom_5G")
        assertNull(call(factory, "createTile", "custom_FPS") { null })
        assertNotNull(call(first, "getLongClickIntent"))
        assertEquals(0, first.destroys)
    }

    @Test fun clickAndStateFollowTheSettingInBothDirections() = withTiles("system_cc_floatingtimetile") {
        val tile = create("custom_floatingtime")
        val res = tile.mContext!!.resources
        val oldRes = ModuleHelper.cachedModuleRes
        val oldConfig = ModuleHelper.cachedModuleConfig
        val resolver = tile.mContext!!.contentResolver
        val key = "miui_time_floating_window"
        // ShadowSystem keeps USER_CURRENT (-2) separate from the process user's row.
        val read = Settings.System::class.java.getMethod("getStringForUser",
            ContentResolver::class.java, String::class.java, Int::class.javaPrimitiveType)
        val write = Settings.System::class.java.getMethod("putStringForUser",
            ContentResolver::class.java, String::class.java, String::class.java, Int::class.javaPrimitiveType)
        val previous = read.invoke(null, resolver, key, -2)
        try {
            ModuleHelper.cachedModuleRes = res
            ModuleHelper.cachedModuleConfig = Configuration(res.configuration)
            write.invoke(null, resolver, key, "0", -2)
            val state = State()
            call(tile, "handleUpdateState", state, null)
            val off = state.icon
            assertNotNull(off)
            assertEquals(1, state.state)
            assertEquals(res.getString(R.string.qs_toggle_floatingtime), state.label)
            for (enabled in listOf(true, false)) {
                call(tile, "handleClick", null)
                assertEquals(if (enabled) "1" else "0", read.invoke(null, resolver, key, -2))
                call(tile, "handleUpdateState", state, null)
                assertEquals(enabled, state.value)
                assertEquals(if (enabled) 2 else 1, state.state)
                assertEquals(enabled, state.icon != off)
            }
        } finally {
            ModuleHelper.cachedModuleRes = oldRes
            ModuleHelper.cachedModuleConfig = oldConfig
            write.invoke(null, resolver, key, previous, -2)
        }
    }

    @Test fun stopUsesOriginalResolverEvenIfHostContextIsGone() = withTiles("system_cc_floatingtimetile") {
        val tile = create("custom_floatingtime")
        val context = tile.mContext!!
        val resolver = shadowOf(context.contentResolver)
        val time = Settings.System.getUriFor("miui_time_floating_window")
        try {
            call(tile, "handleSetListening", true)
            val old = resolver.getContentObservers(time).single()
            tile.mContext = null
            call(tile, "handleSetListening", false)
            assertTrue(resolver.getContentObservers(time).isEmpty())
            tile.mContext = context
            call(tile, "handleSetListening", true)
            old.onChange(false)
            assertEquals(0, tile.refreshes)
            resolver.getContentObservers(time).single().onChange(false)
            assertEquals(1, tile.refreshes)
        } finally {
            tile.mContext = context
            call(tile, "handleSetListening", false)
        }
        assertTrue(resolver.getContentObservers(time).isEmpty())
    }

    @Test fun stoppingAnOldTileKeepsTheNewListenerAndRejectsQueuedNotifications() {
        val old = Tile()
        val new = Tile()
        val resolver = shadowOf(old.mContext!!.contentResolver)
        val enabled = Settings.Global.getUriFor("fiveg_user_enable")
        val dual = Settings.Global.getUriFor("dual_nr_enabled")
        fun listen(tile: Tile, value: Boolean) = SystemUIMonitorAndTileHooks.setListening(tile, "custom_5G", value)
        try {
            listen(old, true)
            val first = resolver.getContentObservers(enabled).single()
            listen(old, true)
            assertSame(first, resolver.getContentObservers(dual).single())
            listen(new, true)
            first.dispatchChange(false, enabled)
            listen(old, false)
            listen(old, false)
            resolver.getContentObservers(dual).single().dispatchChange(false, dual)
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(0, old.refreshes)
            assertEquals(1, new.refreshes)
        } finally {
            listen(old, false)
            listen(new, false)
        }
        assertTrue(resolver.getContentObservers(enabled).isEmpty())
        assertTrue(resolver.getContentObservers(dual).isEmpty())
    }
}
