package tv.withaibuild.customiuizer.mods.vpn

import android.Manifest
import android.app.Application
import android.location.LocationManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiInfo
import android.os.Handler
import android.os.Looper
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowNetwork
import org.robolectric.shadows.ShadowNetworkCapabilities
import tv.withaibuild.customiuizer.mods.vpn.VpnAutoSwitchPolicy.NetworkDecision.*
import tv.withaibuild.customiuizer.utils.VpnAutoSwitchSettings.Exclusions
import tv.withaibuild.customiuizer.utils.WifiAutomaticSettings.Identity

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class VpnNetworkMonitorTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val callbacks get() = shadowOf(app.getSystemService(ConnectivityManager::class.java)).networkCallbacks
    private val rules = Exclusions(setOf(Identity("Home", null)))
    private val home = ShadowNetwork.newInstance(101)
    private val mobile = ShadowNetwork.newInstance(102)
    private var changes = 0
    private val monitor = VpnNetworkMonitor(app, Handler(Looper.getMainLooper())) { changes++ }

    @Before fun setup() {
        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_BACKGROUND_LOCATION,
            Manifest.permission.ACCESS_WIFI_STATE, Manifest.permission.NEARBY_WIFI_DEVICES)
        shadowOf(app.getSystemService(LocationManager::class.java)).setLocationEnabled(true)
    }

    @After fun close() = monitor.close()

    private fun caps(transport: Int) = ShadowNetworkCapabilities.newInstance().apply {
        shadowOf(this).addTransportType(transport)
        shadowOf(this).addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    private fun wifi(name: String, mac: String = "aa:bb:cc:dd:ee:ff") =
        caps(NetworkCapabilities.TRANSPORT_WIFI).apply {
            shadowOf(this).setTransportInfo(WifiInfo.Builder().setSsid(name.toByteArray()).setBssid(mac).build())
        }

    @Test fun bestNetworkHandoffsIgnoreStaleEventsAndDuplicateCapabilities() {
        assertEquals(WAIT, monitor.decision(rules))
        val callback = callbacks.single()
        callback.onAvailable(home)
        assertEquals(WAIT, monitor.decision(rules))
        callback.onCapabilitiesChanged(home, wifi("Home"))
        assertEquals(EXCLUDE, monitor.decision(rules))
        callback.onCapabilitiesChanged(home, wifi("Home", "aa:bb:cc:dd:ee:11"))
        assertEquals(1, changes)
        callback.onAvailable(mobile)
        assertEquals(WAIT, monitor.decision(rules))
        callback.onCapabilitiesChanged(mobile, caps(NetworkCapabilities.TRANSPORT_CELLULAR))
        callback.onLost(home)
        callback.onCapabilitiesChanged(home, wifi("Home"))
        assertEquals(ALLOW, monitor.decision(rules))
        callback.onLost(mobile)
        assertEquals(WAIT, monitor.decision(rules))
        callback.onAvailable(home)
        callback.onCapabilitiesChanged(home, wifi("home"))
        assertEquals(ALLOW, monitor.decision(rules))
        callback.onCapabilitiesChanged(home, wifi("Home"))
        assertEquals(EXCLUDE, monitor.decision(rules))
        monitor.close()
        val count = changes
        callback.onLost(home)
        assertEquals(count, changes)
        assertTrue(callbacks.isEmpty())
    }

    @Test fun revokingAndRestoringAccessOnTheSameWifiReplacesOnlyTheAffectedCallback() {
        val location = shadowOf(app.getSystemService(LocationManager::class.java))
        assertEquals(ALLOW, monitor.decision(Exclusions()))
        assertTrue(callbacks.isEmpty())
        monitor.decision(rules)
        val initial = callbacks.single()
        initial.onAvailable(home)
        initial.onCapabilitiesChanged(home, wifi("Home"))
        assertEquals(EXCLUDE, monitor.decision(rules))
        assertFalse(monitor.wifiAccessChanged())
        location.setLocationEnabled(false)
        assertTrue(monitor.wifiAccessChanged())
        assertEquals(WAIT, monitor.decision(rules))
        val denied = callbacks.single()
        assertNotSame(initial, denied)
        denied.onAvailable(home)
        denied.onCapabilitiesChanged(home, wifi("Home"))
        assertEquals(WAIT, monitor.decision(rules))
        location.setLocationEnabled(true)
        assertTrue(monitor.wifiAccessChanged())
        assertEquals(WAIT, monitor.decision(rules))
        val restored = callbacks.single()
        restored.onAvailable(home)
        restored.onCapabilitiesChanged(home, wifi("Home"))
        initial.onCapabilitiesChanged(home, wifi("Other"))
        assertEquals(EXCLUDE, monitor.decision(rules))
        assertEquals(ALLOW, monitor.decision(Exclusions()))
        assertTrue(callbacks.isEmpty())
    }

    @Test fun exactAccessPointNeedsBothIdentifiersAndRejectsVpnOverlays() {
        val exact = Exclusions(setOf(Identity("Home", "aa:bb:cc:dd:ee:ff")))
        monitor.decision(exact)
        val callback = callbacks.single()
        callback.onAvailable(home)
        fun checkCaps(value: NetworkCapabilities, expected: VpnAutoSwitchPolicy.NetworkDecision) {
            callback.onCapabilitiesChanged(home, value)
            assertEquals(expected, monitor.decision(exact))
        }
        checkCaps(wifi("Home"), EXCLUDE)
        checkCaps(wifi("Home", "02:00:00:00:00:00"), WAIT)
        checkCaps(wifi("Home", "aa:bb:cc:dd:ee:44"), ALLOW)
        checkCaps(wifi("Other"), ALLOW)
        checkCaps(wifi("Home").apply { shadowOf(this).addTransportType(NetworkCapabilities.TRANSPORT_VPN) }, WAIT)
        checkCaps(caps(NetworkCapabilities.TRANSPORT_WIFI), WAIT)
    }

    @Test fun missingLocationOnlySuspendsSpecificWifiAndReplacedSubscriptionsCannotDriveDecisions() {
        shadowOf(app.getSystemService(LocationManager::class.java)).setLocationEnabled(false)
        monitor.decision(rules)
        val first = callbacks.single()
        first.onAvailable(home)
        first.onCapabilitiesChanged(home, wifi("Home"))
        assertEquals(WAIT, monitor.decision(rules))
        first.onAvailable(mobile)
        first.onCapabilitiesChanged(mobile, caps(NetworkCapabilities.TRANSPORT_CELLULAR))
        assertEquals(ALLOW, monitor.decision(rules))
        val all = rules.copy(allWifi = true)
        assertEquals(WAIT, monitor.decision(all))
        val second = callbacks.single()
        assertNotSame(first, second)
        second.onAvailable(home)
        second.onCapabilitiesChanged(home, caps(NetworkCapabilities.TRANSPORT_WIFI))
        first.onLost(mobile)
        assertEquals(EXCLUDE, monitor.decision(all))
        val cellular = Exclusions(mobile = true)
        monitor.decision(cellular)
        val third = callbacks.single()
        third.onAvailable(home)
        third.onCapabilitiesChanged(home, caps(NetworkCapabilities.TRANSPORT_WIFI))
        assertEquals(ALLOW, monitor.decision(cellular))
        third.onAvailable(mobile)
        third.onCapabilitiesChanged(mobile, caps(NetworkCapabilities.TRANSPORT_CELLULAR))
        assertEquals(EXCLUDE, monitor.decision(cellular))
        shadowOf(app.getSystemService(LocationManager::class.java)).setLocationEnabled(true)
        assertEquals(WAIT, monitor.decision(rules))
        callbacks.single().onAvailable(home)
        callbacks.single().onCapabilitiesChanged(home, wifi("Home"))
        assertEquals(EXCLUDE, monitor.decision(rules))
    }
}
