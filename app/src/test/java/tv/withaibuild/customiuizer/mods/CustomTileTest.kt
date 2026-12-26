package tv.withaibuild.customiuizer.mods

import android.app.Application
import android.content.Context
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
import tv.withaibuild.customiuizer.mods.utils.FeatureInstallResult
import tv.withaibuild.customiuizer.utils.PrefMap
import java.lang.reflect.Proxy

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class CustomTileTest {
    @Suppress("unused", "UNUSED_PARAMETER")
    class Tile {
        @JvmField var mContext: Context? = RuntimeEnvironment.getApplication()
        var refreshes = 0
        fun refreshState() { refreshes++ }
        fun handleInitialize() {}
        fun handleStale() {}
        fun isAvailable() = false
        fun handleClick(view: View?) {}
        fun handleUpdateState(state: Any, arg: Any?) {}
        fun handleUpdateState(unrelated: String) {}
        fun handleSetListening(value: Boolean) {}
        fun handleShowStateMessage() {}
        fun getTileLabel() = "NFC"
        fun getLongClickIntent() = null
    }

    @Suppress("unused", "UNUSED_PARAMETER")
    class Factory {
        @JvmField val nfcTileProvider = this
        fun get() = Tile()
        fun createTile(name: String) = Tile()
        companion object {
            @JvmStatic fun get(icon: Int) = icon
        }
    }

    @Test fun onlyEnabledSpecsReplaceNativeTilesAndFailedClickCannotFallThroughToNfc() {
        val loader = object : ClassLoader(javaClass.classLoader) {
            override fun loadClass(name: String) = when (name) {
                "com.android.systemui.SystemUIApplication" -> Application::class.java
                "com.android.systemui.qs.tileimpl.MiuiQSFactory" -> Factory::class.java
                "com.android.systemui.qs.tiles.MiuiNfcTile" -> Tile::class.java
                "com.android.systemui.plugins.qs.QSTile\$State" -> Any::class.java
                "com.android.systemui.qs.tileimpl.QSTileImpl\$ResourceIcon" -> Factory::class.java
                else -> super.loadClass(name)
            }
        }
        val prefs = PrefMap().apply { put("system_cc_floatingtimetile", true) }
        withTileHooks(loader, install = {
            assertEquals(FeatureInstallResult.INSTALLED, SystemUIMonitorAndTileHooks.installCustomTiles(it, prefs))
        }) { hooks ->
            val factory = Factory()
            var native = 0
            fun call(owner: Any, name: String, arg: Any?): Any? {
                val entry = hooks.entries.single { it.key.name == name }
                val chain = Proxy.newProxyInstance(loader, arrayOf(XposedInterface.Chain::class.java)) { _, method, _ ->
                    when (method.name) {
                        "getThisObject" -> owner
                        "getArg" -> arg
                        "getExecutable" -> entry.key
                        "proceed" -> { native++; null }
                        else -> error(method.name)
                    }
                } as XposedInterface.Chain
                return entry.value.intercept(chain)
            }
            assertEquals(2, hooks.keys.single { it.name == "handleUpdateState" }.parameterCount)
            for (name in listOf("nfc", "custom_external", "custom_5G", "custom_FPS")) call(factory, "createTile", name)
            call(Tile(), "handleClick", null)
            assertEquals(5, native)
            val tile = call(factory, "createTile", "custom_floatingtime") as Tile
            val resolver = shadowOf(tile.mContext!!.contentResolver)
            val time = Settings.System.getUriFor("miui_time_floating_window")
            call(tile, "handleSetListening", true)
            val old = resolver.getContentObservers(time).single()
            call(tile, "handleSetListening", false)
            call(tile, "handleSetListening", true)
            old.onChange(false)
            assertEquals(0, tile.refreshes)
            resolver.getContentObservers(time).single().onChange(false)
            assertEquals(1, tile.refreshes)
            call(tile, "handleSetListening", false)
            assertTrue(resolver.getContentObservers(time).isEmpty())
            tile.mContext = null
            call(tile, "handleClick", null)
            assertEquals(5, native)
        }
    }

    @Test fun stoppingAnOldTileKeepsTheNewListenerAndRejectsQueuedNotifications() {
        val old = Tile()
        val new = Tile()
        val resolver = shadowOf(old.mContext!!.contentResolver)
        val enabled = Settings.Global.getUriFor("fiveg_user_enable")
        val dual = Settings.Global.getUriFor("dual_nr_enabled")
        fun listen(tile: Tile, value: Boolean) = SystemUIMonitorAndTileHooks.setListening(tile, "custom_5G", value)
        listen(old, true)
        listen(old, true)
        val first = resolver.getContentObservers(enabled).single()
        assertSame(first, resolver.getContentObservers(dual).single())
        listen(new, true)
        first.dispatchChange(false, enabled)
        listen(old, false)
        listen(old, false)
        resolver.getContentObservers(dual).single().dispatchChange(false, dual)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(0, old.refreshes)
        assertEquals(1, new.refreshes)
        listen(new, false)
        assertTrue(resolver.getContentObservers(enabled).isEmpty())
        assertTrue(resolver.getContentObservers(dual).isEmpty())
    }
}
