package tv.withaibuild.customiuizer.mods

import android.content.Context
import android.view.View
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import tv.withaibuild.customiuizer.MainModule

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class LauncherPinchHookTest {
    enum class State { FOLLOW, READY_TO_EDIT }

    class Launcher {
        var restores = 0
        fun changeEditingEntryViewToHotseats() { restores++ }
    }

    class Workspace(context: Context) : View(context) {
        @JvmField val mLauncher = Launcher()
        @JvmField var mState = State.FOLLOW
        var springStart: Float? = null
        fun onPinching(progress: Float) = true
        fun onPinchingEnd(progress: Float) = Unit
        fun enterNormalEditingByGesture() = Unit
        private fun resetCellScreenScale(scale: Float) { springStart = scale }
        companion object {
            @JvmStatic fun getScreenScaleRatio() = 0.82f
        }
    }

    private val saved = MainModule.mPrefs.getAll()
    private val workspace = Workspace(RuntimeEnvironment.getApplication())
    private var actions = 0
    private var handled = true
    private val hooks = LauncherGestureHooks.pinchHooks(Workspace::class.java) {
        assertSame(workspace.context, it)
        actions++
        handled
    }.associate { it.first.name to it.second }
    private val move get() = hooks.getValue("onPinching")
    private val end get() = hooks.getValue("onPinchingEnd")
    private val edit get() = hooks.getValue("enterNormalEditingByGesture")

    private fun action(value: Int) {
        MainModule.mPrefs.put("launcher_pinch_action", value)
        LauncherGestureHooks.onHomescreenSwipePreferenceChanged("launcher_pinch_action")
    }

    @Before fun setup() = action(2)

    @After fun cleanup() {
        MainModule.mPrefs.replaceSnapshot(saved)
        LauncherGestureHooks.refreshHomescreenSwipeSnapshots()
    }

    @Test fun thresholdIsInclusiveAndSpringStartsAtTheRenderedScale() {
        for (progress in listOf(0.9f, 1f, 1.4f)) {
            val sample = LauncherGestureChain(args = listOf(progress)).apply { result = true }
            assertEquals(progress < 1f, move.intercept(sample))
            assertEquals(if (progress < 1f) 1 else 0, sample.calls)
        }
        workspace.mState = State.READY_TO_EDIT
        val entry = LauncherGestureChain(workspace)
        end.intercept(LauncherGestureChain(workspace, listOf(1.4f)) { edit.intercept(entry) })
        assertEquals(0, entry.calls)
        assertEquals(1, actions)
        assertEquals(State.FOLLOW, workspace.mState)
        assertEquals(1, workspace.mLauncher.restores)
        assertEquals(Workspace.getScreenScaleRatio(), workspace.springStart)
    }

    @Test fun hostVetoOtherWorkspaceAndFailedDispatchKeepNativeEditing() {
        end.intercept(LauncherGestureChain(workspace, listOf(1.4f)))
        val foreign = LauncherGestureChain(Workspace(workspace.context))
        end.intercept(LauncherGestureChain(workspace) { edit.intercept(foreign) })
        assertEquals(1, foreign.calls)
        assertEquals(0, actions)
        handled = false
        val entry = LauncherGestureChain(workspace)
        end.intercept(LauncherGestureChain(workspace) { edit.intercept(entry) })
        assertEquals(1, entry.calls)
        assertEquals(1, actions)
        assertNull(workspace.springStart)
    }

    @Test fun nativeFailureReleasesScopeAndDisablePassesThroughWithoutReadingArguments() {
        val failure = IllegalStateException("native")
        assertSame(failure, assertThrows(IllegalStateException::class.java) {
            end.intercept(LauncherGestureChain(workspace) { throw failure })
        })
        val direct = LauncherGestureChain(workspace)
        edit.intercept(direct)
        assertEquals(1, direct.calls)
        end.intercept(LauncherGestureChain(workspace) {
            action(1)
            edit.intercept(direct)
        })
        assertEquals(2, direct.calls)
        for (hook in hooks.values) {
            val chain = LauncherGestureChain()
            assertSame(chain.result, hook.intercept(chain))
            assertEquals(1, chain.calls)
        }
        assertEquals(0, actions)
    }
}
