package tv.withaibuild.customiuizer.mods

import android.app.Application
import android.content.res.ColorStateList
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.widget.TextView
import io.github.libxposed.api.XposedInterface
import java.lang.reflect.Executable
import java.lang.reflect.Field
import java.time.Duration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import tv.withaibuild.customiuizer.mods.SystemUIStatusBarHooks.NetSpeedTickAccess

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class NativeNetworkSpeedHookTest {
    @Test
    fun reapplyingClockAppearanceKeepsTheHostsStatefulTint() {
        val text = TextView(RuntimeEnvironment.getApplication())
        val colors = ColorStateList(
            arrayOf(intArrayOf(android.R.attr.state_selected), intArrayOf()),
            intArrayOf(0xff8899aa.toInt(), 0xff123456.toInt()),
        )
        text.setTextColor(colors)
        SystemUIStatusBarHooks.restoreNetSpeedClockAppearance(text, android.R.style.TextAppearance_Large)
        assertSame(colors, text.textColors)
        assertEquals(0xff123456.toInt(), text.currentTextColor)
        text.isSelected = true
        assertEquals(0xff8899aa.toInt(), text.currentTextColor)
    }

    @Test
    fun defaultAndInvalidIntervalsLeaveTheNativeSuccessorInPlace() {
        val owner = Controller()
        val handler = owner.mBgHandler
        val tick = checkNotNull(NetSpeedTickAccess.resolve(Controller::class.java))
        for (delay in listOf(4000L, 0L, -1000L, 11_000L)) {
            val before = handler.enqueues
            val hook = SystemUIStatusBarHooks.createNetSpeedIntervalHook(tick) { delay }
            val result = Any()
            val chain = Chain(handler, Message.obtain(handler, TICK)) {
                handler.sendEmptyMessageDelayed(TICK, 4000L)
                result
            }

            assertSame(result, hook.intercept(chain))
            assertEquals(1, chain.nativeCalls)
            assertEquals(before + 1, handler.enqueues)
            shadowOf(handler.looper).idleFor(Duration.ofMillis(3999))
            assertEquals(0, handler.delivered)
            shadowOf(handler.looper).idleFor(Duration.ofMillis(1))
            assertEquals(1, handler.delivered)
            handler.delivered = 0
        }
    }

    @Test
    fun customIntervalReplacesOnlyTheSuccessfulOwnedBackgroundTick() {
        val owner = Controller()
        val tick = checkNotNull(NetSpeedTickAccess.resolve(Controller::class.java))
        val hook = SystemUIStatusBarHooks.createNetSpeedIntervalHook(tick) { 1000L }
        val failure = IllegalStateException("native tick")
        val background = owner.mBgHandler
        val other = TickHandler(owner)
        val unrelated = Chain(other, Message.obtain(other, TICK)) { Unit }
        val failed = Chain(background, Message.obtain(background, TICK)) { throw failure }

        hook.intercept(unrelated)
        assertSame(failure, assertThrows(IllegalStateException::class.java) { hook.intercept(failed) })
        assertFalse(other.hasMessages(TICK))
        assertFalse(background.hasMessages(TICK))

        val chain = Chain(background, Message.obtain(background, TICK)) {
            background.sendEmptyMessageDelayed(TICK, 4000L)
        }
        hook.intercept(chain)
        assertEquals(1, chain.nativeCalls)
        assertEquals(2, background.enqueues)
        shadowOf(background.looper).idleFor(Duration.ofSeconds(1))
        assertEquals(1, background.delivered)
        assertFalse(background.hasMessages(TICK))
    }

    @Test
    fun customIntervalDoesNotRestartACancelledNativeTick() {
        val owner = Controller()
        val handler = owner.mBgHandler
        val tick = checkNotNull(NetSpeedTickAccess.resolve(Controller::class.java))
        val hook = SystemUIStatusBarHooks.createNetSpeedIntervalHook(tick) { 1000L }
        val cancelled = Chain(handler, Message.obtain(handler, TICK)) {
            handler.sendEmptyMessageDelayed(TICK, 4000L)
            handler.removeMessages(TICK)
        }
        hook.intercept(cancelled)
        assertEquals(1, cancelled.nativeCalls)
        assertEquals(1, handler.enqueues)
        assertFalse(handler.hasMessages(TICK))
    }

    @Test
    fun hiddenIconKeepsTheNativeIntervalUntilItIsVisibleAgain() {
        val owner = Controller()
        val handler = owner.mBgHandler
        val tick = checkNotNull(NetSpeedTickAccess.resolve(Controller::class.java))
        val hook = SystemUIStatusBarHooks.createNetSpeedIntervalHook(tick) { 1000L }
        val hidden = Chain(handler, Message.obtain(handler, TICK)) {
            handler.sendEmptyMessageDelayed(TICK, 4000L)
            owner.mNetworkSpeedState.visible = false
        }
        hook.intercept(hidden)
        assertEquals(1, handler.enqueues)
        shadowOf(handler.looper).idleFor(Duration.ofMillis(3999))
        assertEquals(0, handler.delivered)
        shadowOf(handler.looper).idleFor(Duration.ofMillis(1))
        assertEquals(1, handler.delivered)
        owner.mNetworkSpeedState.visible = true
        hook.intercept(Chain(handler, Message.obtain(handler, TICK)) {
            handler.sendEmptyMessageDelayed(TICK, 4000L)
        })
        shadowOf(handler.looper).idleFor(Duration.ofSeconds(1))
        assertEquals(2, handler.delivered)
        assertFalse(handler.hasMessages(TICK))
    }

    @Test
    fun samplerOnlyReadsNetworkCountersForDetailedVisibleBackgroundTicks() {
        val owner = Controller()
        val tick = checkNotNull(NetSpeedTickAccess.resolve(Controller::class.java))
        val resets = mutableListOf<Boolean>()
        var config = DetailedNetSpeedFormatSnapshot(1L, false, 1024, 2, 2, false)
        var reads = 0
        val hook = SystemUIStatusBarHooks.createDetailedNetSpeedSampleHook(
            tick, field(Controller::class.java, "mLastTime"), { reads++; config },
        ) { controller, reset ->
            assertSame(owner, controller)
            resets.add(reset)
        }
        fun runTick(handler: Handler = owner.mBgHandler, what: Int = TICK) {
            val message = Message.obtain(handler, what)
            val chain = Chain(handler, message) { assertSame(message, it) }
            hook.intercept(chain)
            assertEquals(1, chain.nativeCalls)
            assertEquals(0, chain.argumentCopies)
        }
        runTick(TickHandler(owner))
        runTick(what = 100004)
        owner.mNetworkSpeedState.visible = false
        runTick()
        assertEquals(0, reads)
        owner.mNetworkSpeedState.visible = true
        runTick()
        owner.mLastTime = 123L
        config = config.copy(speedStyle = 1)
        runTick()
        assertEquals(listOf(true), resets)
        config = config.copy(speedStyle = 3)
        runTick()
        assertEquals(listOf(true, false), resets)
    }

    @Test
    fun clearAndHiddenTextKeepTheirNativeArgumentsWithoutFormatting() {
        val owner = Controller()
        val custom = arrayOf<String?>("custom", "")
        val tick = checkNotNull(NetSpeedTickAccess.resolve(Controller::class.java))
        var config = DetailedNetSpeedFormatSnapshot(1L, false, 1024, 2, 2, false)
        var formats = 0
        val hook = SystemUIStatusBarHooks.createDetailedNetSpeedTextHook(
            field(Controller::class.java, "EMPTY"), tick, { config },
        ) { controller, current ->
            assertSame(owner, controller)
            assertSame(config, current)
            formats++
            custom
        }
        val shownInput = arrayOf("1", "KB/s")
        val clear = Chain(owner, owner.EMPTY) { assertSame(owner.EMPTY, it) }
        val hidden = Chain(owner, shownInput) { assertSame(shownInput, it) }

        hook.intercept(clear)
        owner.mNetworkSpeedState.visible = false
        hook.intercept(hidden)
        assertEquals(0, formats)
        assertEquals(0, clear.argumentCopies)
        assertEquals(0, hidden.argumentCopies)

        owner.mNetworkSpeedState.visible = true
        hook.intercept(Chain(owner, shownInput) { assertSame(custom, it) })
        assertEquals(1, formats)

        config = config.copy(speedStyle = 1)
        val native = Chain(owner, shownInput) { assertSame(shownInput, it) }
        hook.intercept(native)
        assertEquals(1, native.nativeCalls)
        assertEquals(0, native.argumentCopies)
        assertEquals(1, formats)
        config = config.copy(speedStyle = 3)
        hook.intercept(Chain(owner, shownInput) { assertSame(custom, it) })
        assertEquals(2, formats)
    }

    private fun field(owner: Class<*>, name: String): Field =
        owner.getDeclaredField(name).apply { isAccessible = true }

    private class NativeState(@JvmField var visible: Boolean = true)

    private class Controller {
        @JvmField val mBgHandler = TickHandler(this)
        @JvmField val mNetworkSpeedState = NativeState()
        @JvmField var mLastTime = 0L
        @JvmField val EMPTY = arrayOf("", "")
    }

    private class TickHandler(@JvmField val `this$0`: Controller) : Handler(Looper.getMainLooper()) {
        var enqueues = 0
        var delivered = 0
        override fun sendMessageAtTime(msg: Message, uptimeMillis: Long): Boolean {
            enqueues++
            return super.sendMessageAtTime(msg, uptimeMillis)
        }
        override fun handleMessage(msg: Message) { delivered++ }
    }

    private class Chain(
        val owner: Any,
        val argument: Any,
        val native: (Any?) -> Any?,
    ) : XposedInterface.Chain {
        var nativeCalls = 0
        var argumentCopies = 0
        override fun getExecutable(): Executable = error("unused")
        override fun getThisObject() = owner
        override fun getArg(index: Int): Any { assertEquals(0, index); return argument }
        override fun getArgs(): List<Any?> { argumentCopies++; return listOf(argument) }
        override fun proceed(): Any? { nativeCalls++; return native(argument) }
        override fun proceed(args: Array<Any?>): Any? { nativeCalls++; return native(args.single()) }
        override fun proceedWith(receiver: Any): Any? = error("unused")
        override fun proceedWith(receiver: Any, args: Array<Any>): Any? = error("unused")
    }

    private companion object {
        const val TICK = 200001
    }
}
