package tv.withaibuild.customiuizer.mods

import io.github.libxposed.api.XposedInterface
import java.lang.reflect.Executable
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import tv.withaibuild.customiuizer.MainModule
import tv.withaibuild.customiuizer.mods.utils.PreferenceObserverRegistry
import tv.withaibuild.customiuizer.testsupport.repositorySource

class LauncherWallpaperScalePolicyTest {
    private val launcher = "launcher_disable_wallpaperscale"
    private val recents = "system_recents_disable_wallpaperscale"

    @After fun clear() {
        MainModule.mPrefs.remove(launcher)
        MainModule.mPrefs.remove(recents)
        LauncherAnimationHooks.installWallpaperZoomSnapshot()
    }

    @Test fun onlyTheLauncherSwitchOverridesUnlockAndTurningItOffRestoresTheHost() {
        MainModule.mPrefs.put(launcher, true)
        LauncherAnimationHooks.installWallpaperZoomSnapshot()
        val unlock = LauncherAnimationHooks.UnlockWallpaperScale
        val call = Call()
        assertEquals(true, unlock.intercept(call))
        assertEquals(0, call.calls)

        MainModule.mPrefs.put(recents, true)
        MainModule.mPrefs.put(launcher, false)
        PreferenceObserverRegistry.handlePreferenceChanged("pref_key_$launcher")
        assertEquals(false, unlock.intercept(call))
        assertEquals(1, call.calls)
        val zoom = Call()
        LauncherAnimationHooks.WallpaperZoomOut.intercept(zoom)
        assertEquals(0f, zoom.replaced?.get(1))
    }

    @Test fun eitherSwitchClampsOnlyTheZoomArgumentAndResetPassesThrough() {
        for (desktop in listOf(true, false)) for (recent in listOf(true, false)) {
            MainModule.mPrefs.put(launcher, desktop)
            MainModule.mPrefs.put(recents, recent)
            LauncherAnimationHooks.installWallpaperZoomSnapshot()
            for (requested in listOf(0f, .8f)) {
                val call = Call(requested)
                LauncherAnimationHooks.WallpaperZoomOut.intercept(call)
                assertEquals(1, call.calls)
                if ((desktop || recent) && requested != 0f) {
                    assertSame(call.token, call.replaced?.get(0))
                    assertEquals(0f, call.replaced?.get(1))
                } else assertNull(call.replaced)
            }
        }
    }

    private class Call(private val requested: Float = .8f) : XposedInterface.Chain {
        val token = Any()
        var calls = 0
        var replaced: Array<Any?>? = null
        override fun getExecutable(): Executable = error("unused")
        override fun getThisObject(): Any? = null
        override fun getArgs(): List<Any?> = error("avoid copying arguments")
        override fun getArg(index: Int): Any = if (index == 0) token else requested
        override fun proceed(): Any {
            calls++
            return false
        }
        override fun proceed(args: Array<Any?>): Any {
            replaced = args
            return proceed()
        }
        override fun proceedWith(receiver: Any): Any? = error("unused")
        override fun proceedWith(receiver: Any, args: Array<Any>): Any? = error("unused")
    }

    @Test
    fun applyPathHooksDoNotDependOnZoomEnabledRestore() {
        val source = repositorySource("app/src/main/java/tv/withaibuild/customiuizer/mods/LauncherAnimationHooks.kt")
        val bodyStart = source.indexOf("fun DisableLauncherWallpaperScale")
        check(bodyStart >= 0) { "DisableLauncherWallpaperScale missing" }
        val colorMode = source.indexOf("fun WallpaperColorModeHook", bodyStart)
        check(colorMode > bodyStart) { "WallpaperColorModeHook missing" }
        val body = source.substring(bodyStart, colorMode)
        assertTrue(body.contains("\"setWallpaperZoomOut\""))
        assertTrue(body.contains("\"animateWallpaperZoom\""))
        assertTrue(body.contains("android.app.WallpaperManager"))
        assertFalse(body.contains("setBoolean("))
        assertFalse(body.contains("hookAllMethods"))
        assertFalse(
            "recents enter/exit must not be the only wallpaper-zoom switch",
            body.contains("\"onStateEnabled\""),
        )
        assertFalse(body.contains("\"fastBlurWhenEnterRecents\""))
    }
}
