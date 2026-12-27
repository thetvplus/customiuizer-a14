package tv.withaibuild.customiuizer.mods

import android.os.Looper
import android.view.MotionEvent
import java.io.File
import org.junit.After
import org.junit.Before
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import tv.withaibuild.customiuizer.MainModule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class LauncherForceFsgNavBarScopeTest {
    private val saved = MainModule.mPrefs.getAll()

    @Before fun setup() {
        MainModule.mPrefs.clear()
        MainModule.mPrefs.put("controls_fsg_horiz", true)
        LauncherGestureHooks.refreshHomescreenSwipeSnapshots()
    }

    @After fun cleanup() {
        MainModule.mPrefs.replaceSnapshot(saved)
        LauncherGestureHooks.refreshHomescreenSwipeSnapshots()
    }

    private class CallerFixture {
        @JvmField var mHasNavigationBar = true
        @JvmField var mIsFsgNavBar = false
        @JvmField var mIsInAnotherPro = false
        @JvmField var mIsUseMiuiHomeAsDefaultHome = true
        var shown = 0
        var cleared = 0
        fun addFsgGestureWindow() = Unit
        fun showBackStubWindow() { shown++ }
        fun clearBackStubWindow() { cleared++ }
        fun read() = false

        fun updateFsgWindowState() = Unit

        fun updateFsgWindowState(@Suppress("UNUSED_PARAMETER") enabled: Boolean) = Unit

        fun `lambda$showBackStubWindow$42$BaseRecentsImpl`(
            @Suppress("UNUSED_PARAMETER") enabled: Boolean
        ) = Unit

        fun `lambda$showBackStubWindow$43$BaseRecentsImpl`(enabled: Boolean): Boolean = enabled

        fun `lambda$updateFsgWindowVisibilityState$7$BaseRecentsImpl`(
            @Suppress("UNUSED_PARAMETER") entering: Boolean,
            @Suppress("UNUSED_PARAMETER") packageName: String
        ) = Unit

        fun `lambda$updateFsgWindowVisibilityState$8$BaseRecentsImpl`(
            @Suppress("UNUSED_PARAMETER") packageName: String,
            @Suppress("UNUSED_PARAMETER") entering: Boolean
        ) = Unit

        fun unrelated() = Unit
    }

    @Test
    fun resolvesOnlyTheThreeVerifiedDirectCallerShapes() {
        val methods = resolveForceFsgNavBarCallerMethods(CallerFixture::class.java)

        assertEquals(
            setOf(
                "updateFsgWindowState",
                "lambda\$showBackStubWindow\$42\$BaseRecentsImpl",
                "lambda\$updateFsgWindowVisibilityState\$7\$BaseRecentsImpl"
            ),
            methods.mapTo(mutableSetOf()) { it.name }
        )
    }

    @Test
    fun scopeIsActiveOnlyInsideTheWrappedCall() {
        val scope = ForceFsgNavBarCallerScope()

        assertFalse(scope.isActive())
        val value = scope.call {
            assertTrue(scope.isActive())
            "result"
        }

        assertEquals("result", value)
        assertFalse(scope.isActive())
    }

    @Test
    fun nestedCallsKeepTheOuterScopeActive() {
        val scope = ForceFsgNavBarCallerScope()

        scope.call {
            assertTrue(scope.isActive())
            scope.call {
                assertTrue(scope.isActive())
            }
            assertTrue(scope.isActive())
        }

        assertFalse(scope.isActive())
    }

    @Test
    fun exceptionIsPropagatedAndScopeIsCleared() {
        val scope = ForceFsgNavBarCallerScope()
        val expected = IllegalStateException("ROM failure")

        try {
            scope.call<Unit> { throw expected }
            fail("Expected the wrapped exception")
        } catch (actual: IllegalStateException) {
            assertSame(expected, actual)
        }

        assertFalse(scope.isActive())
    }

    @Test
    fun launcherHotPathNoLongerScansTheThreadStack() {
        val source = source("app/src/main/java/tv/withaibuild/customiuizer/mods/LauncherGestureHooks.kt")
        val scopeSource = source(
            "app/src/main/java/tv/withaibuild/customiuizer/mods/ForceFsgNavBarCallerScope.kt"
        )
        val hookStart = source.indexOf("fun FSGesturesHook(")
        val hookEnd = source.indexOf("fun LauncherDoubleTapHook(", hookStart)
        val hook = source.substring(hookStart, hookEnd)

        assertFalse(hook.contains("Thread.currentThread().stackTrace"))
        assertFalse(hook.contains("usingFsGesture"))
        assertTrue(hook.contains("scope.isActive()"))
        assertTrue(scopeSource.contains("finally {"))
        assertTrue(scopeSource.contains("caller.remove()"))
    }

    private val hooks = LauncherGestureHooks.horizontalWindowHooks(
        CallerFixture::class.java, CallerFixture::class.java.getDeclaredMethod("read")
    ).associate { it.first.name to it.second }

    @Test fun buttonModeOnlyAddsSidesForTheDefaultLauncherAndSuccessfulStartup() {
        val startup = hooks.getValue("addFsgGestureWindow")
        val owner = CallerFixture()
        val chain = LauncherGestureChain(owner)
        assertSame(chain.result, startup.intercept(chain))
        assertEquals(1, owner.shown)
        owner.mHasNavigationBar = false
        startup.intercept(LauncherGestureChain(owner))
        owner.mHasNavigationBar = true
        owner.mIsInAnotherPro = true
        startup.intercept(LauncherGestureChain(owner))
        owner.mIsInAnotherPro = false
        owner.mIsFsgNavBar = true
        startup.intercept(LauncherGestureChain(owner))
        owner.mIsFsgNavBar = false
        owner.mIsUseMiuiHomeAsDefaultHome = false
        startup.intercept(LauncherGestureChain(owner))
        owner.mIsUseMiuiHomeAsDefaultHome = true
        val error = IllegalStateException("startup failed")
        assertSame(error, org.junit.Assert.assertThrows(IllegalStateException::class.java) {
            startup.intercept(LauncherGestureChain(owner) { throw error })
        })
        assertEquals(1, owner.shown)
    }

    @Test fun updatePreservesTheNativeNavigationModeAndOnlyReplacesItsOwnClear() {
        val owner = CallerFixture()
        val other = CallerFixture()
        val clear = hooks.getValue("clearBackStubWindow")
        fun read(key: String = "force_fsg_nav_bar"): Any? {
            val chain = LauncherGestureChain(args = listOf(null, key)).apply { result = false }
            return hooks.getValue("read").intercept(chain)
        }
        val show = hooks.getValue("lambda\$showBackStubWindow\$42\$BaseRecentsImpl")
        val update = hooks.getValue("updateFsgWindowState")
        update.intercept(LauncherGestureChain(owner) {
            assertEquals(false, read())
            show.intercept(LauncherGestureChain(owner) {
                assertEquals(true, read())
                assertEquals(false, read("hide_gesture_line"))
            })
            assertEquals(false, read())
            val foreign = LauncherGestureChain(other)
            clear.intercept(foreign)
            assertEquals(1, foreign.calls)
            val local = LauncherGestureChain(owner)
            clear.intercept(local)
            assertEquals(0, local.calls)
        })
        assertEquals(1, owner.shown)
        assertEquals(0, other.shown)
        val later = LauncherGestureChain(owner)
        clear.intercept(later)
        assertEquals(1, later.calls)
        assertEquals(false, read())
        MainModule.mPrefs.put("controls_fsg_horiz", false)
        LauncherGestureHooks.onHomescreenSwipePreferenceChanged("controls_fsg_horiz")
        show.intercept(LauncherGestureChain(owner) { assertEquals(false, read()) })
        val native = LauncherGestureChain(owner)
        clear.intercept(native)
        assertEquals(1, native.calls)
    }

    @Test fun preferenceEdgesReleaseOnlyTheCurrentButtonModeWindows() {
        val first = CallerFixture()
        val owner = CallerFixture()
        val setup = hooks.getValue("addFsgGestureWindow")
        setup.intercept(LauncherGestureChain(first))
        fun toggle(enabled: Boolean) {
            MainModule.mPrefs.put("controls_fsg_horiz", enabled)
            LauncherGestureHooks.onHomescreenSwipePreferenceChanged("controls_fsg_horiz")
        }
        toggle(false)
        setup.intercept(LauncherGestureChain(owner))
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(0, first.cleared)
        toggle(true)
        toggle(true)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(1, owner.shown)
        toggle(false)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(1, owner.cleared)
        owner.mIsFsgNavBar = true
        toggle(true)
        toggle(false)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(1, owner.cleared)
        assertEquals(1, owner.shown)
    }

    @Test fun foregroundQueryOnlyRunsForDownWithExclusionsAndFailureKeepsNativeTouch() {
        var queries = 0
        val hook = LauncherGestureHooks.horizontalTouchHook {
            if (++queries == 2) error("unavailable")
            "sample"
        }
        fun touch(action: Int): Int {
            val event = MotionEvent.obtain(0L, 0L, action, 2f, 2f, 0)
            val chain = LauncherGestureChain(args = listOf(event))
            try { hook.intercept(chain) } finally { event.recycle() }
            return chain.calls
        }
        assertEquals(1, touch(MotionEvent.ACTION_DOWN))
        MainModule.mPrefs.put("controls_fsg_horiz_apps", setOf("sample"))
        LauncherGestureHooks.onHomescreenSwipePreferenceChanged("controls_fsg_horiz_apps")
        assertEquals(1, touch(MotionEvent.ACTION_MOVE))
        assertEquals(0, queries)
        assertEquals(0, touch(MotionEvent.ACTION_DOWN))
        assertEquals(1, touch(MotionEvent.ACTION_DOWN))
        assertEquals(2, queries)
    }

    private fun source(relativePath: String): String {
        var directory = File(requireNotNull(java.lang.System.getProperty("user.dir"))).absoluteFile
        while (true) {
            val candidate = File(directory, relativePath)
            if (candidate.isFile) return candidate.readText()
            directory = directory.parentFile
                ?: error("Repository root not found while locating $relativePath")
        }
    }
}
