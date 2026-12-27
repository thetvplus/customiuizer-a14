package tv.withaibuild.customiuizer.mods

import android.app.KeyguardManager
import android.content.ContentResolver
import android.content.Context
import android.view.View
import io.github.libxposed.api.XposedInterface
import java.lang.reflect.Executable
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
class SwipeStopBoundaryTest {
    enum class State { READY_STATE_BACK, READY_STATE_RECENT }

    class Arrow(context: Context) : View(context) {
        @JvmField var mReadyState = State.READY_STATE_RECENT
        @JvmField var mScale = 1f
        fun setReadyFinish(state: State) { mReadyState = state }
        fun changeScale(from: Float, to: Float, duration: Int, reverse: Boolean) {
            assertEquals(mScale, from, 0f)
            assertEquals(200, duration)
            assertFalse(reverse)
            mScale = to
        }
    }

    class Stub(context: Context) : View(context) {
        @JvmField var mGestureStubPos = 0
        @JvmField val mGestureBackArrowView = Arrow(context)
        @JvmField val mKeyguardManager = context.getSystemService(KeyguardManager::class.java)
        @JvmField val mContentResolver: ContentResolver = context.contentResolver
        var slow = true
        fun isInSpeedLimit(limit: Int) = slow && limit == 20
        fun isDisableQuickSwitch() = true
        inner class Callback {
            fun onSwipeStop(finished: Boolean, offset: Float, animated: Boolean) = Unit
        }
        companion object {
            var allowed = true
            @JvmStatic fun supportNextTask(keyguard: KeyguardManager?, resolver: ContentResolver): Boolean = allowed
        }
    }

    private val saved = MainModule.mPrefs.getAll()
    private val stub = Stub(RuntimeEnvironment.getApplication())
    private val callback = stub.Callback()
    private val actions = mutableListOf<Int>()
    private var failure: Throwable? = null
    private val hooks = LauncherGestureHooks.swipeStopHooks(Stub::class.java, callback.javaClass) { context, side ->
        assertSame(stub.context, context)
        failure?.let { throw it }
        actions.add(side)
    }.associate { it.first.name to it.second }
    private val finish get() = hooks.getValue("onSwipeStop")

    private fun action(value: Int) {
        MainModule.mPrefs.put("controls_fsg_swipeandstop_action", value)
        LauncherGestureHooks.onHomescreenSwipePreferenceChanged("controls_fsg_swipeandstop_action")
    }

    @Before fun setup() {
        Stub.allowed = true
        MainModule.mPrefs.put("controls_fsg_swipeandstop_disablevibrate", true)
        LauncherGestureHooks.refreshHomescreenSwipeSnapshots()
        action(2)
    }

    @After fun cleanup() {
        Stub.allowed = true
        MainModule.mPrefs.replaceSnapshot(saved)
        LauncherGestureHooks.refreshHomescreenSwipeSnapshots()
    }

    @Test fun onlyACompletedLeftOrRightSideActionRunsAfterNativeCancellation() {
        for (side in 0..1) {
            stub.mGestureStubPos = side
            val chain = LauncherGestureChain(callback, listOf(true, 4.5f, true)) { args ->
                assertEquals(listOf(false, 4.5f, true), args)
                assertEquals(side, actions.size)
            }
            assertSame(chain.result, finish.intercept(chain))
            assertEquals(1, chain.calls)
        }
        assertEquals(listOf(0, 1), actions)
    }

    @Test fun speedDirectionSetupAndNativeBackStayUnderLauncherControl() {
        fun native() {
            val chain = LauncherGestureChain(callback, listOf(true))
            assertSame(chain.result, finish.intercept(chain))
            assertNull(chain.replacement)
            assertEquals(1, chain.calls)
            assertTrue(actions.isEmpty())
        }
        for (direction in listOf(-1, 2, 99)) {
            stub.mGestureStubPos = direction
            native()
        }
        stub.mGestureStubPos = 1
        stub.slow = false
        native()
        stub.slow = true
        Stub.allowed = false
        native()
        Stub.allowed = true
        stub.mGestureBackArrowView.mReadyState = State.READY_STATE_BACK
        native()
        val cancelled = LauncherGestureChain(args = listOf(false))
        assertSame(cancelled.result, finish.intercept(cancelled))
        assertTrue(actions.isEmpty())
    }

    @Test fun feedbackAndQuickSwitchReturnToNativeBehaviorWhenDisabled() {
        val arrow = stub.mGestureBackArrowView
        arrow.mReadyState = State.READY_STATE_BACK
        val ready = hooks.getValue("setReadyFinish")
        ready.intercept(LauncherGestureChain(arrow, listOf(State.READY_STATE_RECENT)))
        assertEquals(State.READY_STATE_RECENT, arrow.mReadyState)
        assertEquals(1.17f, arrow.mScale, .001f)
        val quick = hooks.getValue("isDisableQuickSwitch")
        assertEquals(false, quick.intercept(LauncherGestureChain()))
        action(1)
        for (hook in hooks.values) {
            val chain = LauncherGestureChain()
            assertSame(chain.result, hook.intercept(chain))
            assertEquals(1, chain.calls)
        }
        assertTrue(actions.isEmpty())
        action(2)
        assertEquals(false, quick.intercept(LauncherGestureChain()))
        assertTrue(LauncherGestureHooks.swipeStopHooks(Stub::class.java, Any::class.java) { _, _ -> }.isEmpty())
    }

    @Test fun nativeFailureAndDisableDuringReleaseCannotDispatch() {
        val error = IllegalStateException("native gesture failed")
        val chain = LauncherGestureChain(callback, listOf(true, 1f, false)) { throw error }
        assertSame(error, assertThrows(IllegalStateException::class.java) { finish.intercept(chain) })
        assertEquals(1, chain.calls)
        finish.intercept(LauncherGestureChain(callback, listOf(true, 1f, false)) { action(1) })
        assertTrue(actions.isEmpty())
    }

    @Test fun ordinaryActionFailureKeepsTheNativeResultAndFatalStillPropagates() {
        failure = IllegalStateException("unavailable action")
        val chain = LauncherGestureChain(callback, listOf(true, 1f, false))
        assertSame(chain.result, finish.intercept(chain))
        assertEquals(1, chain.calls)
        failure = OutOfMemoryError("fatal")
        assertSame(failure, assertThrows(OutOfMemoryError::class.java) {
            finish.intercept(LauncherGestureChain(callback, listOf(true, 1f, false)))
        })
    }
}

internal class LauncherGestureChain(
    private val owner: Any? = null,
    private val args: List<Any?> = emptyList(),
    private val native: (List<Any?>) -> Unit = {},
) : XposedInterface.Chain {
    var result: Any? = Any()
    var calls = 0
    var replacement: List<Any?>? = null
    override fun getExecutable(): Executable = error("method lookup belongs to installation")
    override fun getThisObject(): Any = owner ?: error("unexpected receiver read")
    override fun getArgs(): List<Any?> = error("must not copy arguments")
    override fun getArg(index: Int): Any? = args[index]
    override fun proceed(): Any? { calls++; native(replacement ?: args); return result }
    override fun proceed(args: Array<Any?>): Any? { replacement = args.toList(); return proceed() }
    override fun proceedWith(receiver: Any): Any? = error("unused")
    override fun proceedWith(receiver: Any, args: Array<Any>): Any? = error("unused")
}
