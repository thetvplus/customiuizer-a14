package tv.withaibuild.customiuizer

import android.app.Application
import android.app.NotificationManager
import android.app.UiModeManager
import android.bluetooth.BluetoothAdapter
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.media.AudioManager
import android.net.Uri
import android.net.wifi.WifiManager
import android.nfc.NfcAdapter
import android.os.Looper
import android.provider.Settings
import android.telephony.SubscriptionManager
import android.telephony.TelephonyManager
import com.android.systemui.Dependency
import com.android.systemui.statusbar.policy.HotspotController
import com.android.systemui.statusbar.policy.LocationController
import com.android.systemui.statusbar.policy.ZenModeController
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowBluetoothAdapter
import org.robolectric.shadows.ShadowBroadcastReceiver
import org.robolectric.shadows.ShadowNfcAdapter
import org.robolectric.shadows.ShadowSubscriptionManager
import org.robolectric.shadows.ShadowToast
import org.robolectric.shadows.ShadowUIModeManager
import org.robolectric.shadows.ShadowWifiManager
import org.robolectric.shadows.ShadowWindowManagerGlobal
import tv.withaibuild.customiuizer.mods.GlobalActionToggles
import tv.withaibuild.customiuizer.mods.GlobalActionSystemServerHooks
import tv.withaibuild.customiuizer.mods.GlobalActions
import tv.withaibuild.customiuizer.mods.LauncherGestureChain
import tv.withaibuild.customiuizer.mods.utils.ModuleHelper
import java.lang.reflect.Proxy
import java.util.concurrent.ConcurrentLinkedQueue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, shadows = [GlobalRadioActionTest.Sender::class,
    GlobalRadioActionTest.Wifi::class, GlobalRadioActionTest.Bluetooth::class, GlobalRadioActionTest.Nfc::class,
    GlobalRadioActionTest.Night::class])
class GlobalRadioActionTest {
    private val app = RuntimeEnvironment.getApplication()
    private val receiver = GlobalActions.mSBReceiver
    private val radios = listOf("WiFi", "Bluetooth", "NFC")

    companion object {
        private var sender = "com.android.systemui"
        private val calls = ConcurrentLinkedQueue<String>()
        private val onMain = ConcurrentLinkedQueue<String>()
        private var enabled = false
        private var accepted = false
        private var denied = false
        private const val MANUAL_NIGHT = "dark_mode_enable_by_setting"
        private var configuredNightMode = UiModeManager.MODE_NIGHT_AUTO
        private val requests = mutableListOf<Boolean>()
        private var resetNightMarker = false
        private var markerAtRequest: String? = null
        private var profile = AudioManager.RINGER_MODE_NORMAL
        private var zenMode = 0
        private const val VOICE = 7
        private const val DATA = 9
        private var switchDataDuringRead = false
        private var simState = TelephonyManager.SIM_STATE_READY

        private fun record(name: String, enable: Boolean? = null): Boolean {
            val call = "$name:${enable ?: "read"}"
            calls.add(call)
            if (Looper.myLooper() === Looper.getMainLooper()) onMain.add(call)
            if (denied) throw SecurityException("radio denied")
            return if (enable == null) enabled else accepted
        }
    }

    @Implements(BroadcastReceiver::class)
    class Sender : ShadowBroadcastReceiver() {
        @Implementation fun getSentFromPackage() = sender
    }

    @Implements(WifiManager::class)
    class Wifi : ShadowWifiManager() {
        @Implementation override fun isWifiEnabled() = record("WiFi")
        @Implementation override fun setWifiEnabled(value: Boolean) = record("WiFi", value)
    }

    @Implements(BluetoothAdapter::class)
    class Bluetooth : ShadowBluetoothAdapter() {
        @Implementation override fun isEnabled() = record("Bluetooth")
        @Implementation override fun enable() = record("Bluetooth", true)
        @Implementation override fun disable() = record("Bluetooth", false)
    }

    @Implements(NfcAdapter::class)
    class Nfc : ShadowNfcAdapter() {
        @Implementation override fun isEnabled() = record("NFC")
        @Implementation override fun enable() = record("NFC", true)
        @Implementation override fun disable() = record("NFC", false)
    }

    @Implements(UiModeManager::class)
    class Night : ShadowUIModeManager() {
        @Implementation override fun getNightMode() = configuredNightMode

        @Implementation fun setNightModeActivated(active: Boolean): Boolean {
            requests.add(active)
            val resolver = RuntimeEnvironment.getApplication().contentResolver
            markerAtRequest = Settings.System.getString(resolver, MANUAL_NIGHT)
            if (resetNightMarker) Settings.System.putInt(resolver, MANUAL_NIGHT, 0)
            if (denied) throw SecurityException("night mode denied")
            return accepted
        }
    }

    // SystemUI dependencies retain the same identity for the lifetime of a class loader.
    private object Zen : ZenModeController {
        var ready = true
        var policyWrites = 0
        fun isZenAvailable() = ready
        fun isZenModeOn() = false // Controller callback has not caught up yet.
        fun setZen(mode: Int, @Suppress("UNUSED_PARAMETER") reason: String) {
            zenMode = mode
            if (mode != 0) policyWrites++
        }
    }

    @Implements(NotificationManager::class)
    class Notifications {
        @Implementation fun getZenMode(): Int {
            record("Zen")
            return zenMode
        }

        @Implementation fun setZenMode(mode: Int, condition: Uri?, reason: String) {
            if (record("Zen[$mode,$condition,$reason]", true)) zenMode = mode
        }
    }

    @Implements(TelephonyManager::class)
    class Cellular {
        private var subscription = VOICE

        @Implementation fun createForSubscriptionId(id: Int): TelephonyManager {
            record("bind[$id]")
            val phone = Shadow.newInstanceOf(TelephonyManager::class.java)
            Shadow.extract<Cellular>(phone).subscription = id
            return phone
        }

        @Implementation fun isDataCapable() = true
        @Implementation fun getSimState() = simState

        @Implementation fun isDataEnabled(): Boolean {
            record("data[$subscription]")
            if (switchDataDuringRead) ShadowSubscriptionManager.setDefaultDataSubscriptionId(VOICE)
            return subscription == VOICE
        }

        @Implementation fun setDataEnabledForReason(reason: Int, value: Boolean) {
            // MIUI enqueues the request. The setting can still hold its previous value.
            record("data[$subscription,$reason]", value)
        }
    }

    @Implements(AudioManager::class)
    class Ringer {
        @Implementation fun getRingerMode(): Int {
            record("Ringer")
            return profile
        }

        @Implementation fun setRingerMode(value: Int) {
            if (record("Ringer[$value]", true)) profile = value
        }
    }

    @Implements(className = "com.android.internal.view.RotationPolicy", isInAndroidSdk = false)
    class Rotation {
        companion object {
            @JvmStatic @Implementation
            fun isRotationLocked(@Suppress("UNUSED_PARAMETER") context: Context): Boolean = record("Rotation")
        }
    }

    private class Location : LocationController {
        var active = false
        fun isLocationEnabled() = active
        fun setLocationEnabled(enable: Boolean): Boolean {
            requests.add(enable)
            if (denied) throw SecurityException("location denied")
            return accepted
        }
    }

    private class Hotspot : HotspotController {
        var supported = true
        @JvmField var mHotspotState = 11
        @JvmField var mWaitingForTerminalState = false
        fun isHotspotEnabled() = mHotspotState == 13
        fun isHotspotSupported() = supported
        fun setHotspotEnabled(enable: Boolean) {
            requests.add(enable)
            if (denied) throw SecurityException("tethering denied")
        }
    }

    private class Brightness(@JvmField val context: Context) {
        @JvmField var autoBrightnessAvailable = true
        @JvmField var enabled = false
        var stored = false
        var allowWrite = true
        var reads = 0
        var offMain = false
        fun updateAutoBrightness() {
            reads++
            offMain = offMain || Looper.myLooper() != Looper.getMainLooper()
            enabled = autoBrightnessAvailable && stored
        }
        fun toggleAutoBrightness() {
            enabled = !enabled
            requests.add(enabled)
            // The native method updates its cache even if the setting write failed.
            if (allowWrite) stored = enabled
        }
    }

    @Before fun register() {
        sender = "com.android.systemui"
        enabled = false
        accepted = false
        denied = false
        requests.clear()
        configuredNightMode = UiModeManager.MODE_NIGHT_AUTO
        resetNightMarker = false
        markerAtRequest = null
        profile = AudioManager.RINGER_MODE_NORMAL
        zenMode = 0
        switchDataDuringRead = false
        simState = TelephonyManager.SIM_STATE_READY
        shadowOf(app.packageManager).setSystemFeature(PackageManager.FEATURE_NFC, true)
        ShadowNfcAdapter.setNfcHardwareExists(true)
        // Android's adapter constructor calls getService(), which itself reads isEnabled().
        requireNotNull(NfcAdapter.getDefaultAdapter(app))
        calls.clear()
        onMain.clear()
        app.registerReceiver(receiver, IntentFilter().apply {
            (radios + listOf("GPS", "Hotspot", "NightMode", "AutoRotation", "SoundProfile", "ZenMode", "MobileData")).forEach {
                addAction(GlobalActions.ACTION_PREFIX + "Toggle" + it)
            }
        }, Context.RECEIVER_EXPORTED)
    }

    @After fun unregister() {
        app.unregisterReceiver(receiver)
        ModuleHelper.unregisterModuleReceiver("autoBrightnessReceiver")
        Dependency.location = null
        Dependency.hotspot = null
        Dependency.zen = null
        Zen.ready = true
        Zen.policyWrites = 0
    }

    private fun action(name: String) = Intent(GlobalActions.ACTION_PREFIX + "Toggle" + name).setPackage(app.packageName)

    private fun send(name: String): Int {
        ShadowToast.reset()
        val results = mutableListOf<Int>()
        app.sendOrderedBroadcast(action(name), null, object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) { results.add(resultCode) }
        }, null, GlobalActions.ACTION_UNHANDLED, null, null)
        awaitWifi { results.isNotEmpty() }
        return results.single()
    }

    @Test fun rejectedRequestsNeverReportSuccess() {
        for (name in radios) {
            calls.clear()
            assertEquals(name, GlobalActions.ACTION_FAILED, send(name))
            assertEquals(listOf("$name:read", "$name:true"), calls.toList())
            assertEquals(app.getString(R.string.preference_unavailable), ShadowToast.getTextOfLatestToast())
        }
    }

    @Test fun acceptedRequestsReadAndWriteOnceOffTheUiThreadInBothDirections() {
        accepted = true
        val labels = listOf(R.string.toggle_wifi_on to R.string.toggle_wifi_off,
            R.string.toggle_bt_on to R.string.toggle_bt_off, R.string.toggle_nfc_on to R.string.toggle_nfc_off)
        for ((index, name) in radios.withIndex()) for (state in listOf(true, false)) {
            enabled = state
            calls.clear()
            assertEquals(name, GlobalActions.ACTION_HANDLED, send(name))
            assertEquals(listOf("$name:read", "$name:${!state}"), calls.toList())
            assertTrue("SystemUI main thread calls $onMain", onMain.isEmpty())
            val label = if (state) labels[index].second else labels[index].first
            assertEquals(app.getString(label), ShadowToast.getTextOfLatestToast())
        }
    }

    @Test fun senderRejectionAndServiceExceptionsBothFinishWithoutWriting() {
        sender = "synthetic.untrusted"
        assertEquals(GlobalActions.ACTION_FAILED, send("WiFi"))
        assertTrue(calls.isEmpty())
        assertNull(ShadowToast.getTextOfLatestToast())
        sender = "com.android.systemui"
        denied = true
        assertEquals(GlobalActions.ACTION_FAILED, send("WiFi"))
        assertEquals(listOf("WiFi:read"), calls.toList())
    }

    @Test fun ordinaryGestureBroadcastAlsoRunsOffMain() {
        accepted = true
        ShadowToast.reset()
        app.sendBroadcast(action("WiFi"))
        awaitWifi { ShadowToast.getTextOfLatestToast() != null }
        assertEquals(app.getString(R.string.toggle_wifi_on), ShadowToast.getTextOfLatestToast())
        assertEquals(listOf("WiFi:read", "WiFi:true"), calls.toList())
        assertTrue(onMain.isEmpty())
    }

    @Test fun legacyGpsActionAndSummaryDescribeTheSystemLocationSwitch() {
        val title = app.getString(R.string.system_secureqs_location_title)
        assertEquals("ToggleGPS", GlobalActionToggles.broadcastAction(3))
        assertEquals(title, app.getString(requireNotNull(GlobalActionToggles.labelResId(3))))
        assertEquals(title, app.resources.getStringArray(R.array.global_toggles)[2])
    }

    @Test fun locationRepliesRespectTheControllersDecisionAndDoNotReportRefusalAsSuccess() {
        val location = Location()
        Dependency.location = location
        assertEquals(GlobalActions.ACTION_FAILED, send("GPS"))
        assertEquals(app.getString(R.string.preference_unavailable), ShadowToast.getTextOfLatestToast())
        accepted = true
        assertEquals(GlobalActions.ACTION_HANDLED, send("GPS"))
        assertEquals(app.getString(R.string.toggle_gps_on), ShadowToast.getTextOfLatestToast())
        location.active = true
        assertEquals(GlobalActions.ACTION_HANDLED, send("GPS"))
        assertEquals(app.getString(R.string.toggle_gps_off), ShadowToast.getTextOfLatestToast())
        denied = true
        assertEquals(GlobalActions.ACTION_FAILED, send("GPS"))
        assertEquals(app.getString(R.string.preference_unavailable), ShadowToast.getTextOfLatestToast())
        assertEquals(listOf(true, true, false, false), requests)
    }

    @Test fun hotspotOnlySwitchesFromAnAvailableTerminalState() {
        val hotspot = Hotspot()
        Dependency.hotspot = hotspot
        hotspot.mWaitingForTerminalState = true
        assertEquals(GlobalActions.ACTION_FAILED, send("Hotspot"))
        hotspot.mWaitingForTerminalState = false
        for (state in listOf(10, 12)) {
            hotspot.mHotspotState = state
            assertEquals(GlobalActions.ACTION_FAILED, send("Hotspot"))
            assertEquals(app.getString(R.string.preference_unavailable), ShadowToast.getTextOfLatestToast())
        }
        hotspot.mHotspotState = 11
        hotspot.supported = false
        assertEquals(GlobalActions.ACTION_FAILED, send("Hotspot"))
        assertTrue(requests.isEmpty())
        hotspot.supported = true
        for (state in listOf(11, 13, 14)) {
            hotspot.mHotspotState = state
            assertEquals(GlobalActions.ACTION_HANDLED, send("Hotspot"))
            val label = if (state == 13) R.string.toggle_hotspot_off else R.string.toggle_hotspot_on
            assertEquals(app.getString(label), ShadowToast.getTextOfLatestToast())
        }
        assertEquals(listOf(true, false, true), requests)
        denied = true
        assertEquals(GlobalActions.ACTION_FAILED, send("Hotspot"))
        assertEquals(app.getString(R.string.preference_unavailable), ShadowToast.getTextOfLatestToast())
    }

    @Test fun nightActionInvertsTheVisibleThemeIncludingScheduledAndAutomaticModes() {
        accepted = true
        val resolver = app.contentResolver
        val before = Settings.System.getString(resolver, MANUAL_NIGHT)
        val qualifiers = RuntimeEnvironment.getQualifiers()
        try {
            for (mode in listOf(UiModeManager.MODE_NIGHT_AUTO, UiModeManager.MODE_NIGHT_CUSTOM,
                UiModeManager.MODE_NIGHT_YES, UiModeManager.MODE_NIGHT_NO)) {
                configuredNightMode = mode
                for (active in listOf(true, false)) {
                    RuntimeEnvironment.setQualifiers(if (active) "+night" else "+notnight")
                    assertEquals(active, app.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK ==
                        Configuration.UI_MODE_NIGHT_YES)
                    requests.clear()
                    assertEquals(GlobalActions.ACTION_HANDLED, send("NightMode"))
                    assertEquals(listOf(!active), requests)
                    assertEquals("1", markerAtRequest)
                    assertEquals(1, Settings.System.getInt(resolver, MANUAL_NIGHT))
                }
            }
        } finally {
            RuntimeEnvironment.setQualifiers(qualifiers)
            Settings.System.putString(resolver, MANUAL_NIGHT, before)
        }
    }

    @Test fun rejectedNightActionLeavesNoManualOverride() {
        val resolver = app.contentResolver
        val before = Settings.System.getString(resolver, MANUAL_NIGHT)
        try {
            for (previous in listOf(null, "0", "1")) for (throws in listOf(false, true)) {
                denied = throws
                Settings.System.putString(resolver, MANUAL_NIGHT, previous)
                assertEquals(GlobalActions.ACTION_FAILED, send("NightMode"))
                assertEquals("1", markerAtRequest)
                assertEquals(previous, Settings.System.getString(resolver, MANUAL_NIGHT))
            }
            denied = false
            resetNightMarker = true
            Settings.System.putString(resolver, MANUAL_NIGHT, null)
            assertEquals(GlobalActions.ACTION_FAILED, send("NightMode"))
            assertEquals("A schedule reset must win over rollback", "0", Settings.System.getString(resolver, MANUAL_NIGHT))
        } finally {
            Settings.System.putString(resolver, MANUAL_NIGHT, before)
        }
    }

    @Test fun brightnessGestureUsesLiveModeWhenTheControlCenterTileIsNotListening() {
        val brightness = Brightness(app).apply { stored = true }
        GlobalActionSystemServerHooks.autoBrightnessReceiverHook().intercept(LauncherGestureChain(brightness))
        sender = "synthetic.untrusted"
        assertEquals(GlobalActions.ACTION_FAILED, send("AutoBrightness"))
        assertEquals(0, brightness.reads)
        assertTrue(requests.isEmpty())
        sender = "com.miui.home"
        val result = send("AutoBrightness")
        assertEquals(listOf(false), requests)
        assertFalse(brightness.stored)
        assertEquals(GlobalActions.ACTION_HANDLED, result)
        assertEquals(app.getString(R.string.toggle_autobright_off), ShadowToast.getTextOfLatestToast())
        brightness.enabled = true
        assertEquals(GlobalActions.ACTION_HANDLED, send("AutoBrightness"))
        assertEquals(listOf(false, true), requests)
        assertTrue(brightness.stored)
        assertEquals(app.getString(R.string.toggle_autobright_on), ShadowToast.getTextOfLatestToast())
        assertFalse(brightness.offMain)
    }

    @Test fun brightnessRejectionRestoresTheControllerCacheAndDoesNotReportSuccess() {
        val brightness = Brightness(app).apply { allowWrite = false }
        GlobalActionSystemServerHooks.autoBrightnessReceiverHook().intercept(LauncherGestureChain(brightness))
        val result = send("AutoBrightness")
        assertEquals(listOf(true), requests)
        assertFalse(brightness.enabled)
        assertEquals(GlobalActions.ACTION_FAILED, result)
        assertEquals(app.getString(R.string.preference_unavailable), ShadowToast.getTextOfLatestToast())
        brightness.autoBrightnessAvailable = false
        assertEquals(GlobalActions.ACTION_FAILED, send("AutoBrightness"))
        assertEquals("Unavailable controller must not write", 1, requests.size)
    }

    @Test fun failedBrightnessConstructionCannotReplaceTheWorkingReceiver() {
        val hook = GlobalActionSystemServerHooks.autoBrightnessReceiverHook()
        val good = Brightness(app)
        hook.intercept(LauncherGestureChain(good))
        val broken = Brightness(app)
        val error = IllegalStateException("unfinished initialization")
        val chain = LauncherGestureChain(broken) { throw error }
        assertSame(error, assertThrows(IllegalStateException::class.java) { hook.intercept(chain) })
        assertEquals(1, chain.calls)
        send("AutoBrightness")
        assertTrue("The original controller must still own the action", good.stored)
        assertFalse(broken.stored)
    }

    @Config(shadows = [Notifications::class])
    @Test fun zenGestureKeepsVisualSuppressionPolicyAndTogglesTheLiveMode() {
        Dependency.zen = Zen
        accepted = true
        for ((before, after) in listOf(0 to 1, 1 to 0, 2 to 0, 3 to 0)) {
            zenMode = before
            calls.clear()
            assertEquals(GlobalActions.ACTION_HANDLED, send("ZenMode"))
            assertEquals(0, Zen.policyWrites)
            assertEquals(after, zenMode)
            assertEquals(listOf("Zen:read", "Zen[$after,null,DNDTile]:true", "Zen:read"), calls.toList())
            assertNull(ShadowToast.getTextOfLatestToast())
        }
        assertTrue(onMain.isEmpty())
    }

    @Config(shadows = [Notifications::class])
    @Test fun zenGestureRespectsSetupAndServiceRejection() {
        Dependency.zen = Zen
        Zen.ready = false
        assertEquals(GlobalActions.ACTION_FAILED, send("ZenMode"))
        assertTrue(calls.isEmpty())
        Zen.ready = true
        assertEquals(GlobalActions.ACTION_FAILED, send("ZenMode"))
        assertEquals(0, zenMode)
        assertEquals(app.getString(R.string.preference_unavailable), ShadowToast.getTextOfLatestToast())
        assertEquals(0, Zen.policyWrites)
    }

    @Config(shadows = [Cellular::class])
    @Test fun mobileDataUsesTheDataSubscriptionAndSkipsWritesDuringASwitch() {
        ShadowSubscriptionManager.setDefaultDataSubscriptionId(DATA)
        try {
            assertEquals(GlobalActions.ACTION_HANDLED, send("MobileData"))
            assertEquals(listOf("bind[$DATA]:read", "data[$DATA]:read", "data[$DATA,0]:true"), calls.toList())
            assertEquals(app.getString(R.string.toggle_mobiledata_on), ShadowToast.getTextOfLatestToast())
            calls.clear()
            switchDataDuringRead = true
            assertEquals(GlobalActions.ACTION_FAILED, send("MobileData"))
            assertEquals(listOf("bind[$DATA]:read", "data[$DATA]:read"), calls.toList())
            assertEquals(app.getString(R.string.preference_unavailable), ShadowToast.getTextOfLatestToast())
            assertTrue(onMain.isEmpty())
        } finally {
            ShadowSubscriptionManager.setDefaultDataSubscriptionId(SubscriptionManager.INVALID_SUBSCRIPTION_ID)
        }
    }

    @Config(shadows = [Cellular::class])
    @Test fun mobileDataFallsBackToTheFirstActiveSimAndRequiresReadyState() {
        val subscriptions = shadowOf(app.getSystemService(SubscriptionManager::class.java)!!)
        ShadowSubscriptionManager.setDefaultDataSubscriptionId(SubscriptionManager.INVALID_SUBSCRIPTION_ID)
        subscriptions.setActiveSubscriptionInfos()
        try {
            assertEquals(GlobalActions.ACTION_FAILED, send("MobileData"))
            assertTrue(calls.isEmpty())
            subscriptions.setActiveSubscriptionInfos(
                ShadowSubscriptionManager.SubscriptionInfoBuilder.newBuilder().setId(VOICE).buildSubscriptionInfo(),
                ShadowSubscriptionManager.SubscriptionInfoBuilder.newBuilder().setId(DATA).buildSubscriptionInfo()
            )
            simState = TelephonyManager.SIM_STATE_NOT_READY
            assertEquals(GlobalActions.ACTION_FAILED, send("MobileData"))
            assertEquals(listOf("bind[$VOICE]:read"), calls.toList())
            calls.clear()
            simState = TelephonyManager.SIM_STATE_READY
            assertEquals(GlobalActions.ACTION_HANDLED, send("MobileData"))
            assertEquals(listOf("bind[$VOICE]:read", "data[$VOICE]:read", "data[$VOICE,0]:false"), calls.toList())
            assertEquals(app.getString(R.string.toggle_mobiledata_off), ShadowToast.getTextOfLatestToast())
            assertTrue(onMain.isEmpty())
        } finally {
            subscriptions.setActiveSubscriptionInfos()
        }
    }

    @Config(shadows = [Ringer::class])
    @Test fun soundProfileOnlyReportsTheModeAppliedByAudioService() {
        // Fixed-volume and single-volume configurations can ignore a void setter.
        assertEquals(GlobalActions.ACTION_FAILED, send("SoundProfile"))
        assertEquals(AudioManager.RINGER_MODE_NORMAL, profile)
        assertEquals(app.getString(R.string.preference_unavailable), ShadowToast.getTextOfLatestToast())
        accepted = true
        for ((mode, label) in listOf(
            AudioManager.RINGER_MODE_SILENT to R.string.toggle_sound_silent,
            AudioManager.RINGER_MODE_VIBRATE to R.string.toggle_sound_vibrate,
            AudioManager.RINGER_MODE_NORMAL to R.string.toggle_sound_normal
        )) {
            calls.clear()
            assertEquals(GlobalActions.ACTION_HANDLED, send("SoundProfile"))
            assertEquals(listOf("Ringer:read", "Ringer[$mode]:true", "Ringer:read"), calls.toList())
            assertEquals(mode, profile)
            assertEquals(app.getString(label), ShadowToast.getTextOfLatestToast())
        }
        calls.clear()
        profile = -1
        assertEquals(GlobalActions.ACTION_FAILED, send("SoundProfile"))
        assertEquals(listOf("Ringer:read"), calls.toList())
        assertTrue(onMain.isEmpty())
    }

    @Config(shadows = [Rotation::class])
    @Test fun rotationGestureTargetsTheActiveUserAndLocksAtTheSystemAngle() {
        val resolver = app.contentResolver
        val auto = Settings.System.ACCELEROMETER_ROTATION
        val angle = Settings.System.USER_ROTATION
        val oldMode = Settings.System.getString(resolver, auto)
        val oldAngle = Settings.System.getString(resolver, angle)
        val service = Class.forName("android.view.WindowManagerGlobal").getDeclaredField("sWindowManagerService")
            .apply { isAccessible = true }
        val original = ShadowWindowManagerGlobal.getWindowManagerService()
        val writes = ConcurrentLinkedQueue<String>()
        try {
            // The SystemUI process user's settings deliberately differ from the foreground user's.
            Settings.System.putInt(resolver, auto, 0)
            Settings.System.putInt(resolver, angle, 3)
            service.set(null, Proxy.newProxyInstance(service.type.classLoader, arrayOf(service.type)) { _, method, args ->
                when (method.name) {
                    "freezeRotation", "thawRotation" -> {
                        val lock = method.name == "freezeRotation"
                        writes.add(method.name + args.orEmpty().contentToString())
                        if (record("WindowManager", lock)) enabled = lock
                        null
                    }
                    else -> method.invoke(original, *args.orEmpty())
                }
            })
            accepted = true
            assertEquals(GlobalActions.ACTION_HANDLED, send("AutoRotation"))
            assertEquals(listOf("freezeRotation[-1]"), writes.toList())
            assertEquals(app.getString(R.string.toggle_autorotate_off), ShadowToast.getTextOfLatestToast())
            assertEquals(GlobalActions.ACTION_HANDLED, send("AutoRotation"))
            assertEquals(listOf("freezeRotation[-1]", "thawRotation[]"), writes.toList())
            assertEquals(app.getString(R.string.toggle_autorotate_on), ShadowToast.getTextOfLatestToast())
            accepted = false
            assertEquals(GlobalActions.ACTION_FAILED, send("AutoRotation"))
            assertEquals(app.getString(R.string.preference_unavailable), ShadowToast.getTextOfLatestToast())
            assertEquals(3, writes.size)
            assertTrue(onMain.isEmpty())
            assertEquals(0, Settings.System.getInt(resolver, auto))
            assertEquals(3, Settings.System.getInt(resolver, angle))
        } finally {
            service.set(null, original)
            Settings.System.putString(resolver, auto, oldMode)
            Settings.System.putString(resolver, angle, oldAngle)
        }
    }
}
