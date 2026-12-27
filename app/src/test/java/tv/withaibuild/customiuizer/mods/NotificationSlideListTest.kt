package tv.withaibuild.customiuizer.mods

import io.github.libxposed.api.XposedInterface
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import tv.withaibuild.customiuizer.utils.PrefMap
import java.lang.reflect.Proxy

class NotificationSlideListTest {
    private val old = SystemWindowHooks.windowConfig
    @After fun restore() { SystemWindowHooks.windowConfig = old }
    private val pkg = "synthetic.example"
    class Settings { @JvmField var mAllowNotificationSlide: List<String> = java.util.Arrays.asList("stock.example") }
    class Manager { @JvmField val notificationSettingsManager = Settings() }
    class Row {
        val manager = Manager()
        fun getMAppMiniWindowManager() = manager
    }
    private val row = Row()
    private val settings = row.manager.notificationSettingsManager
    private val hook = SystemWindowHooks.notificationSlideHook(Row::class.java)
    private var calls = 0

    private fun update(native: (List<String?>) -> Any): Any? {
        val chain = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(XposedInterface.Chain::class.java)) { _, method, _ ->
            when (method.name) {
                "getThisObject" -> row
                "proceed" -> { calls++; native(settings.mAllowNotificationSlide) }
                else -> error("Unexpected chain access: ${method.name}")
            }
        } as XposedInterface.Chain
        return hook.intercept(chain)
    }

    @Test fun disablingTheMasterBypassesBothSavedListsUntilReenabled() {
        val prefs = PrefMap()
        prefs.put("system_betterpopups_allowfloat_apps", setOf(pkg))
        prefs.put("system_betterpopups_allowfloat_apps_black", setOf("stock.example"))
        val stock = settings.mAllowNotificationSlide
        for (enabled in listOf(true, false, true)) {
            prefs.put("system_betterpopups_allowfloat", enabled)
            SystemWindowHooks.refreshWindowSnapshot(prefs)
            update {
                if (!enabled) assertSame(stock, it)
                assertEquals(enabled, pkg in it)
                assertEquals(!enabled, "stock.example" in it)
                assertFalse(null in it)
            }
            assertSame(stock, settings.mAllowNotificationSlide)
        }
    }

    @Test fun repeatedUpdatesKeepOneEntryAndPreserveWhitelistPriority() {
        val stock = settings.mAllowNotificationSlide
        val result = Any()
        SystemWindowHooks.windowConfig = old.copy(floatApps = setOf(pkg), floatAppsBlack = setOf(pkg))
        repeat(4) {
            assertSame(result, update { list ->
                assertTrue(pkg in list)
                assertTrue("stock.example" in list)
                assertFalse("other.example" in list)
                result
            })
            assertSame(stock, settings.mAllowNotificationSlide)
        }
        assertEquals(4, calls)
        SystemWindowHooks.windowConfig = old.copy(floatAppsBlack = setOf("stock.example"))
        assertEquals(false, update { "stock.example" in it })
        assertSame(stock, settings.mAllowNotificationSlide)
        assertEquals(listOf("stock.example"), stock)
        assertEquals(5, calls)
    }

    @Test fun restoresAfterNativeFailureAndRespectsCloudReplacementAndDisabledRules() {
        val stock = settings.mAllowNotificationSlide
        val failure = IllegalStateException("native")
        SystemWindowHooks.windowConfig = old.copy(floatApps = setOf(pkg))
        assertSame(failure, runCatching { update { throw failure } }.exceptionOrNull())
        assertSame(stock, settings.mAllowNotificationSlide)
        val cloud = arrayListOf("cloud.example")
        update {
            assertTrue(pkg in it)
            settings.mAllowNotificationSlide = cloud
            Unit
        }
        assertSame(cloud, settings.mAllowNotificationSlide)
        update {
            assertTrue("cloud.example" in it)
            assertTrue(pkg in it)
        }
        SystemWindowHooks.windowConfig = old.copy(floatApps = emptySet(), floatAppsBlack = emptySet())
        update { assertSame(cloud, it); assertFalse(pkg in it) }
        assertEquals(listOf("cloud.example"), cloud)
        assertEquals(4, calls)
    }
}
