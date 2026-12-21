package tv.withaibuild.customiuizer.mods.utils

import tv.withaibuild.customiuizer.testsupport.repositorySource as source

import android.content.pm.PackageManager
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import tv.withaibuild.customiuizer.utils.isComponentState
import tv.withaibuild.customiuizer.utils.isPackageState

class UpdaterServicesBridgeContractTest {
    @Test
    fun onlyRestorableComponentStatesAreAccepted() {
        for (state in PackageManager.COMPONENT_ENABLED_STATE_DEFAULT..PackageManager.COMPONENT_ENABLED_STATE_DISABLED) {
            assertTrue(isComponentState(state))
            assertTrue(isPackageState(state))
        }
        for (state in listOf(PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER,
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED_UNTIL_USED)) {
            assertFalse(isComponentState(state))
            assertTrue(isPackageState(state))
        }
        for (state in listOf(-1, 99)) {
            assertFalse(isComponentState(state))
            assertFalse(isPackageState(state))
        }
    }

    @Test
    fun updaterBridgeIsAllowlistedBoundedAndRollbackCapable() {
        val bridge = source("app/src/main/java/tv/withaibuild/customiuizer/mods/GlobalActionSystemServerHooks.kt")
        val screen = source("app/src/main/java/tv/withaibuild/customiuizer/subs/Various.kt")
        assertTrue(bridge.contains("XIAOMI_UPDATER_PACKAGE = \"com.android.updater\""))
        assertTrue(bridge.contains("names.size > 32"))
        assertTrue(bridge.contains("it !in declared"))
        assertTrue(bridge.contains("original[index]"))
        assertTrue(screen.contains("UPDATE_SERVICE_STATES_SNAPSHOT"))
        assertTrue(screen.contains("setPackage(\"android\")"))
        assertTrue(bridge.contains("Settings.Global.putString(resolver, \"miui_new_version\", null)"))
        assertTrue(bridge.contains("Process.killProcess(process.pid)"))
        assertTrue(bridge.contains("setApplicationEnabledSetting(MIUI_DAEMON_PACKAGE, originalState, 0)"))
        assertTrue(bridge.contains("\"com.android.server.am.ActivityManagerService\""))
        assertTrue(bridge.contains("\"addAppLocked\""))
        assertTrue(bridge.contains("COMPONENT_ENABLED_STATE_DISABLED_USER"))
        assertTrue(bridge.contains("callback.returnAndSkip(null)"))
        assertTrue(bridge.contains("XIAOMI_TRIM_COMPONENTS = mapOf("))
        assertTrue(bridge.contains("XIAOMI_TRIM_PACKAGES = setOf("))
        assertTrue(bridge.contains("name !in XIAOMI_TRIM_COMPONENTS.getValue(packageName)"))
        assertTrue(bridge.contains("packageNames.any { it !in XIAOMI_TRIM_PACKAGES }"))
        assertTrue(bridge.contains("declaredByPackage.getValue(packageName)"))
        assertTrue(screen.contains("saveMaintenanceSwitch(preference.key, profileEnabled)"))
        assertTrue(screen.contains("readComponentProfileSnapshot("))
        assertTrue(screen.contains("readPackageProfileSnapshot("))
        assertFalse(bridge.contains("clearApplicationUserData"))
        assertFalse(bridge.contains("miui_update_ready"))
        assertTrue(screen.contains("parseMaintenanceStates(AppHelper.appPrefs?.getString(key + PROFILE_STATES_SUFFIX, null))"))
        assertTrue(screen.contains("parseMaintenanceStates(prefs.getString(UPDATE_SERVICE_STATES_SNAPSHOT, null))"))
        assertTrue(screen.contains("DAEMON_NETWORK_COMPONENTS"))
        assertTrue(screen.contains("SECURITY_CENTER_MARKETING_COMPONENTS"))
        assertTrue(screen.contains("SECURITY_CENTER_ANTIVIRUS_COMPONENTS"))
        assertTrue(screen.contains("XIAOMI_ANALYTICS_PACKAGES"))
        assertFalse(bridge.contains("com.miui.powerkeeper"))
        assertTrue(bridge.contains("com.miui.antivirus.service.GuardService"))
        assertTrue(bridge.contains("com.miui.antivirus.service.VirusAutoUpdateJobService"))
        assertTrue(bridge.contains("com.miui.securityscan.job.ScanJobService"))
        assertTrue(screen.contains("SECURITY_CENTER_ANTIVIRUS_TRIM_PREF"))
    }

}
