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
import androidx.appcompat.app.AlertDialog
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowDialog
import tv.withaibuild.customiuizer.mods.SystemLockScreenHooks
import tv.withaibuild.customiuizer.subs.CurrentWifiRequest
import tv.withaibuild.customiuizer.utils.WifiAutomaticSettings.Identity
import tv.withaibuild.customiuizer.utils.WifiNetworkAccess
import java.time.Duration
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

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
    private val scope = MainScope()
    private val replies = mutableListOf<Identity?>()
    private val address = "aa:bb:cc:dd:ee:ff"

    private class Transport(base: Context) : ContextWrapper(base) {
        var response: Bundle? = null
        var requests = 0
        var drop = false
        var holdReply = false
        var delayed: (() -> Unit)? = null
        override fun getApplicationContext() = this
        override fun sendOrderedBroadcast(intent: Intent, receiverPermission: String?, options: Bundle?,
            resultReceiver: BroadcastReceiver?, scheduler: Handler?, initialCode: Int, initialData: String?, initialExtras: Bundle?) {
            requests++
            check(intent.`package` == "android" && intent.action == WifiNetworkAccess.CURRENT)
            if (drop) return
            val send = {
                super.sendOrderedBroadcast(Intent(intent).setPackage(packageName), receiverPermission,
                    resultReceiver, scheduler, if (response == null) 0 else -1, null, response)
            }
            if (holdReply) delayed = send else send()
        }
    }

    private fun connected(name: String, bssid: String) = connectedWifiInfo(name.toByteArray(), bssid)

    @After fun cancelRequests() {
        reader.cancel()
        scope.cancel()
    }

    @Config(shadows = [CountingScanWifiShadow::class])
    @Test fun replacedLocalReadNeverBlocksMainOrPublishesThePreviousAccessPoint() {
        val observed = Shadow.extract<CountingScanWifiShadow>(app.getSystemService(WifiManager::class.java))
        val transport = Transport(app)
        val release = CountDownLatch(1)
        observed.holdConnection = release
        observed.setConnectionInfo(connected("Previous", address))
        try {
            reader.read(transport, scope) { replies.add(it) }
            queue.idle()
            assertTrue("main thread waited for ${observed.mainCalls}", observed.mainCalls.isEmpty())
            assertTrue(observed.connectionEntered.await(5, TimeUnit.SECONDS))
            assertTrue(replies.isEmpty())
            observed.setConnectionInfo(connected("Current", address))
            reader.read(transport, scope) {
                assertSame(Looper.getMainLooper(), Looper.myLooper())
                replies.add(it)
            }
        } finally {
            release.countDown()
        }
        awaitWifi { !reader.waiting }
        assertEquals(listOf(Identity("Current", address)), replies)
        assertEquals(0, transport.requests)
    }

    @Config(shadows = [CountingScanWifiShadow::class])
    @Test fun revokeWhileReadingDropsBothTheLocalIdentityAndTheSystemFallback() {
        val observed = Shadow.extract<CountingScanWifiShadow>(app.getSystemService(WifiManager::class.java))
        val transport = Transport(app)
        val release = CountDownLatch(1)
        observed.holdConnection = release
        observed.setConnectionInfo(connected("Home", address))
        try {
            reader.read(transport, scope) { replies.add(it) }
            queue.idle()
            assertTrue(observed.connectionEntered.await(5, TimeUnit.SECONDS))
            shadowOf(app).denyPermissions(Manifest.permission.ACCESS_FINE_LOCATION)
        } finally {
            release.countDown()
        }
        awaitWifi { !reader.waiting }
        assertEquals(listOf<Identity?>(null), replies)
        assertEquals(0, transport.requests)
    }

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
        reader.read(transport, scope) { replies.add(it) }
        awaitWifi { !reader.waiting }
        assertEquals(0, transport.requests)
        wifi.setConnectionInfo(connected("<unknown ssid>", "02:00:00:00:00:00"))
        reader.read(transport, scope) { replies.add(it) }
        awaitWifi { !reader.waiting }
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
            reader.read(transport, scope) { replies.add(it) }
            awaitWifi { !reader.waiting }
            reader.read(transport, scope, requireBssid = true) { replies.add(it) }
            awaitWifi { !reader.waiting }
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
        transport.holdReply = true
        reader.read(transport, scope) { fail("superseded") }
        awaitWifi { transport.requests == 1 }
        val stale = requireNotNull(transport.delayed)
        transport.holdReply = false
        reader.read(transport, scope) { replies.add(it) }
        stale()
        awaitWifi { !reader.waiting }
        assertEquals(listOf(Identity("Home", null)), replies)
        transport.holdReply = true
        reader.read(transport, scope) { fail("paused") }
        awaitWifi { transport.requests == 3 }
        reader.cancel()
        requireNotNull(transport.delayed).invoke()
        queue.idle()
        reader.read(transport, scope) { replies.add(it) }
        awaitWifi { transport.requests == 4 }
        shadowOf(app).denyPermissions(Manifest.permission.NEARBY_WIFI_DEVICES)
        requireNotNull(transport.delayed).invoke()
        queue.idle()
        assertEquals(listOf(Identity("Home", null), null), replies)
        shadowOf(app).grantPermissions(Manifest.permission.NEARBY_WIFI_DEVICES)
        transport.drop = true
        reader.read(transport, scope) { replies.add(it) }
        awaitWifi { transport.requests == 5 }
        assertTrue(reader.waiting)
        queue.idleFor(Duration.ofSeconds(3))
        assertFalse(reader.waiting)
        assertEquals(listOf(Identity("Home", null), null, null), replies)
    }
}

/** Drain the paused main looper without advancing scan cooldowns or ordered-broadcast deadlines. */
internal fun awaitWifi(done: () -> Boolean) {
    val main = shadowOf(Looper.getMainLooper())
    repeat(5_000) {
        main.idle()
        if (done()) return
        Thread.sleep(1)
    }
    assertTrue("Wi-Fi work did not settle", done())
}

internal fun openWifiDialog(action: () -> Unit): AlertDialog {
    val previous = ShadowDialog.getLatestDialog()
    action()
    awaitWifi { ShadowDialog.getLatestDialog()?.let { it !== previous && it.isShowing } == true }
    return ShadowDialog.getLatestDialog() as AlertDialog
}
