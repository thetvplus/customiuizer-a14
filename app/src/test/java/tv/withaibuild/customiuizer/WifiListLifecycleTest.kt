package tv.withaibuild.customiuizer

import android.Manifest
import android.app.Application
import android.content.Context
import android.content.Intent
import android.location.LocationManager
import android.net.wifi.ScanResult
import android.net.wifi.SupplicantState
import android.net.wifi.WifiManager
import android.net.wifi.WifiSsid
import android.os.Bundle
import android.os.Looper
import android.os.SystemClock
import androidx.appcompat.app.AppCompatActivity
import org.junit.Assert.*
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.annotation.LooperMode
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowToast
import org.robolectric.shadows.ShadowWifiManager
import tv.withaibuild.customiuizer.subs.WiFiList
import tv.withaibuild.customiuizer.ui.NetworkSelectionRow
import tv.withaibuild.customiuizer.utils.AppHelper
import java.time.Duration

@Implements(WifiManager::class)
class CountingScanWifiShadow : ShadowWifiManager() {
    var scans = 0
    @Implementation override fun startScan(): Boolean { scans++; return super.startScan() }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, shadows = [CountingScanWifiShadow::class])
@LooperMode(LooperMode.Mode.PAUSED)
class WifiListLifecycleTest {
    private lateinit var wifi: WifiManager
    private lateinit var shadow: CountingScanWifiShadow
    private val controller by lazy { Robolectric.buildActivity(AppCompatActivity::class.java) }
    private lateinit var page: WiFiList

    @Before fun prepare() {
        WiFiList::class.java.getDeclaredField("lastScanAttempt").apply { isAccessible = true }.set(null, null)
        val app = RuntimeEnvironment.getApplication()
        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION)
        AppHelper.appPrefs = app.getSharedPreferences("wifi-test", Context.MODE_PRIVATE)
        wifi = app.getSystemService(WifiManager::class.java)
        shadow = Shadow.extract(wifi)
        shadow.setWifiState(WifiManager.WIFI_STATE_ENABLED)
        shadow.setScanResults(emptyList())
        shadowOf(app.getSystemService(LocationManager::class.java)).setLocationEnabled(true)
    }
    @After fun close() {
        if (::page.isInitialized) controller.pause().stop().destroy()
        AppHelper.appPrefs = null
    }
    private fun launch() {
        controller.get().setTheme(R.style.AppTheme)
        controller.setup()
        page = WiFiList().apply { arguments = Bundle().apply { putString("key", "pref_key_test_networks"); putInt("contentResId", R.id.prefs_system); putInt("settingsType", AppHelper.SettingsType.Edit.ordinal) } }
        controller.get().supportFragmentManager.beginTransaction().add(android.R.id.content, page).commitNow()
    }
    private fun result(id: String) = ScanResult().apply { BSSID = id; timestamp = SystemClock.elapsedRealtime() * 1000 }
    private fun refresh() = WiFiList::class.java.getDeclaredMethod("requestScan", Boolean::class.javaPrimitiveType).apply { isAccessible = true }.invoke(page, true)
    @Suppress("UNCHECKED_CAST")
    private fun rows() = WiFiList::class.java.getDeclaredMethod("getRows").apply { isAccessible = true }.invoke(page) as List<NetworkSelectionRow>
    private fun broadcast() {
        controller.get().sendBroadcast(Intent(WifiManager.SCAN_RESULTS_AVAILABLE_ACTION))
        shadowOf(Looper.getMainLooper()).idle()
    }

    @Test fun cachedResultsAvoidInitialScanAndSystemBroadcastUpdatesRows() {
        shadow.setScanResults(listOf(result("00:11:22:33:44:55")))
        launch()
        assertEquals(0, shadow.scans)
        assertEquals("00:11:22:33:44:55", rows().single().id)
        shadow.setScanResults(listOf(result("00:11:22:33:44:66")))
        broadcast()
        assertEquals("00:11:22:33:44:66", rows().single().id)
        assertEquals(0, shadow.scans)
    }

    @Test fun locationOffShowsOnlyTheConnectedAccessPointAndNeverScans() {
        val app = RuntimeEnvironment.getApplication()
        shadowOf(app).grantPermissions(Manifest.permission.NEARBY_WIFI_DEVICES)
        shadowOf(app.getSystemService(LocationManager::class.java)).setLocationEnabled(false)
        val id = "aa:bb:cc:dd:ee:ff"
        shadow.setScanResults(listOf(result("00:11:22:33:44:55")))
        val current = connectedWifiInfo("Home".toByteArray(), id)
        shadow.setConnectionInfo(current)
        launch()
        assertEquals(NetworkSelectionRow(id, "Home", current = true), rows().single())
        refresh()
        assertEquals(0, shadow.scans)
        shadowOf(current).setSupplicantState(SupplicantState.ASSOCIATING)
        controller.get().sendBroadcast(Intent(WifiManager.NETWORK_STATE_CHANGED_ACTION))
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(rows().isEmpty())
        shadow.setConnectionInfo(connectedWifiInfo("Home".toByteArray(), "02:00:00:00:00:00"))
        controller.get().sendBroadcast(Intent(WifiManager.NETWORK_STATE_CHANGED_ACTION))
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(rows().isEmpty())
        assertEquals(0, shadow.scans)
    }
    @Test fun manualRefreshAfterLosingScanAccessClearsNearbyResultsAndExplainsMissingGrant() {
        val app = RuntimeEnvironment.getApplication()
        shadowOf(app).denyPermissions(Manifest.permission.NEARBY_WIFI_DEVICES)
        val saved = "aa:bb:cc:dd:ee:ff"
        AppHelper.appPrefs!!.edit().putStringSet("pref_key_test_networks", setOf("$saved|Office")).commit()
        shadow.setScanResults(listOf(result("00:11:22:33:44:55")))
        launch()
        assertEquals(2, rows().size)
        ShadowToast.reset()
        shadowOf(app.getSystemService(LocationManager::class.java)).setLocationEnabled(false)
        // A manual refresh can arrive before the mode-change broadcast.
        refresh()
        assertEquals(0, shadow.scans)
        assertEquals(listOf(NetworkSelectionRow(saved, "Office", selected = true)), rows())
        assertEquals(app.getString(R.string.permission_permanent), ShadowToast.getTextOfLatestToast())
        ShadowToast.reset()
        shadowOf(app).grantPermissions(Manifest.permission.NEARBY_WIFI_DEVICES)
        shadow.setConnectionInfo(connectedWifiInfo("Office".toByteArray(), saved))
        refresh()
        assertTrue(rows().single().current)
        assertEquals(0, shadow.scans)
        assertNull(ShadowToast.getTextOfLatestToast())
    }

    @Test fun mixedCaseSavedAddressAndConnectedAccessPointStayOnOneRowWithLocationOff() {
        val app = RuntimeEnvironment.getApplication()
        shadowOf(app).grantPermissions(Manifest.permission.NEARBY_WIFI_DEVICES)
        shadowOf(app.getSystemService(LocationManager::class.java)).setLocationEnabled(false)
        val id = "aa:bb:cc:dd:ee:ff"
        AppHelper.appPrefs!!.edit().putStringSet("pref_key_test_networks", setOf("${id.uppercase()}|Office")).commit()
        shadow.setConnectionInfo(connectedWifiInfo("Office".toByteArray(), id))
        launch()
        val row = rows().single()
        assertTrue(row.selected && row.current)
        assertEquals(0, shadow.scans)
    }

    @Test fun savedAliasesProduceOneRowAndOneDeselectRemovesTheAddress() {
        val id = "02:00:00:00:00:01"
        AppHelper.appPrefs!!.edit().putStringSet("pref_key_test_networks", setOf("$id|old", "$id|new")).commit()
        shadow.setScanResults(listOf(result(id), result(id)))
        launch()
        val row = rows().single()
        assertTrue(row.selected)
        WiFiList::class.java.getDeclaredMethod("toggleNetwork", NetworkSelectionRow::class.java)
            .apply { isAccessible = true }.invoke(page, row)
        assertFalse(rows().single().selected)
        assertFalse(AppHelper.appPrefs!!.contains("pref_key_test_networks"))
    }

    @Test fun nativeSsidDecodingPreservesUnicodeQuotesAndHiddenIdentity() {
        val names = listOf("测试网络", "", "\"quoted\"", "name|with|separator")
        shadow.setScanResults(names.mapIndexed { i, name ->
            result("02:00:00:00:00:0$i").apply {
                javaClass.getDeclaredMethod("setWifiSsid", WifiSsid::class.java).invoke(this, WifiSsid.fromBytes(name.toByteArray(Charsets.UTF_8)))
            }
        } + result("02:00:00:00:00:10").apply {
            javaClass.getDeclaredMethod("setWifiSsid", WifiSsid::class.java).invoke(this, WifiSsid.fromBytes(byteArrayOf(0xff.toByte())))
        })
        launch()
        assertEquals(names, rows().take(4).map { it.name })
        assertEquals("02:00:00:00:00:01", rows()[1].id)
        assertEquals("ff", rows().last().name)
        assertEquals(0, shadow.scans)
    }
    @Test fun emptyCacheScansOnceManualRefreshDoesNotOverlapAndPauseStopsAllWork() {
        launch()
        assertEquals(1, shadow.scans)
        refresh(); refresh()
        assertEquals(1, shadow.scans)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(13))
        assertEquals(1, shadow.scans)
        refresh()
        assertEquals(2, shadow.scans)
        controller.pause()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMinutes(2))
        refresh()
        assertEquals(2, shadow.scans)
        controller.resume()
        assertEquals(3, shadow.scans)
    }
    @Test fun deniedPermissionAndRejectedScanNeverLeaveAnInfiniteWait() {
        shadowOf(RuntimeEnvironment.getApplication()).denyPermissions(Manifest.permission.ACCESS_FINE_LOCATION)
        launch()
        assertEquals(0, shadow.scans)
        shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION)
        shadow.setStartScanSucceeds(false)
        refresh(); refresh()
        assertEquals(1, shadow.scans)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(10))
        refresh()
        assertEquals(2, shadow.scans)
    }

    @Test fun timeoutAndRapidPageReplacementDoNotResetAutomaticCooldown() {
        launch()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(13))
        val manager = controller.get().supportFragmentManager
        manager.beginTransaction().remove(page).commitNow()
        page = WiFiList().apply { arguments = Bundle().apply { putString("key", "pref_key_test_networks"); putInt("contentResId", R.id.prefs_system); putInt("settingsType", AppHelper.SettingsType.Edit.ordinal) } }
        manager.beginTransaction().add(android.R.id.content, page).commitNow()
        assertEquals(1, shadow.scans)
        controller.pause()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(18))
        controller.resume()
        assertEquals(2, shadow.scans)
    }
}
