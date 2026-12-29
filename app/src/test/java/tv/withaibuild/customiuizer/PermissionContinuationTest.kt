package tv.withaibuild.customiuizer

import android.Manifest
import android.app.Application
import android.os.Bundle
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
import tv.withaibuild.customiuizer.subs.System_VpnAutoSwitch
import tv.withaibuild.customiuizer.subs.System_WifiAutomatic
import tv.withaibuild.customiuizer.utils.AppHelper
import tv.withaibuild.customiuizer.utils.WifiNetworkAccess

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class PermissionContinuationTest {
    class HostActivity : AppCompatActivity() {
        override fun onCreate(savedInstanceState: Bundle?) {
            setTheme(R.style.AppTheme)
            super.onCreate(savedInstanceState)
        }
    }
    @Test fun currentNetworkPermissionContinuesOnceAfterActivityRecreation() {
        checkRecreatedRequest(System_WifiAutomatic(), R.id.prefs_system_wifiauto, "wifiauto", "rules")
    }

    @Test fun vpnCurrentNetworkPermissionContinuesOnceAfterActivityRecreation() {
        checkRecreatedRequest(System_VpnAutoSwitch(), R.id.prefs_system_vpnauto, "vpnauto", "exclude_networks")
    }

    private fun checkRecreatedRequest(page: SubFragment, content: Int, feature: String, entries: String) {
        val prefix = "pref_key_system_${feature}_"
        val app = RuntimeEnvironment.getApplication()
        val previous = AppHelper.appPrefs
        AppHelper.appPrefs = app.getSharedPreferences("permission-continuation", 0)
        shadowOf(app).denyPermissions(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.NEARBY_WIFI_DEVICES)
        val controller = Robolectric.buildActivity(HostActivity::class.java)
        controller.setup()
        try {
            page.arguments = Bundle().apply {
                putInt("contentResId", content)
                putInt("settingsType", AppHelper.SettingsType.Preference.ordinal)
            }
            controller.get().supportFragmentManager.beginTransaction().add(android.R.id.content, page).commitNow()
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
            assertFalse(AppHelper.appPrefs!!.contains(prefix + entries))
        } finally {
            controller.pause().stop().destroy()
            AppHelper.appPrefs = previous
        }
    }
}
