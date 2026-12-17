package tv.withaibuild.customiuizer.mods

import android.os.Looper
import io.github.libxposed.api.XposedInterface
import java.lang.reflect.Executable
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import tv.withaibuild.customiuizer.mods.utils.ModuleHelper
import tv.withaibuild.customiuizer.mods.utils.PreferenceObserverRegistry
import tv.withaibuild.customiuizer.utils.PrefMap

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class WallpaperDimmingTest {
    class Program {
        var night = false
        var darken = false
        fun updateMaskLayerStatus(darkMode: Boolean, dim: Boolean) {
            night = darkMode
            darken = dim
        }
    }

    open class Renderer {
        @JvmField var mAnimator = Program()
        var refreshes = 0
        var finished = false
        fun updateMaskLayerStatus(night: Boolean, dim: Boolean) = mAnimator.updateMaskLayerStatus(night, dim)
        protected fun refresh() { refreshes++ }
        fun finish() { finished = true }
    }
    class Desktop : Renderer()
    class Keyguard : Renderer()
    class Preview : Renderer()

    private val key = "launcher_disable_wallpaper_dimming"
    private val prefs = PrefMap().apply { put(key, true) }
    private val hooks = WallpaperDimming(prefs) { name ->
        when (name) {
            "com.miui.miwallpaper.opengl.AnimImageWallpaperRenderer" -> Renderer::class.java
            "com.miui.miwallpaper.container.openGL.DesktopAnimImageWallpaperRenderer" -> Desktop::class.java
            "com.miui.miwallpaper.container.openGL.KeyguardAnimImageWallpaperRenderer" -> Keyguard::class.java
            "com.miui.miwallpaper.opengl.AnimatorProgram" -> Program::class.java
            else -> error(name)
        }
    }.entries().associate { it.first.name to it.second }
    private val desktop = Desktop()
    private val lock = Keyguard()

    private fun toggle(enabled: Boolean?, notify: String? = key) {
        if (enabled == null) prefs.remove(key) else prefs.put(key, enabled)
        ModuleHelper.handlePreferenceChanged(notify)
    }

    private fun draw(owner: Renderer, night: Boolean, dim: Boolean, expected: Boolean) {
        val chain = Call(owner, arrayOf(night, dim))
        assertEquals("native", hooks.getValue("updateMaskLayerStatus").intercept(chain))
        assertEquals(1, chain.calls)
        assertEquals(dim != expected, chain.replaced)
        assertEquals(night, owner.mAnimator.night)
        assertEquals(expected, owner.mAnimator.darken)
        assertEquals(dim, chain.getArg(1))
    }

    private fun finish(owner: Renderer) {
        val chain = Call(owner, emptyArray())
        hooks.getValue("finish").intercept(chain)
        assertEquals(1, chain.calls)
        assertTrue(owner.finished)
    }

    @After fun cleanup() {
        if (!desktop.finished) finish(desktop)
        if (!lock.finished) finish(lock)
    }

    @Test fun leavesDarkModeAndPreviewAlone() {
        for (night in listOf(true, false)) {
            draw(desktop, night, true, false)
            draw(lock, night, true, false)
            draw(Preview(), night, true, true)
        }
        draw(desktop, true, false, false)
        assertNull(PreferenceObserverRegistry.observerFor(desktop))
        toggle(false)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(0, desktop.refreshes)
        assertFalse(desktop.mAnimator.darken)
    }

    @Test fun liveRestoreAndReenableKeepEachNativeMaskAndRedrawOnce() {
        draw(desktop, false, true, false)
        draw(lock, true, true, false)
        toggle(false, "unrelated")
        shadowOf(Looper.getMainLooper()).idle()
        assertFalse(desktop.mAnimator.darken)
        toggle(null, null)
        toggle(false, "pref_key_$key")
        assertFalse(desktop.mAnimator.darken)
        shadowOf(Looper.getMainLooper()).idle()
        for (owner in listOf(desktop, lock)) {
            assertTrue(owner.mAnimator.darken)
            assertEquals(1, owner.refreshes)
        }
        assertTrue(lock.mAnimator.night)
        assertFalse(desktop.mAnimator.night)
        draw(lock, false, true, true)
        toggle(true)
        shadowOf(Looper.getMainLooper()).idle()
        assertFalse(lock.mAnimator.night)
        assertFalse(lock.mAnimator.darken)
        assertEquals(2, lock.refreshes)
    }

    @Test fun surfaceRecreationUsesLatestProgramAndOriginalFlag() {
        draw(desktop, true, true, false)
        val old = desktop.mAnimator
        val observer = PreferenceObserverRegistry.observerFor(desktop)
        desktop.mAnimator = Program()
        draw(desktop, false, true, false)
        assertSame(observer, PreferenceObserverRegistry.observerFor(desktop))
        toggle(false)
        shadowOf(Looper.getMainLooper()).idle()
        assertFalse(old.darken)
        assertTrue(old.night)
        assertTrue(desktop.mAnimator.darken)
        assertFalse(desktop.mAnimator.night)
    }

    @Test fun staleRefreshCannotTouchFinishedRendererOrAnUndimmedReplacement() {
        draw(desktop, false, true, false)
        draw(lock, true, true, false)
        toggle(false)
        finish(desktop)
        draw(lock, true, false, false)
        shadowOf(Looper.getMainLooper()).idle()
        for (owner in listOf(desktop, lock)) {
            assertNull(PreferenceObserverRegistry.observerFor(owner))
            assertFalse(owner.mAnimator.darken)
            assertEquals(0, owner.refreshes)
        }
    }

    @Test fun failedNativeUpdatesAreNeverRetriedOrReplayed() {
        draw(desktop, false, true, false)
        toggle(false)
        for (failure in listOf(IllegalStateException(), OutOfMemoryError())) {
            val chain = Call(desktop, arrayOf(true, true), failure)
            val caught = assertThrows(Throwable::class.java) { hooks.getValue("updateMaskLayerStatus").intercept(chain) }
            assertSame(failure, caught)
            assertEquals(1, chain.calls)
            assertNull(PreferenceObserverRegistry.observerFor(desktop))
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(0, desktop.refreshes)
            toggle(true)
        }
    }

    private class Call(
        private val owner: Renderer,
        private val args: Array<Any?>,
        private val failure: Throwable? = null
    ) : XposedInterface.Chain {
        var calls = 0
        var replaced = false
        override fun getThisObject() = owner
        override fun getExecutable(): Executable = error("unused")
        override fun getArgs(): List<Any?> = error("avoid materializing arguments")
        override fun getArg(index: Int): Any? = args[index]
        override fun proceed() = proceed(args)
        override fun proceed(args: Array<Any?>): Any {
            calls++
            replaced = args !== this.args
            failure?.let { throw it }
            if (args.isEmpty()) owner.finish() else owner.updateMaskLayerStatus(args[0] as Boolean, args[1] as Boolean)
            return "native"
        }
        override fun proceedWith(receiver: Any): Any? = error("unused")
        override fun proceedWith(receiver: Any, args: Array<Any>): Any? = error("unused")
    }
}
