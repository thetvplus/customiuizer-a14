package tv.withaibuild.customiuizer

import android.Manifest
import android.app.Application
import android.location.LocationManager
import android.os.Bundle
import android.os.Looper
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.preference.Preference
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog
import org.robolectric.shadows.ShadowToast
import tv.withaibuild.customiuizer.subs.System_VpnAutoSwitch
import tv.withaibuild.customiuizer.subs.System_WifiAutomatic
import tv.withaibuild.customiuizer.subs.System_NoScreenLock
import tv.withaibuild.customiuizer.subs.WiFiList
import tv.withaibuild.customiuizer.subs.BTList
import tv.withaibuild.customiuizer.ui.NetworkSelectionRow
import tv.withaibuild.customiuizer.utils.AppHelper
import tv.withaibuild.customiuizer.utils.WifiAutomaticSettings
import tv.withaibuild.customiuizer.utils.WifiNetworkAccess

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class PermissionContinuationTest {
    class HostActivity : AppCompatActivity() {
        override fun onCreate(savedInstanceState: Bundle?) {
            setTheme(R.style.AppTheme)
            super.onCreate(savedInstanceState)
            setContentView(android.widget.FrameLayout(this).apply { id = R.id.fragment_container })
        }
    }
    @Test fun currentNetworkPermissionContinuesOnceAfterActivityRecreation() {
        checkRecreatedRequest(System_WifiAutomatic(), R.id.prefs_system_wifiauto, "wifiauto", "rules")
    }

    @Test fun vpnCurrentNetworkPermissionContinuesOnceAfterActivityRecreation() {
        checkRecreatedRequest(System_VpnAutoSwitch(), R.id.prefs_system_vpnauto, "vpnauto", "exclude_networks")
    }

    @Test fun unavailableNetworkPromptClosesWithTheWifiSettingsView() = checkWifiPrompt(false)
    @Test fun savedNetworkChooserClosesWithTheWifiEditorAndDoesNotSaveTheDraft() = checkWifiPrompt(true)

    private fun checkWifiPrompt(choose: Boolean) {
        val app = RuntimeEnvironment.getApplication()
        val previous = AppHelper.appPrefs
        val prefix = "pref_key_system_wifiauto_"
        val prefs = app.getSharedPreferences(AppHelper.prefsName, 0)
        AppHelper.appPrefs = prefs
        val saved = WifiAutomaticSettings.encode(listOf(WifiAutomaticSettings.Rule("a", "Known", "Home")))
        prefs.edit().putString(prefix + "rules", saved).apply()
        shadowOf(app).grantPermissions(*WifiNetworkAccess.foregroundPermissions())
        val controller = Robolectric.buildActivity(HostActivity::class.java).setup()
        val main = shadowOf(Looper.getMainLooper())
        try {
            val page = System_WifiAutomatic().apply { arguments = Bundle().apply {
                putInt("contentResId", R.id.prefs_system_wifiauto)
                putInt("settingsType", AppHelper.SettingsType.Preference.ordinal)
            } }
            val manager = controller.get().supportFragmentManager
            manager.beginTransaction().add(android.R.id.content, page).commitNow()
            val action = if (choose) "add" else "current"
            requireNotNull(page.findPreference<Preference>(prefix + action)).performClick()
            main.idle()
            val first = ShadowDialog.getLatestDialog() as AlertDialog
            if (choose) {
                val field = first.findViewById<View>(android.R.id.content)!!.findViewWithTag<EditText>("ssid")
                val layout = field.parent as LinearLayout
                (0 until layout.childCount).map { layout.getChildAt(it) }.filterIsInstance<Button>()
                    .single { it.text == app.getString(R.string.wifi_networks) }.performClick()
                main.idle()
            }
            val prompt = ShadowDialog.getLatestDialog() as AlertDialog
            if (choose) assertEquals("Home", prompt.listView.getItemAtPosition(0))
            assertTrue(first.isShowing && prompt.isShowing)
            manager.beginTransaction().remove(page).commitNow()
            main.idle()
            assertFalse("No Wi-Fi prompt should keep the old window", prompt.isShowing)
            assertFalse(first.isShowing)
            assertEquals(saved, prefs.getString(prefix + "rules", null))
        } finally {
            controller.pause().stop().destroy()
            AppHelper.appPrefs = previous
        }
    }

    @Test fun trustedWifiPermissionReturnsToTheWifiList() = checkTrustedList(true)
    @Test fun trustedBluetoothPermissionReturnsToTheBluetoothList() = checkTrustedList(false)
    @Test fun deniedWifiStillAllowsRemovingAllSavedAddressAliases() = checkTrustedList(true, grant = false)
    @Test fun deniedBluetoothStillAllowsRemovingAllSavedAddressAliases() = checkTrustedList(false, grant = false)
    @Test fun deniedWifiWithoutSavedEntriesStaysOnTheSettingsPage() = checkTrustedList(true, grant = false, saved = false)
    @Test fun deniedBluetoothWithoutSavedEntriesStaysOnTheSettingsPage() = checkTrustedList(false, grant = false, saved = false)

    @Test fun preciseOnlyWithLocationOffCannotPopulateAnEmptyTrustList() =
        checkTrustedList(true, nearby = false, locationOn = false, expectOpen = false)
    @Test fun preciseOnlyWithLocationOnCanStillScan() =
        checkTrustedList(true, nearby = false, locationOn = true)
    @Test fun preciseOnlyWithLocationOffCanStillRevokeTrust() =
        checkTrustedList(true, saved = true, nearby = false, locationOn = false)
    @Test fun nearbyAloneCannotReadTrustedWifiEvenWithLocationOn() =
        checkTrustedList(true, grant = false, saved = false, nearby = true, locationOn = true)

    private fun checkTrustedList(wifi: Boolean, grant: Boolean = true, saved: Boolean = !grant,
        nearby: Boolean = grant, locationOn: Boolean = false, expectOpen: Boolean = grant || saved) {
        val app = RuntimeEnvironment.getApplication()
        val previous = AppHelper.appPrefs
        val prefix = "pref_key_system_noscreenlock"
        AppHelper.appPrefs = app.getSharedPreferences(AppHelper.prefsName, 0)
        AppHelper.appPrefs!!.edit().putBoolean(prefix + "_act", true).putString(prefix, "3").commit()
        val key = prefix + if (wifi) "_wifi" else "_bt"
        val id = "aa:bb:cc:dd:ee:ff"
        if (saved) AppHelper.appPrefs!!.edit().putStringSet(key, setOf("$id|A", "${id.uppercase()}|B")).commit()
        val permissions = if (wifi) WifiNetworkAccess.foregroundPermissions() else arrayOf(Manifest.permission.BLUETOOTH_CONNECT)
        shadowOf(app).denyPermissions(*permissions)
        val controller = Robolectric.buildActivity(HostActivity::class.java).setup()
        try {
            val page = System_NoScreenLock().apply {
                arguments = Bundle().apply {
                    putInt("contentResId", R.id.prefs_system_noscreenlock)
                    putInt("settingsType", AppHelper.SettingsType.Preference.ordinal)
                }
            }
            controller.get().supportFragmentManager.beginTransaction().add(R.id.fragment_container, page).commitNow()
            val entry = requireNotNull(page.findPreference<Preference>(key))
            assertTrue(entry.isEnabled)
            entry.performClick()
            val request = requireNotNull(shadowOf(controller.get()).lastRequestedPermission)
            assertArrayEquals(permissions, request.requestedPermissions)
            controller.recreate()
            val restored = controller.get()
            val grants = permissions.associateWith { if (it == Manifest.permission.NEARBY_WIFI_DEVICES) nearby else grant }
            if (wifi) shadowOf(app.getSystemService(LocationManager::class.java)).setLocationEnabled(locationOn)
            shadowOf(app).grantPermissions(*grants.filterValues { it }.keys.toTypedArray())
            val result: Any = if (wifi) grants else grant
            ShadowToast.reset()
            assertTrue(restored.activityResultRegistry.dispatchResult(request.requestCode, result))
            restored.supportFragmentManager.executePendingTransactions()
            val opened = restored.supportFragmentManager.findFragmentById(R.id.fragment_container)
            if (!expectOpen) {
                assertTrue(opened is System_NoScreenLock)
                assertEquals(0, restored.supportFragmentManager.backStackEntryCount)
                assertEquals(app.getString(R.string.permission_permanent), ShadowToast.getTextOfLatestToast())
                return
            }
            assertTrue(if (wifi) opened is WiFiList else opened is BTList)
            assertEquals(1, restored.supportFragmentManager.backStackEntryCount)
            if (saved) {
                val list = requireNotNull(opened)
                shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(1))
                assertTrue(list.isResumed)
                assertEquals(key, list.requireArguments().getString("key"))
                val rows = list.javaClass.getDeclaredMethod("getRows").apply { isAccessible = true }
                val row = (rows.invoke(list) as List<*>).single() as NetworkSelectionRow
                assertTrue(row.selected)
                assertFalse(row.current)
                assertTrue(row.id.equals(id, ignoreCase = true))
                list.javaClass.getDeclaredMethod("toggleNetwork", NetworkSelectionRow::class.java)
                    .apply { isAccessible = true }.invoke(list, row)
                assertFalse(AppHelper.appPrefs!!.contains(key))
                assertTrue((rows.invoke(list) as List<*>).isEmpty())
            }
        } finally {
            controller.pause().stop().destroy()
            AppHelper.appPrefs = previous
        }
    }

    private fun checkRecreatedRequest(page: SubFragment, content: Int, feature: String, entries: String) {
        val prefix = "pref_key_system_${feature}_"
        val app = RuntimeEnvironment.getApplication()
        val previous = AppHelper.appPrefs
        AppHelper.appPrefs = app.getSharedPreferences(AppHelper.prefsName, 0)
        shadowOf(app).denyPermissions(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.NEARBY_WIFI_DEVICES)
        val controller = Robolectric.buildActivity(HostActivity::class.java)
        controller.setup()
        try {
            page.arguments = Bundle().apply {
                putInt("contentResId", content)
                putInt("settingsType", AppHelper.SettingsType.Preference.ordinal)
            }
            controller.get().supportFragmentManager.beginTransaction().add(android.R.id.content, page).commitNow()
            // The generated Wi-Fi text preference persists its empty default during inflation.
            val before = AppHelper.appPrefs!!.all
            assertEquals(if (entries == "rules") "" else null, before[prefix + entries])
            page.findPreference<Preference>(prefix + "current")!!.performClick()
            val request = requireNotNull(shadowOf(controller.get()).lastRequestedPermission)
            assertArrayEquals(WifiNetworkAccess.foregroundPermissions(), request.requestedPermissions)
            assertNull(ShadowDialog.getLatestDialog())
            controller.recreate()
            val restored = controller.get()
            assertNotSame(page, restored.supportFragmentManager.fragments.single { it.javaClass == page.javaClass })
            shadowOf(app).grantPermissions(*request.requestedPermissions)
            // With no connected test network, continuing the action must show its
            // normal unavailable feedback, rather than silently losing the request.
            val result = request.requestedPermissions.associateWith { true }
            assertTrue(restored.activityResultRegistry.dispatchResult(request.requestCode, result))
            val feedback = ShadowDialog.getLatestDialog()
            assertNotNull("Restored permission must continue the original action", feedback)
            assertTrue(feedback.isShowing)
            feedback.dismiss()
            restored.activityResultRegistry.dispatchResult(request.requestCode, emptyMap<String, Boolean>())
            assertFalse("The completed action cannot run again", feedback.isShowing)
            assertSame(feedback, ShadowDialog.getLatestDialog())
            assertEquals(before, AppHelper.appPrefs!!.all)
        } finally {
            controller.pause().stop().destroy()
            AppHelper.appPrefs = previous
        }
    }
}
