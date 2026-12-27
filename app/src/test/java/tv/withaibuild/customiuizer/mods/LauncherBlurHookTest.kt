package tv.withaibuild.customiuizer.mods

import android.animation.ValueAnimator
import android.app.Activity
import android.view.Window
import io.github.libxposed.api.XposedInterface
import java.lang.reflect.Executable
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import tv.withaibuild.customiuizer.MainModule

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class LauncherBlurHookTest {
    class Host : Activity() {
        var folder = false
        var queries = 0
        var failure: Throwable? = null
        fun isFolderShowing(): Boolean {
            queries++
            failure?.let { throw it }
            return folder
        }
    }

    class State(@JvmField val mIsFromFsGesture: Boolean)

    object BlurUtils {
        var failure: Throwable? = null
        var calls = 0
        var duringApply: (() -> Unit)? = null
        @JvmStatic fun fastBlur(ratio: Float, window: Window, animate: Boolean): ValueAnimator? =
            fastBlur(ratio, window, animate, 300L)
        @JvmStatic fun fastBlur(ratio: Float, window: Window, animate: Boolean, duration: Long): ValueAnimator? {
            calls++
            duringApply?.invoke()
            failure?.let { throw it }
            return null
        }
    }

    object WrongUtils {
        @JvmStatic fun fastBlur(ratio: Float, window: Window, animate: Boolean) = true
    }

    private val saved = MainModule.mPrefs.getAll()
    private val blur = requireNotNull(LauncherBlur.resolve(Host::class.java, BlurUtils::class.java))
    private val enter = Launcher.enterRecentsBlurHook(blur, State::class.java.getField("mIsFromFsGesture"), true)
    private val scope = RecentsBlurScope()
    private val fast = Launcher.recentsFastBlurHook(blur, scope)
    private val first = Robolectric.buildActivity(Host::class.java).setup()
    private val host = first.get()

    @Before fun setup() {
        MainModule.mPrefs.clear()
        BlurUtils.calls = 0
        ratio(100)
        LauncherFolderHooks.refreshFolderPreferences()
    }

    @After fun cleanup() {
        BlurUtils.failure = null
        BlurUtils.duringApply = null
        ratio(100)
        MainModule.mPrefs.replaceSnapshot(saved)
        Launcher.refreshRecentsBlurPreferences()
        LauncherFolderHooks.refreshFolderPreferences()
        first.close()
    }

    private fun ratio(value: Int) {
        MainModule.mPrefs.put("system_recents_blur", value)
        Launcher.refreshRecentsBlurPreferences("system_recents_blur")
    }

    private fun fastCall(owner: Host = host) = Chain(.8f, owner.window, true, 250L)

    @Test fun bindsOnlyTheFinalOverloadAndRejectsAnUnrelatedAbi() {
        assertEquals(4, blur.endpoint.parameterCount)
        assertNull(LauncherBlur.resolve(Host::class.java, WrongUtils::class.java))
        assertNull(LauncherBlur.resolve(Activity::class.java, BlurUtils::class.java))
        assertNull(blur.isFolderActiveForBlur(Any()))
    }

    @Test fun zeroIsWindowLocalAndLateExitDoesNotEndAnotherWindow() {
        ratio(0)
        enter.intercept(Chain(host, State(true), false))
        assertEquals(1, BlurUtils.calls)
        Robolectric.buildActivity(Host::class.java).setup().use { other ->
            fastCall(other.get()).also { fast.intercept(it); it.assertNative() }
            Launcher.EndRecentsBlur.intercept(Chain(other.get()))
            fastCall().also { fast.intercept(it); it.assertRatio(0f) }
            host.folder = true
            fastCall().also { fast.intercept(it); it.assertNative() }
            host.folder = false
            Chain(host).also { Launcher.EndRecentsBlur.intercept(it); it.assertNative() }
            fastCall().also { fast.intercept(it); it.assertNative() }
        }
    }

    @Test fun defaultsDoNoArgumentWorkAndReenablingCannotReviveThePreviousSession() {
        ratio(0)
        enter.intercept(Chain(host, State(false), true))
        ratio(100)
        for (hook in listOf(enter, fast, LauncherFolderHooks.folderFastBlurHook(blur))) {
            Chain().also { hook.intercept(it); it.assertNative() }
        }
        ratio(0)
        fastCall().also { fast.intercept(it); it.assertNative() }
        assertEquals(0, host.queries)
        assertEquals(1, BlurUtils.calls)
    }

    @Test fun missingExitOrFailedEntryCannotLatchZeroAndHostExceptionsKeepTheirIdentity() {
        ratio(0)
        val noExit = Launcher.enterRecentsBlurHook(blur, State::class.java.getField("mIsFromFsGesture"), false)
        noExit.intercept(Chain(host, State(true), false))
        fastCall().also { fast.intercept(it); it.assertNative() }
        val failure = IllegalArgumentException("native")
        BlurUtils.failure = failure
        assertSame(failure, assertThrows(IllegalArgumentException::class.java) {
            enter.intercept(Chain(host, State(false), true))
        })
        fastCall().also { fast.intercept(it); it.assertNative() }
        assertEquals(2, BlurUtils.calls)
    }

    @Test fun exitInsideNativeBlurAndAFailedReentryCannotLeaveAnActiveWindow() {
        ratio(0)
        BlurUtils.duringApply = { Launcher.EndRecentsBlur.intercept(Chain(host)) }
        enter.intercept(Chain(host, State(true), false))
        fastCall().also { fast.intercept(it); it.assertNative() }
        BlurUtils.duringApply = null
        enter.intercept(Chain(host, State(true), false))
        BlurUtils.failure = IllegalStateException("second entry")
        assertThrows(IllegalStateException::class.java) { enter.intercept(Chain(host, State(true), false)) }
        fastCall().also { fast.intercept(it); it.assertNative() }
    }

    @Test fun scopedResetAndFolderClampPreserveNativeArgumentsOnFailureOrNoChange() {
        ratio(40)
        Chain(host, State(true), true).also { enter.intercept(it); it.assertNative() }
        fastCall().also { fast.intercept(it); it.assertNative() }
        scope.withWindow(host.window) {
            fastCall().also { fast.intercept(it); it.assertRatio(.4f) }
            host.failure = IllegalStateException("query")
            fastCall().also { fast.intercept(it); it.assertNative() }
        }
        val folder = LauncherFolderHooks.folderFastBlurHook(blur)
        MainModule.mPrefs.put("launcher_folderblur_opacity", 65)
        LauncherFolderHooks.refreshFolderPreferences()
        fastCall().also { folder.intercept(it); it.assertNative() }
        host.failure = null
        host.folder = true
        fastCall().also { folder.intercept(it); it.assertRatio(.65f) }
        val queries = host.queries
        Chain(.65f).also { folder.intercept(it); it.assertNative() }
        assertEquals(queries, host.queries)
        host.failure = OutOfMemoryError("fatal")
        assertSame(host.failure, assertThrows(OutOfMemoryError::class.java) { folder.intercept(fastCall()) })
    }

    private class Chain(vararg args: Any?) : XposedInterface.Chain {
        private val original = args.toList()
        private var calls = 0
        private var reads = 0
        private var replacement: List<Any?>? = null
        override fun getExecutable(): Executable = error("unexpected method lookup")
        override fun getThisObject(): Any = error("unexpected receiver lookup")
        override fun getArg(index: Int) = original[index]
        override fun getArgs(): List<Any?> { reads++; return original }
        override fun proceed(): Any? { calls++; return null }
        override fun proceed(args: Array<Any?>): Any? { replacement = args.toList(); return proceed() }
        override fun proceedWith(receiver: Any): Any? = error("unused")
        override fun proceedWith(receiver: Any, args: Array<Any>): Any? = error("unused")

        fun assertNative() {
            assertEquals(1, calls)
            assertEquals(0, reads)
            assertNull(replacement)
        }

        fun assertRatio(value: Float) {
            assertEquals(1, calls)
            assertEquals(1, reads)
            assertEquals(listOf(value) + original.drop(1), replacement)
        }
    }
}
