package tv.withaibuild.customiuizer.mods.vpn

import android.Manifest
import android.app.Application
import android.location.LocationManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.TransportInfo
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
import tv.withaibuild.customiuizer.utils.Helpers
import tv.withaibuild.customiuizer.utils.VpnAutoSwitchSettings as Settings
import tv.withaibuild.customiuizer.utils.VpnAutoSwitchSettings.NetworkRules
import tv.withaibuild.customiuizer.utils.WifiAutomaticSettings
import tv.withaibuild.customiuizer.utils.WifiAutomaticSettings.Identity
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class VpnNetworkMonitorTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val callbacks get() = shadowOf(app.getSystemService(ConnectivityManager::class.java)).networkCallbacks
    private val rules = NetworkRules(setOf(Identity("Home", null)))
    private val home = ShadowNetwork.newInstance(101)
    private val mobile = ShadowNetwork.newInstance(102)
    private var changes = 0
    private var monitor = VpnNetworkMonitor(app, Handler(Looper.getMainLooper())) { changes++ }

    @Before fun setup() {
        shadowOf(app.getSystemService(LocationManager::class.java)).setLocationEnabled(true)
    }

    // Robolectric grants every declared permission to its own package in PackageManager.checkPermission.
    private fun revokeModulePermission(permission: String): () -> Unit {
        val info = shadowOf(app.packageManager).getInternalMutablePackageInfo(Helpers.modulePkg)
        val original = requireNotNull(info.requestedPermissions)
        check(permission in original)
        info.requestedPermissions = original.filterNot { it == permission }.toTypedArray()
        return { info.requestedPermissions = original }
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

    @Test fun includeAndExcludeAreComplementsOnlyForKnownNetworks() {
        val cellular = caps(NetworkCapabilities.TRANSPORT_CELLULAR)
        val ethernet = caps(NetworkCapabilities.TRANSPORT_ETHERNET)
        val unknownWifi = caps(NetworkCapabilities.TRANSPORT_WIFI)
        val mixed = caps(NetworkCapabilities.TRANSPORT_WIFI).apply {
            shadowOf(this).addTransportType(NetworkCapabilities.TRANSPORT_CELLULAR)
        }
        for (only in listOf(false, true)) {
            val hit = if (only) ALLOW else EXCLUDE
            val miss = if (only) EXCLUDE else ALLOW
            fun verify(filter: NetworkRules, vararg expected: Pair<NetworkCapabilities, VpnAutoSwitchPolicy.NetworkDecision>) {
                val config = filter.copy(onlySelected = only)
                assertEquals(WAIT, monitor.decision(config))
                val callback = callbacks.single()
                callback.onAvailable(home)
                for ((caps, result) in expected) {
                    callback.onCapabilitiesChanged(home, caps)
                    assertEquals("$config / $caps", result, monitor.decision(config))
                }
                callback.onLost(home)
            }
            verify(rules, wifi("Home") to hit, wifi("Cafe") to miss, cellular to miss, ethernet to miss,
                unknownWifi to WAIT, mixed to WAIT)
            verify(rules.copy(mobile = true), cellular to hit, wifi("Home") to hit, wifi("Cafe") to miss)
            verify(NetworkRules(mobile = true), cellular to hit, unknownWifi to miss, ethernet to miss, mixed to WAIT)
            verify(NetworkRules(allWifi = true), cellular to miss, unknownWifi to hit, ethernet to miss, mixed to WAIT)
            verify(NetworkRules(allWifi = true, mobile = true), mixed to hit, ethernet to miss)
            assertEquals(miss, monitor.decision(NetworkRules(onlySelected = only)))
            assertTrue(callbacks.isEmpty())
        }
    }

    @Test fun editingRulesUsesTheLatestIdentityWithoutRestartingTheRequest() {
        monitor.decision(rules)
        val callback = callbacks.single()
        callback.onAvailable(home)
        callback.onCapabilitiesChanged(home, wifi("Home"))
        assertEquals(EXCLUDE, monitor.decision(rules))
        assertEquals(ALLOW, monitor.decision(rules.copy(onlySelected = true)))
        val exact = NetworkRules(setOf(Identity("Home", "aa:bb:cc:dd:ee:44")))
        // Roaming within the same SSID does not change the current decision, but matters for the next edit.
        callback.onCapabilitiesChanged(home, wifi("Home", "aa:bb:cc:dd:ee:44"))
        assertEquals(EXCLUDE, monitor.decision(exact))
        assertEquals(ALLOW, monitor.decision(NetworkRules(setOf(Identity("Cafe", null)))))
        assertEquals(1, changes)
        assertSame(callback, callbacks.single())

        callback.onCapabilitiesChanged(home, caps(NetworkCapabilities.TRANSPORT_WIFI))
        assertEquals(WAIT, monitor.decision(exact))
        callback.onCapabilitiesChanged(home, wifi("Home"))
        callback.onAvailable(mobile)
        assertEquals(WAIT, monitor.decision(rules))
        callback.onCapabilitiesChanged(mobile, caps(NetworkCapabilities.TRANSPORT_CELLULAR))
        callback.onLost(home)
        assertEquals(EXCLUDE, monitor.decision(rules.copy(mobile = true)))
        callback.onLost(mobile)
        assertEquals(WAIT, monitor.decision(rules))
        assertSame(callback, callbacks.single())
    }

    @Test fun nonUtf8SsidsAreDistinctFromTextAndRoundTripUpTo32Bytes() {
        val short = WifiAutomaticSettings.identity("fffe", null)!!
        val literal = WifiAutomaticSettings.identity("\"fffe\"", null)!!
        val long = WifiAutomaticSettings.identity("ff".repeat(32), "aa:bb:cc:dd:ee:ff")!!
        assertNotEquals(literal, short)
        assertTrue(short.binary && long.binary)
        assertFalse(literal.binary)
        val saved = setOf(short, literal, long)
        assertEquals(saved, NetworkRules.decode(saved.mapTo(mutableSetOf(), NetworkRules::encode)))
        assertTrue(NetworkRules.decode(setOf("#|fg", "#|f", "#|" + "ff".repeat(33))).isEmpty())
        val config = NetworkRules(setOf(short, long))
        monitor.decision(config)
        val callback = callbacks.single()
        callback.onAvailable(home)
        fun check(bytes: ByteArray, expected: VpnAutoSwitchPolicy.NetworkDecision) {
            callback.onCapabilitiesChanged(home, caps(NetworkCapabilities.TRANSPORT_WIFI).apply {
                shadowOf(this).setTransportInfo(WifiInfo.Builder().setSsid(bytes).setBssid("aa:bb:cc:dd:ee:ff").build())
            })
            assertEquals(expected, monitor.decision(config))
        }
        check("fffe".toByteArray(), ALLOW)
        check(byteArrayOf(-1, -2), EXCLUDE)
        check(ByteArray(32) { -1 }, EXCLUDE)
        check(ByteArray(17) { -1 }, ALLOW)
    }

    @Test fun carrierVcnUsesItsUnderlyingWifiAndDoesNotGuessWhenRedacted() {
        val vcn = Class.forName("android.net.vcn.VcnTransportInfo")
        val overWifi = vcn.getConstructor(WifiInfo::class.java)
        val sim = vcn.getConstructor(Int::class.javaPrimitiveType)
        monitor.decision(rules)
        val callback = callbacks.single()
        callback.onAvailable(home)
        fun check(info: Any, expected: VpnAutoSwitchPolicy.NetworkDecision) {
            callback.onCapabilitiesChanged(home, caps(NetworkCapabilities.TRANSPORT_CELLULAR).apply {
                shadowOf(this).setTransportInfo(info as TransportInfo)
            })
            assertEquals(expected, monitor.decision(rules))
        }
        check(overWifi.newInstance(wifi("Home").transportInfo), EXCLUDE)
        check(overWifi.newInstance(wifi("Other").transportInfo), ALLOW)
        check(sim.newInstance(1), ALLOW)
        check(sim.newInstance(-1), WAIT)
        val both = NetworkRules(allWifi = true, mobile = true)
        monitor.decision(both)
        val next = callbacks.single()
        next.onAvailable(home)
        next.onCapabilitiesChanged(home, caps(NetworkCapabilities.TRANSPORT_CELLULAR).apply {
            shadowOf(this).setTransportInfo(sim.newInstance(-1) as TransportInfo)
        })
        assertEquals(EXCLUDE, monitor.decision(both))
        assertEquals(ALLOW, monitor.decision(both.copy(onlySelected = true)))
        assertEquals(WAIT, monitor.decision(both.copy(mobile = false)))
        assertSame(next, callbacks.single())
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

    @Test fun excludedRouteBetweenQueuedChecksCannotGiveUsAManualClientSession() {
        val client = Settings.Target("app", "vpn.client")
        val options = Settings.Options(true, client, setOf("app.a"), true, networkRules = rules)
        val backend = object : VpnAutoSwitchCoordinator.Backend {
            var state = VpnAutoSwitchPolicy.Snapshot(true)
            var starts = 0
            override fun snapshot() = state
            override fun start(target: Settings.Target) = state.also { starts++ }
            override fun stop(expected: VpnAutoSwitchPolicy.Session): Boolean = error("Stopped a manual connection")
        }
        val coordinator = VpnAutoSwitchCoordinator(options, backend)
        monitor = VpnNetworkMonitor(app, Handler(Looper.getMainLooper()), coordinator::observeRoute)
        coordinator.policy.resumed("app.a", 0, 1, Any())
        coordinator.reconcile(0, monitor.decision(rules))
        val callback = callbacks.single()
        val cellular = caps(NetworkCapabilities.TRANSPORT_CELLULAR)
        callback.onAvailable(mobile)
        callback.onCapabilitiesChanged(mobile, cellular)
        coordinator.reconcile(100, monitor.decision(rules))
        assertEquals(1, backend.starts)

        // Both callbacks precede the single posted reconciliation on the same handler.
        callback.onAvailable(home)
        callback.onCapabilitiesChanged(home, wifi("Home"))
        callback.onAvailable(mobile)
        callback.onCapabilitiesChanged(mobile, cellular)
        val manual = VpnAutoSwitchPolicy.Session(client, Any())
        backend.state = VpnAutoSwitchPolicy.Snapshot(true, session = manual)
        coordinator.reconcile(200, monitor.decision(rules))
        assertNull(coordinator.policy.owned)
        coordinator.policy.removed(1, 0, 300)
        coordinator.reconcile(3_300, monitor.decision(rules))
        assertEquals(1, backend.starts)
        assertSame(manual, backend.state.session)
    }

    @Test fun locationOffUsesTheDeliveredNameAndNeverGuessesARedactedOne() {
        val location = shadowOf(app.getSystemService(LocationManager::class.java))
        location.setLocationEnabled(false)
        assertEquals(WAIT, monitor.decision(rules))
        val callback = callbacks.single()
        callback.onAvailable(home)
        callback.onCapabilitiesChanged(home, wifi("Home", "02:00:00:00:00:00"))
        assertEquals(EXCLUDE, monitor.decision(rules))
        assertEquals(ALLOW, monitor.decision(rules.copy(onlySelected = true)))
        callback.onCapabilitiesChanged(home, wifi("Cafe"))
        assertEquals(ALLOW, monitor.decision(rules))
        callback.onCapabilitiesChanged(home, wifi("<unknown ssid>"))
        assertEquals(WAIT, monitor.decision(rules))
        callback.onCapabilitiesChanged(home, wifi("Home"))
        location.setLocationEnabled(true)
        assertFalse(monitor.refreshWifiAccess())
        location.setLocationEnabled(false)
        assertFalse(monitor.refreshWifiAccess())
        assertEquals(EXCLUDE, monitor.decision(rules))
        assertSame(callback, callbacks.single())
        callback.onAvailable(mobile)
        callback.onCapabilitiesChanged(mobile, caps(NetworkCapabilities.TRANSPORT_CELLULAR))
        assertEquals(ALLOW, monitor.decision(rules))
        assertFalse(app.getSystemService(LocationManager::class.java).isLocationEnabled)
    }

    @Test fun redactionWaitsForAnExplicitRefreshAndRejectsLateCallbacks() {
        val location = shadowOf(app.getSystemService(LocationManager::class.java))
        location.setLocationEnabled(false)
        monitor.decision(rules)
        val redacted = callbacks.single()
        redacted.onAvailable(home)
        redacted.onCapabilitiesChanged(home, caps(NetworkCapabilities.TRANSPORT_WIFI))
        assertEquals(WAIT, monitor.decision(rules))
        assertSame(redacted, callbacks.single())
        location.setLocationEnabled(true)
        assertTrue(monitor.refreshWifiAccess())
        assertEquals(WAIT, monitor.decision(rules))
        val restored = callbacks.single()
        assertNotSame(redacted, restored)
        restored.onAvailable(home)
        restored.onCapabilitiesChanged(home, wifi("Home"))
        redacted.onCapabilitiesChanged(home, wifi("Other"))
        assertEquals(EXCLUDE, monitor.decision(rules))
        assertFalse(monitor.refreshWifiAccess())
    }

    @Test fun revokingAndRestoringAccessOnTheSameWifiReplacesOnlyTheAffectedCallback() {
        shadowOf(app.getSystemService(LocationManager::class.java)).setLocationEnabled(false)
        assertEquals(ALLOW, monitor.decision(NetworkRules()))
        assertTrue(callbacks.isEmpty())
        monitor.decision(rules)
        val initial = callbacks.single()
        initial.onAvailable(home)
        initial.onCapabilitiesChanged(home, wifi("Home"))
        assertEquals(EXCLUDE, monitor.decision(rules))
        assertFalse(monitor.refreshWifiAccess())
        val restore = revokeModulePermission(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
        assertTrue(monitor.refreshWifiAccess())
        assertEquals(WAIT, monitor.decision(rules))
        val denied = callbacks.single()
        assertNotSame(initial, denied)
        denied.onAvailable(home)
        denied.onCapabilitiesChanged(home, wifi("Home"))
        assertEquals(WAIT, monitor.decision(rules))
        restore()
        assertTrue(monitor.refreshWifiAccess())
        assertEquals(WAIT, monitor.decision(rules))
        val restored = callbacks.single()
        restored.onAvailable(home)
        restored.onCapabilitiesChanged(home, wifi("Home"))
        initial.onCapabilitiesChanged(home, wifi("Other"))
        assertEquals(EXCLUDE, monitor.decision(rules))
        assertEquals(ALLOW, monitor.decision(NetworkRules()))
        assertTrue(callbacks.isEmpty())
    }

    @Test fun permissionReplyFollowsReconciliationAndFinishesOnceOnTimeoutReplacementOrClose() {
        val handler = Handler(Looper.getMainLooper())
        val queue = shadowOf(handler.looper)
        val events = mutableListOf<String>()
        val watcher = VpnNetworkMonitor(app, handler) { handler.post { events.add("reconcile") } }
        try {
            watcher.decision(rules)
            val first = callbacks.single()
            assertTrue(watcher.awaitInitialIdentity { events.add(watcher.decision(rules).name) })
            first.onAvailable(home)
            first.onCapabilitiesChanged(home, wifi("Home"))
            queue.idle()
            assertEquals(listOf("reconcile", "EXCLUDE"), events)
            assertFalse(watcher.awaitInitialIdentity { fail() })
            first.onLost(home)
            assertFalse(watcher.awaitInitialIdentity { fail() })
            queue.idle()
            assertEquals("reconcile", events.last())
            watcher.close()
            watcher.decision(rules)
            assertTrue(watcher.awaitInitialIdentity { events.add("replaced") })
            assertTrue(watcher.awaitInitialIdentity { events.add("timeout") })
            first.onCapabilitiesChanged(home, wifi("Other"))
            queue.idle()
            assertEquals("replaced", events.last())
            queue.idleFor(Duration.ofSeconds(1))
            assertEquals("timeout", events.last())
            assertTrue(watcher.awaitInitialIdentity { events.add("closed") })
            watcher.close()
            queue.idleFor(Duration.ofSeconds(2))
            assertEquals(listOf("reconcile", "EXCLUDE", "reconcile", "replaced", "timeout", "closed"), events)
        } finally {
            watcher.close()
        }
    }

    @Test fun exactAccessPointNeedsBothIdentifiersAndRejectsVpnOverlays() {
        val exact = NetworkRules(setOf(Identity("Home", "aa:bb:cc:dd:ee:ff")))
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

    @Test fun missingPermissionOnlySuspendsSpecificWifiAndReplacedSubscriptionsCannotDriveDecisions() {
        shadowOf(app.getSystemService(LocationManager::class.java)).setLocationEnabled(false)
        val restore = revokeModulePermission(Manifest.permission.ACCESS_FINE_LOCATION)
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
        val cellular = NetworkRules(mobile = true)
        monitor.decision(cellular)
        val third = callbacks.single()
        third.onAvailable(home)
        third.onCapabilitiesChanged(home, caps(NetworkCapabilities.TRANSPORT_WIFI))
        assertEquals(ALLOW, monitor.decision(cellular))
        third.onAvailable(mobile)
        third.onCapabilitiesChanged(mobile, caps(NetworkCapabilities.TRANSPORT_CELLULAR))
        assertEquals(EXCLUDE, monitor.decision(cellular))
        restore()
        assertEquals(WAIT, monitor.decision(rules))
        callbacks.single().onAvailable(home)
        callbacks.single().onCapabilitiesChanged(home, wifi("Home"))
        assertEquals(EXCLUDE, monitor.decision(rules))
    }
}
