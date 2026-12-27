package tv.withaibuild.customiuizer.mods

import android.app.Application
import android.os.Looper
import android.widget.ImageView
import io.github.libxposed.api.XposedInterface
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import tv.withaibuild.customiuizer.mods.utils.HookerClassHelper.CustomMethodUnhooker
import tv.withaibuild.customiuizer.mods.utils.HookerClassHelper.MethodHook
import tv.withaibuild.customiuizer.mods.utils.PreparedHookBatch
import java.lang.reflect.Proxy
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class MultiWindowEnableLifecycleTest {
    class Task { fun isSupportSplit() = false }

    class Menu {
        val small = ImageView(RuntimeEnvironment.getApplication())
        var failure: Throwable? = null
        var updates = 0
        private fun isSupportMultiWindow() = false
        private fun updateMenuItemSmallWindowEnable() = false
        private fun setMenuItemSmallWindowEnable(enabled: Boolean) {
            failure?.let { throw it }
            updates++
            small.isEnabled = enabled
            small.imageAlpha = if (enabled) 255 else 80
            small.contentDescription = if (enabled) "available" else "disabled"
        }
    }

    private val menu = Menu()
    private val hooks = mutableMapOf<String, MethodHook>()
    private var nativeCalls = 0
    private val chain = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(XposedInterface.Chain::class.java)) { _, method, _ ->
        when (method.name) {
            "getThisObject" -> menu
            "proceed" -> { nativeCalls++; false }
            else -> error(method.name)
        }
    } as XposedInterface.Chain

    init {
        val batch = PreparedHookBatch { method, hook ->
            hooks[method.name] = hook
            object : CustomMethodUnhooker { override fun unhook() { hooks.remove(method.name) } }
        }
        batch.install(SystemWindowHooks.multiWindowMenuHooks(Menu::class.java, Task::class.java))
        check(batch.isActive)
    }

    @Test fun nativeMenuIsReadyAtShowTimeAndCannotBeOverwrittenAfterReuse() {
        menu.small.isEnabled = false
        assertEquals(true, hooks.getValue("isSupportSplit").intercept(chain))
        assertEquals(true, hooks.getValue("isSupportMultiWindow").intercept(chain))
        assertEquals(true, hooks.getValue("updateMenuItemSmallWindowEnable").intercept(chain))
        assertTrue(menu.small.isEnabled)
        assertEquals(255, menu.small.imageAlpha)
        assertEquals("available", menu.small.contentDescription)
        menu.small.isEnabled = false
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1))
        assertFalse(menu.small.isEnabled)
        assertEquals(1, menu.updates)
        assertEquals(0, nativeCalls)
    }

    @Test fun setterFailureFallsBackOnceAndFatalCauseEscapes() {
        val hook = hooks.getValue("updateMenuItemSmallWindowEnable")
        menu.failure = IllegalStateException("unavailable")
        assertEquals(false, hook.intercept(chain))
        val fatal = OutOfMemoryError("fatal")
        menu.failure = fatal
        assertSame(fatal, assertThrows(OutOfMemoryError::class.java) { hook.intercept(chain) })
        assertEquals(1, nativeCalls)
    }
}
