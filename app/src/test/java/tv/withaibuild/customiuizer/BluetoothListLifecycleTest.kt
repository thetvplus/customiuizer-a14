package tv.withaibuild.customiuizer

import android.Manifest
import android.app.Application
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Looper
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowBluetoothAdapter
import org.robolectric.shadows.ShadowBluetoothDevice
import org.robolectric.shadows.ShadowBroadcastReceiver
import org.robolectric.shadows.ShadowToast
import tv.withaibuild.customiuizer.mods.GlobalActions
import tv.withaibuild.customiuizer.subs.BTList
import tv.withaibuild.customiuizer.ui.NetworkSelectionRow
import tv.withaibuild.customiuizer.utils.AppHelper
import java.time.Duration
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class BluetoothListLifecycleTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Implements(BluetoothAdapter::class)
    class ObservedAdapter : ShadowBluetoothAdapter() {
        @Volatile var reads = 0
        @Volatile var onMain = false
        @Implementation override fun getBondedDevices(): Set<BluetoothDevice> {
            reads++
            if (Looper.myLooper() == Looper.getMainLooper()) onMain = true
            return super.getBondedDevices().orEmpty()
        }
    }

    @Implements(BluetoothDevice::class)
    class ObservedDevice : ShadowBluetoothDevice() {
        val entered = CountDownLatch(1)
        var hold: CountDownLatch? = null
        @Volatile var onMain = false
        @Implementation override fun getName(): String? {
            entered.countDown()
            if (Looper.myLooper() == Looper.getMainLooper()) onMain = true
            else hold?.await(5, TimeUnit.SECONDS)
            return super.getName()
        }
    }

    @Implements(BroadcastReceiver::class)
    class SystemUiReply : ShadowBroadcastReceiver() {
        @Implementation fun getSentFromPackage() = "com.android.systemui"
    }

    @Config(shadows = [ObservedAdapter::class, ObservedDevice::class, SystemUiReply::class])
    @Test fun nativePairsAreAvailableWithoutSystemUiAndSlowNamesCannotOutliveThePage() {
        val app = RuntimeEnvironment.getApplication()
        shadowOf(app).grantPermissions(Manifest.permission.BLUETOOTH_CONNECT)
        val adapter = app.getSystemService(BluetoothManager::class.java).adapter
        val radio = Shadow.extract<ObservedAdapter>(adapter)
        radio.setEnabled(true)
        val paired = adapter.getRemoteDevice("AA:BB:CC:DD:EE:01")
        val cached = adapter.getRemoteDevice("AA:BB:CC:DD:EE:02")
        val slow = adapter.getRemoteDevice("AA:BB:CC:DD:EE:03")
        val pairedDevice = Shadow.extract<ObservedDevice>(paired).also { it.setName("Paired") }
        val cachedDevice = Shadow.extract<ObservedDevice>(cached).also { it.setName("Cached") }
        val release = CountDownLatch(1)
        val slowDevice = Shadow.extract<ObservedDevice>(slow).also { it.setName("Late"); it.hold = release }
        radio.setBondedDevices(setOf(paired))
        val oldPrefs = AppHelper.appPrefs
        AppHelper.appPrefs = app.getSharedPreferences("bt-reads", Context.MODE_PRIVATE)
        val controller = Robolectric.buildActivity(AppCompatActivity::class.java)
        controller.get().setTheme(R.style.AppTheme)
        controller.setup()
        val page = BTList().apply { arguments = Bundle().apply {
            putString("key", "test_bt"); putInt("contentResId", R.id.prefs_system)
            putInt("settingsType", AppHelper.SettingsType.Edit.ordinal)
        } }
        val getter = BTList::class.java.getDeclaredMethod("getRows").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        fun rows() = getter.invoke(page) as List<NetworkSelectionRow>
        val main = shadowOf(Looper.getMainLooper())
        fun reply(vararg devices: BluetoothDevice) {
            app.sendBroadcast(Intent(GlobalActions.EVENT_PREFIX + "CACHEDDEVICESUPDATE")
                .putParcelableArrayListExtra("device_list", arrayListOf(*devices)))
            main.idle()
        }
        try {
            controller.get().supportFragmentManager.beginTransaction().add(android.R.id.content, page).commitNow()
            assertFalse("getBondedDevices blocked the main thread", radio.onMain)
            assertTrue("paired name was not loaded", pairedDevice.entered.await(5, TimeUnit.SECONDS))
            compose.waitUntil(5_000) { main.idle(); rows().any { it.id == paired.address } }
            assertEquals(NetworkSelectionRow(paired.address, "Paired", current = true), rows().single())
            assertFalse(pairedDevice.onMain)
            reply(cached, paired)
            assertTrue("SystemUI reply was not consumed", cachedDevice.entered.await(5, TimeUnit.SECONDS))
            compose.waitUntil(5_000) { main.idle(); rows().size == 2 }
            assertFalse(cachedDevice.onMain)
            assertEquals(setOf("Paired", "Cached"), rows().map { it.name }.toSet())
            val reads = radio.reads
            compose.onNodeWithText("Paired").performClick()
            main.idle()
            assertTrue(rows().single { it.id == paired.address }.selected)
            assertEquals(reads, radio.reads)
            reply(slow)
            assertTrue(slowDevice.entered.await(5, TimeUnit.SECONDS))
            controller.pause()
            release.countDown()
            controller.resume()
            compose.waitUntil(5_000) { main.idle(); rows().any { it.id == paired.address && it.current } }
            assertFalse(rows().any { it.id == slow.address })
            assertFalse(radio.onMain)
            radio.setEnabled(false)
            compose.onNodeWithText(app.getString(R.string.bt_fetch_devices_title)).performClick()
            main.idle()
            assertEquals(NetworkSelectionRow(paired.address, "Paired", selected = true), rows().single())
            assertEquals(app.getString(R.string.request_bt), ShadowToast.getTextOfLatestToast())
        } finally {
            release.countDown()
            controller.pause().stop().destroy()
            AppHelper.appPrefs = oldPrefs
        }
    }

    @Test fun emptyResponseTimeoutDoesNotPollAndPauseReleasesTheReceiver() {
        val app = RuntimeEnvironment.getApplication()
        shadowOf(app).grantPermissions(Manifest.permission.BLUETOOTH_CONNECT)
        shadowOf(app.getSystemService(BluetoothManager::class.java).adapter).setEnabled(true)
        BTList::class.java.getDeclaredField("lastRequest").apply { isAccessible = true }.set(null, null)
        val oldPrefs = AppHelper.appPrefs
        AppHelper.appPrefs = app.getSharedPreferences("bt-lifecycle", Context.MODE_PRIVATE)
        val controller = Robolectric.buildActivity(AppCompatActivity::class.java)
        controller.get().setTheme(R.style.AppTheme)
        controller.setup()
        val page = BTList().apply { arguments = Bundle().apply {
            putString("key", "test_bt"); putInt("contentResId", R.id.prefs_system)
            putInt("settingsType", AppHelper.SettingsType.Edit.ordinal)
        } }
        fun requests() = shadowOf(app).broadcastIntents.count { it.action == GlobalActions.ACTION_PREFIX + "FetchCachedDevices" }
        val before = requests()
        try {
            controller.get().supportFragmentManager.beginTransaction().add(android.R.id.content, page).commitNow()
            assertEquals(before + 1, requests())
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(31))
            assertEquals(before + 1, requests())
            val loading = BTList::class.java.getDeclaredMethod("getLoading").apply { isAccessible = true }
            assertEquals(false, loading.invoke(page))
            controller.pause()
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(31))
            assertEquals(before + 1, requests())
            controller.resume()
            assertEquals(before + 2, requests())
            controller.pause().resume()
            assertEquals(before + 2, requests())
            controller.pause()
            @Suppress("UNCHECKED_CAST")
            val cache = BTList::class.java.getDeclaredField("btList").apply { isAccessible = true }
                .get(null) as MutableList<android.util.Pair<String, String>>
            cache.add(android.util.Pair("AA:BB:CC:DD:EE:FF", "Fixture"))
            shadowOf(app).denyPermissions(Manifest.permission.BLUETOOTH_CONNECT)
            ShadowToast.reset()
            controller.resume()
            assertEquals(before + 2, requests())
            assertTrue(cache.isEmpty())
            assertEquals(false, loading.invoke(page))
            assertNull(ShadowToast.getTextOfLatestToast())
            val fetchTitle = app.getString(R.string.bt_fetch_devices_title)
            compose.onNodeWithText(fetchTitle).performClick()
            assertEquals(app.getString(R.string.permission_permanent), ShadowToast.getTextOfLatestToast())
            assertEquals(before + 2, requests())
            controller.pause()
            shadowOf(app).grantPermissions(Manifest.permission.BLUETOOTH_CONNECT)
            val radio = shadowOf(app.getSystemService(BluetoothManager::class.java).adapter)
            radio.setEnabled(false)
            controller.resume()
            compose.onNodeWithText(fetchTitle).performClick()
            assertEquals(app.getString(R.string.request_bt), ShadowToast.getTextOfLatestToast())
            assertEquals(before + 2, requests())
            controller.pause()
            radio.setEnabled(true)
            controller.resume()
            assertEquals(before + 3, requests())
        } finally {
            controller.pause().stop().destroy()
            AppHelper.appPrefs = oldPrefs
        }
    }
}
