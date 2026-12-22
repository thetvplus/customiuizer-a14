package tv.withaibuild.customiuizer.mods

import android.app.Application
import android.content.ComponentName
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration
import tv.withaibuild.customiuizer.mods.SystemWindowHooks.FreeformPolicy
import tv.withaibuild.customiuizer.utils.PrefMap

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class FreeformPolicyTest {
    private val systemUi = "com.android.systemui"
    private val settings = "com.android.settings"
    private val prefs = PrefMap()

    private fun info(pkg: String, user: Int = 0) = ActivityInfo().apply {
        packageName = pkg
        applicationInfo = ApplicationInfo().apply { uid = user * 100000 + 10001 }
    }

    @Test fun sharingListsNeverOverrideTheIndependentControlCenterSwitch() {
        val intent = Intent("android.settings.WIFI_SETTINGS").setClassName(settings, "WifiSettings")
        val send = Intent(Intent.ACTION_SEND).setClassName(settings, "Receiver")
        prefs.put("system_fw_forcein_actionsend", true)
        for (whitelist in listOf(false, true)) {
            prefs.put("system_fw_forcein_actionsend_in_whitelist", whitelist)
            prefs.put("system_fw_forcein_actionsend_apps", if (whitelist) setOf("other") else setOf(settings))
            for (enabled in listOf(true, false)) {
                prefs.put("system_cc_freeform_when_longclick", enabled)
                val policy = FreeformPolicy(prefs)
                assertEquals(enabled, policy.matches(info(settings), intent, systemUi))
                assertFalse(policy.matches(info(settings), intent, "other"))
                assertFalse(policy.matches(info(settings), send, "other"))
                val phone = "com.android.phone"
                assertEquals(enabled, policy.matches(info(phone),
                    Intent().setClassName(phone, "$phone.settings.MobileNetworkSettings"), systemUi))
            }
        }
    }

    @Test fun explicitTileRequestsRetireOnDisableEvenIfSharingRemainsInstalled() {
        val pkg = "example.tile"
        val intent = Intent().setClassName(pkg, "Activity")
        prefs.put("system_cc_freeform_when_longclick", true)
        val active = FreeformPolicy(prefs)
        val tiles = requireNotNull(active.tiles)
        tiles.replace(FreeformRequest.intent(intent.component!!, 0))
        prefs.put("system_fw_forcein_actionsend", true)
        val sharing = FreeformPolicy(prefs, active)
        assertFalse(sharing.matches(info(pkg, 10), intent, systemUi))
        assertFalse(sharing.matches(info(pkg), intent, "other"))
        assertFalse(sharing.matches(info("mismatch"), intent, systemUi))
        assertTrue(sharing.matches(info(pkg), intent, systemUi))
        assertFalse(sharing.matches(info(pkg), intent, systemUi))
        tiles.replace(FreeformRequest.intent(intent.component!!, 0))
        prefs.put("system_cc_freeform_when_longclick", false)
        val off = FreeformPolicy(prefs, sharing)
        assertNull(off.tiles)
        assertFalse(off.matches(info(pkg), intent, systemUi))
        prefs.put("system_cc_freeform_when_longclick", true)
        assertFalse(FreeformPolicy(prefs, off).matches(info(pkg), intent, systemUi))
    }

    @Test fun tileRequestsAreBoundToComponentCallerUserAndADeadline() {
        val app = ComponentName("app", "Activity")
        val other = ComponentName("other", "Activity")
        val request = FreeformRequest()
        request.replace(FreeformRequest.intent(app, 0))
        assertFalse(request.consume(app, 10))
        assertFalse(request.consume(ComponentName("app", "Other"), 0))
        assertFalse(request.consume(other, 0))
        assertTrue(request.consume(app, 0))
        assertFalse(request.consume(app, 0))
        request.replace(FreeformRequest.intent(app, 0))
        request.replace(FreeformRequest.intent(other, 0))
        assertFalse(request.consume(app, 0))
        assertTrue(request.consume(other, 0))
        request.replace(FreeformRequest.intent(app, -1))
        assertFalse(request.consume(app, 0))
        val delayed = FreeformRequest.intent(app, 0)
        ShadowSystemClock.advanceBy(Duration.ofMillis(4000))
        request.replace(delayed)
        val reenabled = FreeformRequest()
        reenabled.replace(delayed)
        assertFalse(reenabled.consume(app, 0))
        ShadowSystemClock.advanceBy(Duration.ofMillis(1000))
        assertFalse(request.consume(app, 0))
        request.replace(delayed)
        assertFalse(request.consume(app, 0))
    }

    @Test fun sharesKeepTheNativeExclusionsAndPackageInstallerException() {
        val pkg = "example.target"
        val share = Intent(Intent.ACTION_SEND).setClassName(pkg, "Activity")
        assertFalse(FreeformPolicy(prefs).matches(info(pkg), share, "other"))
        prefs.put("system_fw_forcein_actionsend", true)
        val policy = FreeformPolicy(prefs)
        assertTrue(policy.matches(info(pkg), share, "other"))
        assertFalse(policy.matches(info(pkg), share, pkg))
        assertFalse(policy.matches(info(pkg), share, null))
        assertFalse(policy.matches(info(pkg), Intent(Intent.ACTION_SEND), "other"))
        for (excluded in listOf("com.miui.home", "com.android.camera", systemUi))
            assertFalse(policy.matches(info(excluded), Intent(share).setClassName(excluded, "Activity"), "other"))
        val installer = "com.miui.packageinstaller"
        assertTrue(policy.matches(info(installer), Intent().setClassName(installer, "InstallPrepareAlertActivity"), installer))
    }
}
