package tv.withaibuild.customiuizer.mods

import android.content.Context
import android.provider.Settings
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.view.KeyEvent
import android.view.ViewConfiguration
import io.github.libxposed.api.XposedInterface
import java.time.Duration
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers
import tv.withaibuild.customiuizer.MainModule

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34],application=android.app.Application::class)
class PowerKeyLifecycleTest {
    private val context get()=RuntimeEnvironment.getApplication()
    private val saved=Controls.controlsConfig
    private val savedPrefs=MainModule.mPrefs.getAll()
    class Policy(context: Context) {
        @JvmField val mContext=context
        @JvmField val mPowerManager=context.getSystemService(PowerManager::class.java)
        @JvmField val mHandler=Handler(Looper.getMainLooper())
        @JvmField val mBroadcastWakeLock=mPowerManager.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"test-power-chord")
        fun interceptKeyBeforeQueueing(event: KeyEvent,flags: Int): Int=41
    }
    private lateinit var policy: Policy
    private val delay get()=(ViewConfiguration.getLongPressTimeout()+500).toLong()
    @Before fun setup() {
        policy=Policy(context)
        Controls.controlsConfig=Controls.ControlsSnapshot(powerFlash=true)
        for(name in listOf("isPowerPressed","isVolumePressed"))
            ReflectionHelpers.setStaticField(Controls::class.java,name,false)
        shadowOf(policy.mPowerManager).turnScreenOn(false)
    }
    @After fun cleanup() {
        screenOn()
        policy.mHandler.removeCallbacksAndMessages(null)
        MainModule.mPrefs.replaceSnapshot(savedPrefs)
        Controls.controlsConfig=saved
    }
    @Test fun quickReleaseAndRepressCannotBorrowThePreviousDeadline() {
        val hook=hook()
        assertEquals(0,hook.intercept(Chain(event(10))))
        idle(100)
        hook.intercept(Chain(event(10,KeyEvent.ACTION_UP)))
        shadowOf(policy.mPowerManager).turnScreenOn(false)
        assertEquals(0,hook.intercept(Chain(event(110))))
        idle(delay-100)
        assertEquals("the first press must not fire for the second press",0,torchRequests())
        idle(100)
        assertEquals(1,torchRequests())
    }
    @Test fun screenOnCancelsPendingPowerWorkWithoutRemovingOtherPolicyMessages() {
        val hook=hook()
        var foreign=0
        policy.mHandler.postDelayed({ foreign++ },delay)
        hook.intercept(Chain(event(10)))
        screenOn()
        idle(delay)
        assertEquals(0,torchRequests())
        assertEquals(1,foreign)
    }
    @Test fun repeatedDownCannotRestartALongPressThatAlreadyFired() {
        val hook=hook()
        hook.intercept(Chain(event(10)))
        idle(delay)
        assertEquals(1,torchRequests())
        hook.intercept(Chain(event(10,repeat=2)))
        idle(delay)
        assertEquals(1,torchRequests())
        val up=Chain(event(10,KeyEvent.ACTION_UP))
        assertEquals(41,hook.intercept(up))
        assertEquals(1,up.nativeCalls)
    }
    @Test fun canceledPressDoesNotWakeTheDeviceOrRunItsTimeout() {
        val hook=hook()
        hook.intercept(Chain(event(10)))
        val canceled=KeyEvent(10,20,KeyEvent.ACTION_UP,KeyEvent.KEYCODE_POWER,0,0,3,0,
            KeyEvent.FLAG_FROM_SYSTEM or KeyEvent.FLAG_CANCELED)
        assertEquals(0,hook.intercept(Chain(canceled)))
        idle(delay)
        assertEquals(0,torchRequests())
        assertFalse(policy.mPowerManager.isInteractive)
    }
    @Test fun aPhysicalVolumeChordCancelsPowerTimeoutButUnrelatedInputDoesNot() {
        val power=hook()
        val volume=Controls.volumeMediaButtonsHook(requireNotNull(KeyPolicyAccess.resolve(Policy::class.java, volume = true)))
        power.intercept(Chain(event(10)))
        // Both hooks share the policy entry. Non-volume input cannot retire power ownership.
        volume.intercept(Chain(KeyEvent(KeyEvent.ACTION_DOWN,KeyEvent.KEYCODE_HOME)))
        volume.intercept(Chain(KeyEvent(20,20,KeyEvent.ACTION_DOWN,KeyEvent.KEYCODE_VOLUME_DOWN,0,0,3,0,
            KeyEvent.FLAG_FROM_SYSTEM or KeyEvent.FLAG_VIRTUAL_HARD_KEY)))
        assertTrue(ReflectionHelpers.getStaticField(Controls::class.java,"isPowerPressed"))
        var foreign=0
        policy.mHandler.postDelayed({ foreign++ },delay)
        val chord=Chain(KeyEvent(20,20,KeyEvent.ACTION_DOWN,KeyEvent.KEYCODE_VOLUME_DOWN,0,0,3,0,KeyEvent.FLAG_FROM_SYSTEM))
        assertEquals(41,volume.intercept(chord))
        assertEquals(1,chord.nativeCalls)
        idle(delay)
        assertEquals("a volume chord must retire the pending torch action",0,torchRequests())
        assertEquals(1,foreign)
        // With media actions disabled the power hook is the only installed key hook.
        power.intercept(Chain(event(30)))
        val volumeOnly = Chain(KeyEvent(40,40,KeyEvent.ACTION_DOWN,KeyEvent.KEYCODE_VOLUME_UP,0,0,3,0,KeyEvent.FLAG_FROM_SYSTEM))
        assertEquals(41, power.intercept(volumeOnly))
        assertEquals(1, volumeOnly.nativeCalls)
        idle(delay)
        assertEquals(0, torchRequests())
    }
    @Test fun neitherKeyHookTreatsAnOldVolumeRepeatAsANewPowerChord() {
        val power = hook()
        val volume = Controls.volumeMediaButtonsHook(requireNotNull(KeyPolicyAccess.resolve(Policy::class.java, volume = true)))
        val initial = KeyEvent(1, 1, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_VOLUME_UP, 0, 0, 3, 0, KeyEvent.FLAG_FROM_SYSTEM)
        val stale = KeyEvent.changeTimeRepeat(initial, 120, 2)
        val canceled = KeyEvent(130, 130, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_VOLUME_UP, 0, 0, 3, 0,
            KeyEvent.FLAG_FROM_SYSTEM or KeyEvent.FLAG_CANCELED)
        assertEquals(0, power.intercept(Chain(event(100))))
        for (entry in listOf(power, volume)) {
            for (ignored in listOf(stale, canceled)) {
                val chain = Chain(ignored)
                assertEquals(41, entry.intercept(chain))
                assertEquals(1, chain.nativeCalls)
                assertTrue(ReflectionHelpers.getStaticField(Controls::class.java, "isPowerPressed"))
            }
        }
        idle(delay)
        assertEquals(listOf(true), commands())
    }
    @Test fun nativeFailureEscapesUnchangedAndUnrelatedKeysProceedOnce() {
        val failure=IllegalStateException("native")
        val hook=hook()
        val native=Chain(KeyEvent(KeyEvent.ACTION_DOWN,KeyEvent.KEYCODE_HOME),failure)
        assertSame(failure,runCatching { hook.intercept(native) }.exceptionOrNull())
        assertEquals(1,native.nativeCalls)
        val unowned=Chain(event(10,repeat=1))
        assertEquals(41,hook.intercept(unowned))
        assertEquals(1,unowned.nativeCalls)
        idle(delay)
        assertEquals(0,torchRequests())
    }

    @Test fun secondHoldTurnsOffOurLightWithoutChangingPickupOrHoldingTheCpuAwake() {
        Settings.System.putInt(context.contentResolver, "pick_up_gesture_wakeup_mode", 1)
        val power = hook()
        power.intercept(Chain(event(10)))
        idle(delay)
        assertEquals(listOf(true), commands())
        assertEquals(1, Settings.System.getInt(context.contentResolver, "pick_up_gesture_wakeup_mode"))
        assertFalse(org.robolectric.shadows.ShadowPowerManager.getLatestWakeLock()?.isHeld == true)
        publishTorch(1)
        power.intercept(Chain(event(10, KeyEvent.ACTION_UP)))
        idle(6000)
        assertEquals(0, wakeCalls())
        assertEquals(1, wakeCalls(reason = 1))
        assertEquals(1, wakeCalls(detail = "com.android.systemui:RAPID_CHARGE"))
        assertEquals(1, wakeCalls(source = "other"))
        power.intercept(Chain(event(9000)))
        idle(delay)
        assertEquals(listOf(true, false), commands())
        assertEquals(1, wakeCalls())
        screenOn()
        assertEquals(2, torchRequests())
    }

    @Test fun disablingRetiresBothPendingAndActiveWorkAndRestoresNativeDispatch() {
        val power = hook()
        fun enable(value: Boolean) {
            MainModule.mPrefs.put("controls_powerflash", value)
            Controls.refreshControlsSnapshot()
            idle(0)
        }
        power.intercept(Chain(event(1)))
        enable(false)
        idle(delay)
        assertEquals(0, torchRequests())
        assertEquals(41, power.intercept(Chain(event(2))))
        enable(true)
        power.intercept(Chain(event(3)))
        idle(delay)
        publishTorch(1)
        enable(false)
        assertEquals(listOf(true, false), commands())
        assertEquals(1, wakeCalls())
        screenOn()
        assertEquals(2, torchRequests())
    }

    @Test fun externalAndRejectedLightsDoNotLeavePickupBlockedOrTurnOffAForeignLight() {
        val power = hook()
        publishTorch(1)
        power.intercept(Chain(event(1)))
        idle(delay)
        screenOn()
        assertEquals(0, torchRequests())
        publishTorch(0)
        power.intercept(Chain(event(2)))
        idle(delay)
        assertEquals("a pending request must not suppress pickup", 1, wakeCalls())
        idle(6000)
        assertEquals(1, wakeCalls())
        power.intercept(Chain(event(3)))
        idle(delay)
        publishTorch(1)
        publishTorch(0)
        publishTorch(1)
        screenOn()
        assertEquals(listOf(true, true), commands())
        assertEquals(1, wakeCalls())
    }

    @Test fun defaultDisplayWakeClosesOurLightOnceEvenBeforeSystemUiPublishesState() {
        hook().intercept(Chain(event(1)))
        idle(delay)
        Controls.powerWakingHook().intercept(Chain(event(0), args = listOf(2, 1)))
        idle(0)
        assertEquals(listOf(true), commands())
        screenOn()
        screenOn()
        assertEquals(listOf(true, false), commands())
        assertEquals(1, wakeCalls())
    }

    @Test fun shortcutOnlyRewritesTheVolumeDoubleClickAndLeavesNativeFailuresIntact() {
        val trigger = Controls.shortcutTriggerHook(Policy::class.java.getDeclaredField("mContext"))
        val args = listOf(null, "double_click_volume_down", null, true)
        val inactive = Chain(event(0), args = args)
        assertEquals(41, trigger.intercept(inactive))
        assertNull(inactive.rewritten)
        Controls.controlsConfig = Controls.ControlsSnapshot(volumeDownDtTorch = true)
        val volume = Chain(event(0), args = args)
        assertEquals(41, trigger.intercept(volume))
        assertEquals(1, volume.nativeCalls)
        assertEquals(listOf("turn_on_torch", "double_click_volume_down", null, true), volume.rewritten?.toList())
        for (reason in listOf(null, "camera_key", "triggered_by_power", "double_click_power_key")) {
            val native = Chain(event(0), args = listOf("launch_camera", reason, null, false))
            assertEquals(41, trigger.intercept(native))
            assertNull(native.rewritten)
            assertEquals(1, native.nativeCalls)
        }
        val error = IllegalStateException("native")
        val failed = Chain(event(0), error, args)
        assertSame(error, runCatching { trigger.intercept(failed) }.exceptionOrNull())
        assertEquals(1, failed.nativeCalls)
    }

    private fun commands() = shadowOf(context).broadcastIntents.filter { it.action == "miui.intent.action.TOGGLE_TORCH" }
        .map {
            assertEquals("com.android.systemui", it.`package`)
            assertTrue(it.hasExtra("miui.intent.extra.IS_ENABLE"))
            it.getBooleanExtra("miui.intent.extra.IS_ENABLE", false)
        }

    private fun publishTorch(state: Int) {
        Settings.Global.putInt(context.contentResolver, "torch_state", state)
        idle(0)
    }

    private fun wakeCalls(reason: Int = 0, detail: String = "com.android.systemui:PICK_UP", source: String = "com.android.systemui"): Int {
        val native = Chain(event(0), args = listOf(null, 0L, reason, detail, 1000, source, 1000))
        Controls.pickupWakeHook().intercept(native)
        return native.nativeCalls
    }
    private fun event(time: Long,action: Int=KeyEvent.ACTION_DOWN,repeat: Int=0)=
        KeyEvent(time,time+action,action,KeyEvent.KEYCODE_POWER,repeat,0,3,0,KeyEvent.FLAG_FROM_SYSTEM)
    private fun idle(ms: Long)=shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))
    private fun torchRequests()=shadowOf(context).broadcastIntents.count { it.action=="miui.intent.action.TOGGLE_TORCH" }
    private fun hook() = Controls.powerKeyHook(requireNotNull(KeyPolicyAccess.resolve(Policy::class.java, volume = false)))
    private fun screenOn() {
        val native = Chain(event(0), args = listOf(0, 1))
        Controls.powerWakingHook().intercept(native)
        assertEquals(1, native.nativeCalls)
        idle(0)
    }
    private inner class Chain(private val event: KeyEvent,private val failure: Throwable?=null,
        private val args: List<Any?> = listOf(event,0)): XposedInterface.Chain {
        var nativeCalls=0
        var rewritten: Array<Any?>? = null
        override fun getExecutable()=policy.javaClass.getDeclaredMethod("interceptKeyBeforeQueueing",KeyEvent::class.java,Int::class.javaPrimitiveType)
        override fun getThisObject(): Any=policy
        override fun getArgs(): List<Any?> = args
        override fun getArg(index: Int): Any? = args[index]
        override fun proceed(): Any { nativeCalls++; failure?.let { throw it }; return 41 }
        override fun proceed(args: Array<Any?>): Any { rewritten = args; return proceed() }
        override fun proceedWith(receiver: Any): Any=throw AssertionError("receiver changed")
        override fun proceedWith(receiver: Any,args: Array<Any?>): Any=throw AssertionError("receiver changed")
    }
}
