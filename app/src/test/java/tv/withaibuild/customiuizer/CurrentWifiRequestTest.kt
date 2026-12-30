package tv.withaibuild.customiuizer

import android.Manifest
import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.location.LocationManager
import android.net.wifi.SupplicantState
import android.net.wifi.WifiInfo
import android.net.wifi.WifiManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import tv.withaibuild.customiuizer.mods.SystemLockScreenHooks
import tv.withaibuild.customiuizer.subs.CurrentWifiRequest
import tv.withaibuild.customiuizer.utils.WifiAutomaticSettings.Identity
import tv.withaibuild.customiuizer.utils.WifiNetworkAccess
import java.time.Duration

internal fun connectedWifiInfo(ssid: ByteArray, bssid: String): WifiInfo =
    WifiInfo.Builder().setSsid(ssid).setBssid(bssid).build().also {
        shadowOf(it).setSupplicantState(SupplicantState.COMPLETED)
    }

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class CurrentWifiRequestTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val wifi get() = shadowOf(app.getSystemService(WifiManager::class.java))
    private val queue get() = shadowOf(Looper.getMainLooper())
    private val reader = CurrentWifiRequest()
    private val replies = mutableListOf<Identity?>()
    private val address = "aa:bb:cc:dd:ee:ff"

    private class Transport(base: Context) : ContextWrapper(base) {
        var response: Bundle? = null
        var requests = 0
        var drop = false
        override fun getApplicationContext() = this
        override fun sendOrderedBroadcast(intent: Intent, receiverPermission: String?, options: Bundle?,
            resultReceiver: BroadcastReceiver?, scheduler: Handler?, initialCode: Int, initialData: String?, initialExtras: Bundle?) {
            requests++
            check(intent.`package` == "android" && intent.action == WifiNetworkAccess.CURRENT)
            if (!drop) super.sendOrderedBroadcast(Intent(intent).setPackage(packageName), receiverPermission,
                resultReceiver, scheduler, if (response == null) 0 else -1, null, response)
        }
    }

    private fun connected(name: String, bssid: String) = connectedWifiInfo(name.toByteArray(), bssid)

    @Before fun setup() {
        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.NEARBY_WIFI_DEVICES)
        shadowOf(app.getSystemService(LocationManager::class.java)).setLocationEnabled(false)
        wifi.setConnectionInfo(connected("<unknown ssid>", "02:00:00:00:00:00"))
    }

    @Test fun locationOffReadsOnlyTheCurrentNameAndAddressAndRejectsDisconnectedState() {
        val info = connected("Home", address)
        wifi.setConnectionInfo(info)
        val result = requireNotNull(WifiNetworkAccess.connectedForSettings(app))
        assertEquals(setOf("ssid", "bssid"), result.keySet())
        val transport = Transport(app).apply { response = result }
        reader.read(transport) { replies.add(it) }
        assertEquals(0, transport.requests)
        wifi.setConnectionInfo(connected("<unknown ssid>", "02:00:00:00:00:00"))
        reader.read(transport) { replies.add(it) }
        queue.idle()
        assertEquals(1, transport.requests)
        assertEquals(listOf(Identity("Home", address), Identity("Home", address)), replies)
        assertFalse(reader.waiting)
        shadowOf(info).setSupplicantState(SupplicantState.DISCONNECTED)
        wifi.setConnectionInfo(info)
        assertNull(WifiNetworkAccess.connectedForSettings(app))
        assertFalse(app.getSystemService(LocationManager::class.java).isLocationEnabled)
    }

    @Test fun aVisibleNameAndAddressDuringAssociationAreNotACurrentConnection() {
        val info = connected("Home", address)
        val transport = Transport(app)
        for (state in listOf(SupplicantState.ASSOCIATING, SupplicantState.FOUR_WAY_HANDSHAKE, SupplicantState.DISCONNECTED)) {
            shadowOf(info).setSupplicantState(state)
            wifi.setConnectionInfo(info)
            assertNull(WifiNetworkAccess.connectedForSettings(app))
            reader.read(transport) { replies.add(it) }
            reader.read(transport, requireBssid = true) { replies.add(it) }
            assertFalse(reader.waiting)
        }
        assertEquals(List<Identity?>(6) { null }, replies)
        assertEquals(0, transport.requests)
    }

    @Test fun lockScreenRequiresTheConnectedAccessPointEvenWithLocationOff() {
        val saved = MainModule.mPrefs.getAll()
        try {
            wifi.setWifiState(WifiManager.WIFI_STATE_ENABLED)
            val key = "system_noscreenlock_wifi"
            val info = connected("Home", address)
            wifi.setConnectionInfo(info)
            MainModule.mPrefs.put(key, setOf("AA:BB:CC:DD:EE:FF|Home"))
            assertTrue(SystemLockScreenHooks.isTrustedWiFi(app))
            shadowOf(info).setSupplicantState(SupplicantState.FOUR_WAY_HANDSHAKE)
            assertFalse(SystemLockScreenHooks.isTrustedWiFi(app))
            wifi.setConnectionInfo(connected("Home", "aa:bb:cc:dd:ee:00"))
            assertFalse(SystemLockScreenHooks.isTrustedWiFi(app))
            MainModule.mPrefs.put(key, setOf("02:00:00:00:00:00|Home"))
            wifi.setConnectionInfo(connected("Home", "02:00:00:00:00:00"))
            assertFalse(SystemLockScreenHooks.isTrustedWiFi(app))
        } finally {
            MainModule.mPrefs.replaceSnapshot(saved)
        }
    }

    @Test fun newRequestPauseRevocationAndTimeoutCannotPublishStaleIdentities() {
        val transport = Transport(app).apply { response = Bundle().apply { putString("ssid", "\"Home\"") } }
        reader.read(transport) { fail("superseded") }
        reader.read(transport) { replies.add(it) }
        queue.idle()
        assertEquals(listOf(Identity("Home", null)), replies)
        reader.read(transport) { fail("paused") }
        reader.cancel()
        queue.idle()
        reader.read(transport) { replies.add(it) }
        shadowOf(app).denyPermissions(Manifest.permission.NEARBY_WIFI_DEVICES)
        queue.idle()
        assertEquals(listOf(Identity("Home", null), null), replies)
        shadowOf(app).grantPermissions(Manifest.permission.NEARBY_WIFI_DEVICES)
        transport.drop = true
        reader.read(transport) { replies.add(it) }
        assertTrue(reader.waiting)
        queue.idleFor(Duration.ofSeconds(3))
        assertFalse(reader.waiting)
        assertEquals(listOf(Identity("Home", null), null, null), replies)
    }
}
