package tv.withaibuild.customiuizer.mods

import android.app.Application
import android.provider.Settings
import com.android.systemui.statusbar.phone.CentralSurfacesImpl
import io.github.libxposed.api.XposedInterface
import java.lang.reflect.Executable
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import tv.withaibuild.customiuizer.mods.utils.FeatureInstallResult
import tv.withaibuild.customiuizer.mods.utils.PreferenceObserverRegistry
import tv.withaibuild.customiuizer.MainModule

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ForegroundMonitorInstallationTest {
    @Test fun onlyCurrentHostPublishesLatestFullscreenWhileRequested() {
        val observers = PreferenceObserverRegistry.observers.toSet()
        val app = RuntimeEnvironment.getApplication()
        val key = "tv.withaibuild.customiuizer.r14.foreground.fullscreen"
        val previousValue = Settings.Global.getString(app.contentResolver, key)
        val preferences = MainModule.mPrefs.getAll()
        try {
            MainModule.mPrefs.replaceSnapshot(preferences + ("various_showcallui" to "1"))
            withPackageHooks(javaClass.classLoader!!, install = {
                assertEquals(FeatureInstallResult.INSTALLED, GlobalActions.setupForegroundMonitor(it))
            }) { installed ->
                val observer = (PreferenceObserverRegistry.observers - observers).single()
                fun mode(value: Int) {
                    MainModule.mPrefs.replaceSnapshot(mapOf("various_showcallui" to value.toString()))
                    observer.onChange("various_showcallui")
                }
                val start = CentralSurfacesImpl::class.java.getDeclaredMethod("start")
                val changed = CentralSurfacesImpl.Listener::class.java.getDeclaredMethod(
                    "onFullscreenStateChanged", Boolean::class.javaPrimitiveType)
                val queue = ArrayDeque<Runnable>()
                fun host() = CentralSurfacesImpl(app) { queue.addLast(it) }
                fun invoke(target: Executable, owner: Any, vararg values: Any) {
                    val chain = Chain(target, owner, values.toList())
                    installed.getValue(target).intercept(chain)
                    assertEquals(1, chain.calls)
                }
                fun read() = Settings.Global.getInt(app.contentResolver, key, -1)
                val first = host()
                first.mStatusBarStateController.mIsFullscreen = true
                repeat(5) { invoke(start, first) }
                assertEquals(setOf(start, changed), installed.keys)
                assertEquals(1, queue.size)
                queue.removeFirst().run()
                assertEquals(1, read())

                val current = host()
                invoke(start, current)
                invoke(changed, first.mStateListener, true)
                invoke(changed, current.mStateListener, false)
                queue.removeFirst().run()
                assertEquals(0, read())
                assertTrue(queue.isEmpty())

                invoke(changed, current.mStateListener, true)
                mode(0)
                queue.removeFirst().run()
                assertEquals(0, read())
                mode(2)
                invoke(changed, current.mStateListener, false)
                mode(3)
                invoke(changed, current.mStateListener, true)
                assertTrue(queue.isEmpty())
                mode(1)
                queue.removeFirst().run()
                assertEquals(1, read())

                invoke(changed, current.mStateListener, false)
                invoke(changed, current.mStateListener, true)
                queue.removeLast().run()
                queue.removeFirst().run()
                assertEquals(1, read())
            }
        } finally {
            Settings.Global.putString(app.contentResolver, key, previousValue)
            MainModule.mPrefs.replaceSnapshot(preferences)
            PreferenceObserverRegistry.observers.retainAll(observers)
        }
    }

    private class Chain(val target: Executable, val owner: Any, val arguments: List<Any?> = emptyList()) : XposedInterface.Chain {
        var calls = 0
        override fun getExecutable() = target
        override fun getThisObject() = owner
        override fun getArgs() = arguments
        override fun getArg(index: Int) = arguments[index]
        override fun proceed(): Any? { check(++calls == 1); return null }
        override fun proceed(args: Array<Any?>): Any? = proceed()
        override fun proceedWith(thisObject: Any): Any? = proceed()
        override fun proceedWith(thisObject: Any, args: Array<Any?>): Any? = proceed()
    }
}
