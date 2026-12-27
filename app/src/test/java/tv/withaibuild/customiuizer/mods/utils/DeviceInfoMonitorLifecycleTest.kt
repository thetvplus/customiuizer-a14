package tv.withaibuild.customiuizer.mods.utils

import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.os.PowerManager
import android.view.View
import android.widget.FrameLayout
import java.time.Duration
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import tv.withaibuild.customiuizer.utils.PrefMap
import tv.withaibuild.customiuizer.MainModule
import tv.withaibuild.customiuizer.mods.SystemUIStatusBarHooks

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34],application=android.app.Application::class)
class DeviceInfoMonitorLifecycleTest {
    private val context get()=RuntimeEnvironment.getApplication()
    private val handlers=ArrayList<Handler>()
    private val state get()=field("monitorState").get(null) as DeviceInfoMonitorState
    private val monitor=200021
    private val update=100021

    private class Controller(@JvmField val mContext: Context) {
        @JvmField val mBgHandler = Handler(Looper.getMainLooper())
    }

    private class Dispatcher {
        val registered = mutableSetOf<View>()
        fun addDarkReceiver(view: View) { registered.add(view) }
        fun removeDarkReceiver(view: View) { registered.remove(view) }
    }

    @Test fun samplingFollowsTheAttachedReadingAndReusesTheControllerAfterDisable() {
        val activity = Robolectric.buildActivity(android.app.Activity::class.java).setup()
        val parent = FrameLayout(activity.get())
        activity.get().setContentView(parent)
        val main = shadowOf(Looper.getMainLooper())
        val prefs = MainModule.mPrefs
        val saved = prefs.getAll()
        val key = "system_statusbar_showdevicetemperature"
        val controller = Controller(context)
        val icon = FrameLayout(parent.context).apply { setTag(SystemUIStatusBarHooks.textIconTagId, 92) }
        val network = View(parent.context)
        val dispatcher = Dispatcher()
        val loader = requireNotNull(javaClass.classLoader)
        parent.addView(network)
        val netTint = CustomTextIconTintRoute.register(network, loader, "network-speed-row2", dispatcher)
        SystemUIStatusBarHooks.registerStatusbarTextIcon(icon)
        val tint = CustomTextIconTintRoute.register(icon, loader, "left", dispatcher)
        try {
            prefs.put(key, true)
            prefs.put("system_statusbar_batterytempandcurrent", true)
            DeviceInfoMonitor.bindController(controller)
            main.idle()
            assertNull(field("activeBgHandler").get(null))
            parent.addView(icon)
            main.idle()
            val first = field("activeBgHandler").get(null) as Handler
            assertTrue(first.hasMessages(monitor))
            assertFalse((field("config").get(null) as DeviceInfoConfig).showBatteryDetail)
            call("applyReading", state.activeMainHandlerId, 92, "34°C")
            assertEquals(View.VISIBLE, icon.visibility)
            assertTrue(icon in dispatcher.registered)
            prefs.put(key, false)
            DeviceInfoMonitor.requestRefresh()
            main.idle()
            assertFalse(first.hasMessages(monitor))
            assertNull(field("activeBgHandler").get(null))
            assertNull(field("screenReceiver").get(null))
            assertEquals(View.GONE, icon.visibility)
            assertEquals(setOf(network), dispatcher.registered)
            prefs.put(key, true)
            DeviceInfoMonitor.requestRefresh()
            main.idle()
            val second = field("activeBgHandler").get(null) as Handler
            assertNotSame(first, second)
            assertTrue(second.hasMessages(monitor))
            call("applyReading", state.activeMainHandlerId, 92, "35°C")
            assertTrue(icon in dispatcher.registered)
            parent.removeView(icon)
            parent.addView(icon)
            main.idle()
            assertSame(second, field("activeBgHandler").get(null))
            parent.removeView(icon)
            main.idle()
            assertNull(field("activeBgHandler").get(null))
            assertFalse(second.hasMessages(monitor))
            assertEquals(setOf(network), dispatcher.registered)
        } finally {
            tint.release("test-end")
            netTint.release("test-end")
            field("controller").set(null, null)
            prefs.replaceSnapshot(saved)
            activity.pause().stop().destroy()
            main.idle()
        }
    }

    @Before fun setup() {
        call("stopMonitoring")
        configure(true)
        shadowOf(context.getSystemService(PowerManager::class.java)).turnScreenOn(true)
    }
    @After fun cleanup() {
        handlers.forEach { it.removeCallbacksAndMessages(null) }
        call("stopMonitoring")
        field("config").set(null,null)
    }
    @Test fun refreshDuringAnInFlightTickKeepsOneImmediateWakeup() {
        var ticks=0
        val handler=object: Handler(Looper.getMainLooper()) {
            override fun handleMessage(msg: Message) { ticks++ }
        }.also(handlers::add)
        val id=state.startNewGeneration()
        field("activeBgHandler").set(null,handler)
        // A settings/screen event has already queued a fresh read while an old
        // read completes. Its finally block must not add another periodic chain.
        handler.sendEmptyMessage(monitor)
        repeat(32) { call("scheduleNextTick",id) }
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(1,ticks)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(60))
        assertEquals("no duplicate delayed wakeups may survive the refresh",1,ticks)
    }
    @Test fun screenOffAndStopClearUiMessagesOnTheirOwningHandler() {
        start()
        val main=field("activeMainHandler").get(null) as Handler
        val bg=field("activeBgHandler").get(null) as Handler
        main.sendEmptyMessage(update)
        receiver().onReceive(context,Intent(Intent.ACTION_SCREEN_OFF))
        assertFalse(main.hasMessages(update))
        assertFalse(bg.hasMessages(monitor))
        val data=Class.forName(DeviceInfoMonitor::class.java.name+"\$DeviceData").declaredConstructors.single()
            .apply { isAccessible=true }.newInstance("","reading")
        call("publishReadings",field("config").get(null),data,state.activeBgHandlerId)
        assertFalse("a read finishing after screen-off cannot enqueue UI work",main.hasMessages(update))
        main.sendEmptyMessage(update)
        call("stopMonitoring")
        assertFalse(main.hasMessages(update))
        assertFalse(bg.hasMessages(monitor))
        assertNull(field("activeContext").get(null))
        assertNull(field("screenReceiver").get(null))
    }
    @Test fun disabledFeatureCannotRestartWhenTheNativeControllerIsRebuilt() {
        configure(false)
        start()
        assertNull(field("activeBgHandler").get(null))
        assertNull(field("activeMainHandler").get(null))
        assertNull(field("screenReceiver").get(null))
    }
    @Test fun chargingOnlySleepsUntilAChargeTransitionButTemperatureKeepsSampling() {
        val prefs = PrefMap().apply {
            put("system_statusbar_batterytempandcurrent", true)
            put("system_statusbar_batterytempandcurrent_incharge", true)
        }
        field("config").set(null, call("buildConfig", prefs))
        start()
        val bg = field("activeBgHandler").get(null) as Handler
        val looper = shadowOf(Looper.getMainLooper())
        fun battery(status: Int) {
            receiver().onReceive(context, Intent(Intent.ACTION_BATTERY_CHANGED)
                .putExtra(android.os.BatteryManager.EXTRA_STATUS, status))
            looper.idle()
        }
        battery(android.os.BatteryManager.BATTERY_STATUS_DISCHARGING)
        assertFalse(bg.hasMessages(monitor))
        battery(android.os.BatteryManager.BATTERY_STATUS_CHARGING)
        assertTrue(bg.hasMessages(monitor))
        battery(android.os.BatteryManager.BATTERY_STATUS_FULL)
        assertFalse(bg.hasMessages(monitor))
        prefs.put("system_statusbar_showdevicetemperature", true)
        field("config").set(null, call("buildConfig", prefs))
        receiver().onReceive(context, Intent(Intent.ACTION_SCREEN_ON))
        looper.idle()
        assertTrue(bg.hasMessages(monitor))
    }

    @Test fun batteryTemperatureAndVoltageUseBroadcastsAndPollOnlyWhenValuesAreMissing() {
        val prefs = PrefMap().apply {
            put("system_statusbar_showdevicetemperature", true)
            put("system_statusbar_showdevicetemperature_content", "2")
            put("system_statusbar_batterytempandcurrent", true)
            put("system_statusbar_batterytempandcurrent_content", "6")
        }
        field("config").set(null, call("buildConfig", prefs))
        start()
        val bg = field("activeBgHandler").get(null) as Handler
        val main = shadowOf(Looper.getMainLooper())
        fun sample(temp: Int, millivolts: Int?) {
            receiver().onReceive(context, Intent(Intent.ACTION_BATTERY_CHANGED).apply {
                putExtra(android.os.BatteryManager.EXTRA_TEMPERATURE, temp)
                if (millivolts != null) putExtra(android.os.BatteryManager.EXTRA_VOLTAGE, millivolts)
            })
        }
        main.idle()
        sample(312, 4160)
        main.idle()
        assertEquals(true to "4.16V", state.getLastPublished(91))
        assertEquals(true to "31.2℃", state.getLastPublished(92))
        assertFalse(bg.hasMessages(monitor))
        sample(312, 4160)
        assertFalse(bg.hasMessages(monitor))
        sample(315, 4160)
        assertTrue(bg.hasMessages(monitor))
        main.idle()
        assertEquals(true to "31.5℃", state.getLastPublished(92))
        assertFalse(bg.hasMessages(monitor))
        sample(315, null)
        main.idle()
        assertTrue(bg.hasMessages(monitor))
        receiver().onReceive(context, Intent(Intent.ACTION_SCREEN_OFF))
        sample(320, 4120)
        assertFalse(bg.hasMessages(monitor))
        receiver().onReceive(context, Intent(Intent.ACTION_SCREEN_ON))
        main.idle()
        assertEquals(true to "4.12V", state.getLastPublished(91))
        assertEquals(true to "32.0℃", state.getLastPublished(92))
        assertFalse(bg.hasMessages(monitor))
    }

    @Test fun latestSampleWinsWhenTheMainHandlerIsBehind() {
        start()
        val bg = field("activeBgHandler").get(null) as Handler
        bg.removeMessages(monitor)
        val cfg = field("config").get(null)
        val id = state.activeBgHandlerId
        val sample = Class.forName(DeviceInfoMonitor::class.java.name+"\$DeviceData").declaredConstructors.single()
            .apply { isAccessible = true }
        val main = shadowOf(Looper.getMainLooper())
        call("publishReadings", cfg, sample.newInstance("", "first"), id)
        main.idle()
        assertEquals(true to "first", state.getLastPublished(92))
        call("publishReadings", cfg, sample.newInstance("", "second"), id)
        call("publishReadings", cfg, sample.newInstance("", "first"), id)
        main.idle()
        assertEquals(true to "first", state.getLastPublished(92))
    }

    @Test fun initiallySleepingHostDoesNotScheduleASysfsRead() {
        shadowOf(context.getSystemService(PowerManager::class.java)).turnScreenOn(false)
        start()
        val bg=field("activeBgHandler").get(null) as Handler
        assertFalse(state.screenOn)
        assertFalse(bg.hasMessages(monitor))
        receiver().onReceive(context,Intent(Intent.ACTION_SCREEN_ON))
        assertTrue(bg.hasMessages(monitor))
    }
    @Test fun registrationFailureReleasesPartialInitializationAndPropagatesTheCause() {
        for(failure in listOf(IllegalStateException("registration failed"),OutOfMemoryError("fatal"))) {
            val broken=object: android.content.ContextWrapper(context) {
                override fun registerReceiver(receiver: android.content.BroadcastReceiver?,filter: android.content.IntentFilter?,flags: Int): Intent? = throw failure
            }
            val thrown=runCatching { call("startMonitoring",broken,Looper.getMainLooper()) }.exceptionOrNull()
            assertSame(failure,thrown?.cause)
            assertNull(field("activeBgHandler").get(null))
            assertNull(field("activeMainHandler").get(null))
            assertNull(field("activeContext").get(null))
            assertNull(field("screenReceiver").get(null))
        }
    }
    @Test fun replacedReceiverCannotWakeTheNewOwner() {
        start()
        val old=receiver()
        start()
        val bg=field("activeBgHandler").get(null) as Handler
        receiver().onReceive(context,Intent(Intent.ACTION_SCREEN_OFF))
        old.onReceive(context,Intent(Intent.ACTION_SCREEN_ON))
        assertFalse(state.screenOn)
        assertFalse(bg.hasMessages(monitor))
    }
    private fun configure(enabled: Boolean) {
        val prefs=PrefMap().apply { put("system_statusbar_showdevicetemperature",enabled) }
        field("config").set(null,call("buildConfig",prefs))
    }
    private fun start() {
        call("startMonitoring",context,Looper.getMainLooper())
        for(name in listOf("activeMainHandler","activeBgHandler"))
            (field(name).get(null) as? Handler)?.let(handlers::add)
    }
    private fun receiver()=field("screenReceiver").get(null) as android.content.BroadcastReceiver
    private fun field(name: String)=DeviceInfoMonitor::class.java.getDeclaredField(name).apply { isAccessible=true }
    private fun call(name: String,vararg args: Any?): Any? = DeviceInfoMonitor::class.java.declaredMethods
        .single { it.name==name }.apply { isAccessible=true }.invoke(DeviceInfoMonitor,*args)
}
