package tv.withaibuild.customiuizer.mods.utils.feature

import io.github.libxposed.api.XposedModuleInterface
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import tv.withaibuild.customiuizer.installers.SystemUiInstaller
import tv.withaibuild.customiuizer.mods.utils.FeatureInstallRegistry
import tv.withaibuild.customiuizer.mods.utils.FeatureInstallResult
import tv.withaibuild.customiuizer.mods.utils.FeatureInstallState
import tv.withaibuild.customiuizer.mods.utils.FeatureInstallStateTestAccess
import tv.withaibuild.customiuizer.mods.utils.FeatureTarget
import tv.withaibuild.customiuizer.mods.utils.InstallPhase
import tv.withaibuild.customiuizer.utils.PrefMap
import java.io.File
import java.lang.reflect.Modifier
import java.lang.reflect.Proxy

class SystemUiFeaturesWiringTest {

    @Test
    fun networkSpeedFeaturesOnlyInstallForSupportedChoicesOrIndependentStyling() {
        val prefs = PrefMap()
        for (interval in listOf(0, 1, 4, 10, 11)) {
            prefs.put("system_netspeedinterval", interval)
            assertEquals(interval == 1 || interval == 10, NetSpeedIntervalFeature.evaluateEnabled(prefs))
        }
        for (style in listOf("1", "2", "3", "99")) {
            prefs.put("system_detailednetspeed_style", style)
            val detailed = style == "2" || style == "3"
            assertEquals(detailed, DetailedNetSpeedFeature.evaluateEnabled(prefs))
            assertEquals(detailed, NetSpeedStyleFeature.evaluateEnabled(prefs))
        }
        prefs.put("system_netspeed_boldfont", true)
        assertTrue(NetSpeedStyleFeature.evaluateEnabled(prefs))
        assertFalse(DetailedNetSpeedFeature.evaluateEnabled(prefs))
    }

    @Test
    fun installMethodNoLongerContainsDirectIfConditions() {
        // 1. Reflection: the public static install() signature is stable.
        val installerClass = Class.forName("tv.withaibuild.customiuizer.installers.SystemUiInstaller")
        val install = installerClass.getMethod(
            "install",
            XposedModuleInterface.PackageReadyParam::class.java,
            PrefMap::class.java
        )
        assertTrue("install() must be public", Modifier.isPublic(install.modifiers))
        assertTrue("install() must be static", Modifier.isStatic(install.modifiers))

        // 2. Registry probe: all SystemUi features can be registered and installAll() works.
        FeatureInstallStateTestAccess.clear()
        val registry = FeatureInstallRegistry()
        val lpparam = fakePackageReadyParam()
        val mPrefs = PrefMap()
        val features = SystemUiFeatures.all(lpparam, mPrefs)
        for (feature in features) {
            registry.register(feature)
        }
        val results = registry.installAll(FeatureTarget.SYSTEM_UI, InstallPhase.PACKAGE_READY, mPrefs, true)
        assertEquals(
            "installAll(SYSTEM_UI, PACKAGE_READY) must be called for every registered feature",
            features.size,
            results.size
        )

        // 3. Auxiliary source checks: ensure the source still delegates to SystemUiFeatures and installAll.
        val source = source("app/src/main/java/tv/withaibuild/customiuizer/installers/SystemUiInstaller.java")
        assertFalse(
            "install() source should not directly read mPrefs",
            source.contains("mPrefs.get")
        )
        assertTrue(
            "install() source should use SystemUiFeatures",
            source.contains("SystemUiFeatures")
        )
        assertTrue(
            "install() source should call installAll",
            source.contains("installAll")
        )
        assertTrue(
            "install() source should target SYSTEM_UI",
            source.contains("FeatureTarget.SYSTEM_UI")
        )
        assertTrue(
            "install() source should use PACKAGE_READY",
            source.contains("InstallPhase.PACKAGE_READY")
        )
    }

    @Test
    fun allSystemUiFeaturesAreRegistered() {
        val features = SystemUiFeatures.all(fakePackageReadyParam(), PrefMap())

        assertEquals(
            "SystemUI includes Control Center battery percentage, quick settings feedback and status bar presentations",
            102,
            features.size
        )
        val uniqueIds = features.map { it.id }.toSet()
        assertEquals("Every feature must have a unique FeatureId", features.size, uniqueIds.size)

        for (feature in features) {
            assertEquals(FeatureTarget.SYSTEM_UI, feature.target)
            assertEquals(InstallPhase.PACKAGE_READY, feature.phase)
        }
    }

    @Test fun batteryAndSignalPresentationsStayLazyAndDisabledByDefault() {
        val prefs = PrefMap()
        val features = SystemUiFeatures.all(fakePackageReadyParam(), prefs)
        for ((id, key) in listOf(IosStatusBarBatteryFeatureId to "system_statusbar_ios_battery",
            ClassicSignalFeatureId to "system_statusbar_signal_dots", QsToggleToastFeatureId to "system_cc_tile_toggle_toast")) {
            val feature = features.single { it.id == id }
            assertTrue(feature is tv.withaibuild.customiuizer.mods.utils.LazyFeatureSpec)
            assertEquals(key, feature.preferenceKey)
            assertFalse(feature.isEnabled(prefs))
            prefs.put(key, true)
            assertTrue(feature.isEnabled(prefs))
        }
    }

    @Test fun controlCenterPercentIsIndependentOfStatusBarHidingAndYieldsToDuo() {
        val prefs = PrefMap().apply { put("system_statusbaricons_battery2", true) }
        val spec = SystemUiFeatures.all(fakePackageReadyParam(), prefs).single { it.id == ControlCenterBatteryPercentFeatureId }
        assertFalse(spec.isEnabled(prefs))
        prefs.put("system_cc_battery_percent", true)
        assertTrue(spec.isEnabled(prefs))
        prefs.put("system_statusbar_duo", true)
        assertFalse(spec.isEnabled(prefs))
        assertFalse(spec.create().isEnabled(prefs))
    }

    @Test fun drawerBlurInstallsOnlyForValidNonDefaultPercentages() {
        val prefs = PrefMap()
        val spec = SystemUiFeatures.all(fakePackageReadyParam(), prefs).single { it.id == DrawerBlurRatioFeatureId }
        val feature = spec.create()
        assertEquals("system_drawer_blur", spec.preferenceKey)
        assertFalse(spec.isEnabled(prefs))
        for (value in listOf(-1, 0, 99, 100, 101, "20")) {
            prefs.put("system_drawer_blur", value)
            val enabled = value is Int && value in 0..99
            assertEquals(enabled, spec.isEnabled(prefs))
            assertEquals(enabled, feature.isEnabled(prefs))
        }
    }

    @Test fun drawerBlurDoesNotRetryMissingSystemUiClasses() {
        val prefs = PrefMap().apply { put("system_drawer_blur", 50) }
        val spec = SystemUiFeatures.all(fakePackageReadyParam(), prefs).single { it.id == DrawerBlurRatioFeatureId }
        assertEquals(FeatureInstallResult.FAILED_PERMANENT, spec.create().install())
    }

    @Test fun homeIndicatorIsLazyAndRespectsTheExistingHideNavigationOption() {
        val prefs=PrefMap()
        val feature=SystemUiFeatures.all(fakePackageReadyParam(),prefs).single { it.id==IosHomeIndicatorFeatureId }
        assertEquals("controls_ios_home_indicator",feature.preferenceKey)
        assertFalse(feature.isEnabled(prefs))
        prefs.put("controls_ios_home_indicator",true)
        assertTrue(feature.isEnabled(prefs))
        prefs.put("controls_nonavbar",true)
        assertFalse(feature.isEnabled(prefs))
    }

    @Test fun batteryPresentationHasOneOwner() {
        val prefs = PrefMap().apply {
            put("system_statusbar_ios_battery", true)
        }
        val features = SystemUiFeatures.all(fakePackageReadyParam(), prefs)
        val battery = features.single { it.id == IosStatusBarBatteryFeatureId }
        for (owner in listOf("system_statusbar_duo", "system_statusbar_batterystyle", "system_statusbaricons_battery1")) {
            assertTrue(battery.isEnabled(prefs))
            prefs.put(owner, true)
            assertFalse(battery.isEnabled(prefs))
            prefs.put(owner, false)
        }
        assertTrue(battery.isEnabled(prefs))
    }

    @Test
    fun retiredNotificationKeysHaveNoFeatureAndDoNotEnableCalendarClockReplacement() {
        val retiredPrefs = PrefMap().apply {
            put("system_betterpopups_delay", 10)
            put("system_betterpopups_nohide", true)
            put("system_minimalnotifview", true)
            put("system_shortcut_app", "com.example.app|com.example.Main")
        }
        val features = SystemUiFeatures.all(fakePackageReadyParam(), retiredPrefs)
        val retiredKeys = setOf(
            "system_betterpopups_delay",
            "system_betterpopups_nohide",
            "system_minimalnotifview",
            "system_shortcut_app",
        )
        assertTrue(features.none { it.preferenceKey in retiredKeys })
        val replacement = features.single { it.id == ReplaceShortcutAppFeatureId }
        assertEquals("system_calendar_app", replacement.preferenceKey)
        assertFalse(replacement.isEnabled(retiredPrefs))
        assertTrue(replacement.isEnabled(PrefMap().apply {
            put("system_calendar_app", "com.example.calendar|com.example.Main")
        }))
        assertTrue(replacement.isEnabled(PrefMap().apply {
            put("system_clock_app", "com.example.clock|com.example.Main")
        }))
    }

    @Test
    fun duoFeatureIsLazyDisabledByDefaultAndRestrictedToSystemUi() {
        val off = PrefMap()
        val spec = SystemUiFeatures.all(fakePackageReadyParam(), off).single { it.id == DuoStatusBarFeatureId }
        assertFalse(spec.isEnabled(off))
        assertEquals(FeatureTarget.SYSTEM_UI, spec.target)
        assertEquals(InstallPhase.PACKAGE_READY, spec.phase)
        assertEquals(254, spec.id.id)
        val on = PrefMap().apply { put("system_statusbar_duo", true) }
        assertTrue(spec.isEnabled(on))
        assertTrue(spec.create() is DuoStatusBarFeature)
    }

    @Test
    fun safeVolumeWarningFeatureRetainsItsIdHostPhaseAndDisabledDefault() {
        val off = PrefMap()
        val spec = SystemUiFeatures.all(fakePackageReadyParam(), off).single { it.id == HideSafeVolumeDlgFeatureId }
        assertEquals(140, spec.id.id)
        assertEquals("system_nosafevolume", spec.preferenceKey)
        assertEquals(FeatureTarget.SYSTEM_UI, spec.target)
        assertEquals(InstallPhase.PACKAGE_READY, spec.phase)
        assertFalse(spec.isEnabled(off))
        assertTrue(spec.isEnabled(PrefMap().apply { put("system_nosafevolume", true) }))
    }

    @Test
    fun foregroundMonitorIsNotInstalledSolelyForImeCursorControl() {
        val feature = ForegroundMonitorFeature(fakePackageReadyParam())

        assertEquals(ForegroundMonitorFeatureId, feature.id)
        assertEquals("various_showcallui", feature.preferenceKey)
        assertEquals(FeatureTarget.SYSTEM_UI, feature.target)
        assertEquals(InstallPhase.PACKAGE_READY, feature.phase)

        val off = PrefMap()
        assertFalse(feature.isEnabled(off))

        val on = PrefMap().apply { put("various_showcallui", 2) }
        assertTrue(feature.isEnabled(on))

        val onByCursor = PrefMap().apply { put("controls_volumecursor", true) }
        assertFalse(feature.isEnabled(onByCursor))
    }

    @Test
    fun navBarButtonsFeatureHasCorrectMultiIntGuard() {
        val feature = NavBarButtonsFeature(fakePackageReadyParam(), PrefMap())

        assertEquals(NavBarButtonsFeatureId, feature.id)
        assertEquals("controls_navbarleft_action", feature.preferenceKey)
        assertEquals(FeatureTarget.SYSTEM_UI, feature.target)

        val off = PrefMap()
        assertFalse(feature.isEnabled(off))

        val on = PrefMap().apply { put("controls_navbarrightlong_action", 5) }
        assertTrue(feature.isEnabled(on))
        assertFalse(feature.isEnabled(PrefMap().apply { put("controls_homelong_action", 2) }))
        assertFalse(feature.isEnabled(PrefMap().apply { put("controls_homelong_action", 1) }))
    }

    @Test
    fun hideImeDismissButtonFeatureHasCorrectSingleBooleanGuard() {
        val feature = HideImeDismissButtonFeature(fakePackageReadyParam(), PrefMap())

        assertEquals(HideImeDismissButtonFeatureId, feature.id)
        assertEquals("controls_hide_ime_dismiss_button", feature.preferenceKey)
        assertEquals(FeatureTarget.SYSTEM_UI, feature.target)
        assertEquals(InstallPhase.PACKAGE_READY, feature.phase)

        val off = PrefMap()
        assertFalse(feature.isEnabled(off))

        val on = PrefMap().apply { put("controls_hide_ime_dismiss_button", true) }
        assertTrue(feature.isEnabled(on))
    }

    @Test
    fun statusBarClockTweakFeatureHasCorrectMultiPreferenceGuard() {
        val feature = StatusBarClockTweakFeature(fakePackageReadyParam(), PrefMap())

        assertEquals(StatusBarClockTweakFeatureId, feature.id)
        assertEquals("system_statusbar_clocktweak", feature.preferenceKey)
        assertEquals(FeatureTarget.SYSTEM_UI, feature.target)

        val off = PrefMap()
        assertFalse(feature.isEnabled(off))

        val on = PrefMap().apply { put("system_cc_dateformat", "yyyy") }
        assertTrue(feature.isEnabled(on))
    }

    @Test
    fun monitorDeviceInfoFeatureHasCorrectMultiPreferenceGuard() {
        val feature = MonitorDeviceInfoFeature(fakePackageReadyParam(), PrefMap())

        assertEquals(MonitorDeviceInfoFeatureId, feature.id)
        assertEquals("system_statusbar_batterytempandcurrent", feature.preferenceKey)
        assertEquals(FeatureTarget.SYSTEM_UI, feature.target)

        val off = PrefMap()
        assertFalse(feature.isEnabled(off))

        val on = PrefMap().apply { put("system_statusbar_showdevicetemperature", true) }
        assertTrue(feature.isEnabled(on))
    }

    @Test
    fun statusBarContentGeometryFeatureIsAlwaysEnabled() {
        val feature = StatusBarContentGeometryFeature(fakePackageReadyParam(), PrefMap())

        assertEquals(StatusBarContentGeometryFeatureId, feature.id)
        assertEquals("system_statusbar_content_vertical_offset", feature.preferenceKey)
        assertEquals(FeatureTarget.SYSTEM_UI, feature.target)
        assertEquals(InstallPhase.PACKAGE_READY, feature.phase)
        assertTrue(feature.isEnabled(PrefMap()))
        assertEquals(253, StatusBarContentGeometryFeatureId.id)
    }

    @Test
    fun dualRowSignalFeaturePreservesElseIfSemantics() {
        val feature = DualRowSignalFeature(fakePackageReadyParam(), PrefMap())

        assertEquals(DualRowSignalFeatureId, feature.id)
        assertEquals("system_statusbar_dualsimin2rows", feature.preferenceKey)

        val digitalOn = PrefMap().apply {
            put("system_statusbar_mobile_digital_signal", true)
            put("system_statusbar_dualsimin2rows", true)
        }
        assertFalse(feature.isEnabled(digitalOn))

        val dualOnly = PrefMap().apply {
            put("system_statusbar_dualsimin2rows", true)
        }
        assertTrue(feature.isEnabled(dualOnly))
    }

    private fun fakePackageReadyParam(): XposedModuleInterface.PackageReadyParam {
        return Proxy.newProxyInstance(
            XposedModuleInterface.PackageReadyParam::class.java.classLoader,
            arrayOf(XposedModuleInterface.PackageReadyParam::class.java)
        ) { _, method, _ ->
            when (method.name) {
                "getClassLoader" -> ClassLoader.getSystemClassLoader()
                "toString" -> "FakePackageReadyParam"
                "equals" -> false
                "hashCode" -> 0
                else -> null
            }
        } as XposedModuleInterface.PackageReadyParam
    }

    private fun source(relativePath: String): String {
        var directory = File(System.getProperty("user.dir").orEmpty()).absoluteFile
        val candidates = when {
            relativePath.endsWith(".java") -> listOf(
                relativePath.replace(".java", ".kt"),
                relativePath
            )
            relativePath.endsWith(".kt") -> listOf(
                relativePath,
                relativePath.replace(".kt", ".java")
            )
            else -> listOf(relativePath)
        }
        while (true) {
            for (path in candidates) {
                val candidate = File(directory, path)
                if (candidate.isFile) return candidate.readText()
            }
            directory = directory.parentFile
                ?: error("Repository root not found while locating $relativePath")
        }
    }
}
