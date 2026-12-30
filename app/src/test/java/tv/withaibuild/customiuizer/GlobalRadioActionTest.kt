package tv.withaibuild.customiuizer

import android.app.Application
import android.bluetooth.BluetoothAdapter
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.wifi.WifiManager
import android.nfc.NfcAdapter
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
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowBluetoothAdapter
import org.robolectric.shadows.ShadowBroadcastReceiver
import org.robolectric.shadows.ShadowNfcAdapter
import org.robolectric.shadows.ShadowToast
import org.robolectric.shadows.ShadowWifiManager
import tv.withaibuild.customiuizer.mods.GlobalActions
import java.util.concurrent.ConcurrentLinkedQueue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, shadows = [GlobalRadioActionTest.Sender::class,
    GlobalRadioActionTest.Wifi::class, GlobalRadioActionTest.Bluetooth::class, GlobalRadioActionTest.Nfc::class])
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

    @Before fun register() {
        sender = "com.android.systemui"
        enabled = false
        accepted = false
        denied = false
        shadowOf(app.packageManager).setSystemFeature(PackageManager.FEATURE_NFC, true)
        ShadowNfcAdapter.setNfcHardwareExists(true)
        // Android's adapter constructor calls getService(), which itself reads isEnabled().
        requireNotNull(NfcAdapter.getDefaultAdapter(app))
        calls.clear()
        onMain.clear()
        app.registerReceiver(receiver, IntentFilter().apply {
            radios.forEach { addAction(GlobalActions.ACTION_PREFIX + "Toggle" + it) }
        }, Context.RECEIVER_EXPORTED)
    }

    @After fun unregister() = app.unregisterReceiver(receiver)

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
}
