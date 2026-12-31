package tv.withaibuild.customiuizer.mods

import android.content.pm.ActivityInfo
import io.github.libxposed.api.XposedInterface
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import tv.withaibuild.customiuizer.testsupport.changePreferenceDuringRead
import tv.withaibuild.customiuizer.utils.PrefMap
import java.lang.reflect.Proxy

class OrientationLockTest {
    private val old = SystemWindowHooks.windowConfig
    @After fun restore() { SystemWindowHooks.windowConfig = old }

    private fun allowed(native: () -> Any): Any? {
        var calls = 0
        val chain = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(XposedInterface.Chain::class.java)) { _, method, _ ->
            check(method.name == "proceed" && method.parameterCount == 0) { "Unexpected access: $method" }
            calls++
            native()
        } as XposedInterface.Chain
        return try {
            SystemWindowHooks.AllRotations.intercept(chain)
        } finally {
            assertEquals(1, calls)
        }
    }

    @Test fun displayAndFrameworkFollowTheSameChoiceAcrossNativeCacheResets() {
        val prefs = PrefMap()
        val key = "system_allrotations2"
        for (choice in listOf("2", "3", "1", "2", "invalid")) {
            prefs.put(key, choice)
            SystemWindowHooks.refreshWindowSnapshot(prefs)
            // A rebuilt display can resolve a different default at the sw600dp boundary.
            for (resource in listOf(false, true)) {
                val expected = when (choice) {
                    "2" -> true
                    "3" -> false
                    else -> resource
                }
                assertEquals(expected, allowed { resource })
                assertEquals(if (expected) 1 else 0, allowed { if (resource) 1 else 0 })
            }
        }
    }

    @Test fun installationCannotReplaceANewerRotationChoiceWithAnOlderRead() {
        val prefs = PrefMap()
        prefs.changePreferenceDuringRead("system_allrotations2", "2", "3") {
            SystemWindowHooks.refreshWindowSnapshot(prefs)
        }
        SystemWindowHooks.refreshWindowSnapshot(prefs)
        assertEquals(false, allowed { true })
        assertEquals(0, allowed { 1 })
    }

    @Test fun allRotationsPreservesNativeFailuresAndDoesNotOverrideExplicitRequests() {
        val prefs = PrefMap().apply { put("system_allrotations2", 2) }
        SystemWindowHooks.refreshWindowSnapshot(prefs)
        val failure = IllegalStateException("native")
        assertSame(failure, assertThrows(IllegalStateException::class.java) { allowed { throw failure } })
        assertEquals(3, rotate(1, ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE) { 3 })
        assertEquals(2, rotate(0) { 2 })
    }

    private fun rotate(previous: Int, requested: Int = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED, native: () -> Int): Any? {
        var calls = 0
        val chain = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(XposedInterface.Chain::class.java)) { _, method, args ->
            when (method.name) {
                "proceed" -> { calls++; native() }
                "getArg" -> if (args!![0] == 0) requested else previous
                else -> error("Unexpected chain access: ${method.name}")
            }
        } as XposedInterface.Chain
        return try {
            SystemWindowHooks.OrientationLock.intercept(chain)
        } finally {
            assertEquals(1, calls)
        }
    }

    @Test fun respectsExplicitRequestsAndReleasesAStaleTileWhenDisabled() {
        val prefs = PrefMap().apply {
            put("system_orientationlock", true)
            put("qs_autorotate_state", 1)
        }
        SystemWindowHooks.refreshWindowSnapshot(prefs)
        assertEquals(2, rotate(2) { 1 })
        assertEquals(0, rotate(3) { 3 })
        assertEquals(1, rotate(2, ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE) { 1 })
        prefs.put("qs_autorotate_state", 2)
        SystemWindowHooks.refreshWindowSnapshot(prefs)
        assertEquals(3, rotate(3) { 0 })
        assertEquals(1, rotate(0) { 2 })
        val failure = IllegalStateException("native")
        assertSame(failure, runCatching { rotate(0) { throw failure } }.exceptionOrNull())
        prefs.put("system_orientationlock", false)
        SystemWindowHooks.refreshWindowSnapshot(prefs)
        assertEquals(0, rotate(3) { 0 })
    }
}
