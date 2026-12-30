package tv.withaibuild.customiuizer

import android.Manifest
import android.app.Application
import android.bluetooth.BluetoothManager
import android.content.Context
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
import org.robolectric.shadows.ShadowToast
import tv.withaibuild.customiuizer.mods.GlobalActions
import tv.withaibuild.customiuizer.subs.BTList
import tv.withaibuild.customiuizer.utils.AppHelper
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class BluetoothListLifecycleTest {
    @get:Rule val compose = createEmptyComposeRule()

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
