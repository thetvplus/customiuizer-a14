package tv.withaibuild.customiuizer.mods.utils.feature

import tv.withaibuild.customiuizer.testsupport.repositorySource as source

import io.github.libxposed.api.XposedModuleInterface
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import tv.withaibuild.customiuizer.mods.utils.FeatureTarget
import tv.withaibuild.customiuizer.mods.utils.InstallPhase
import tv.withaibuild.customiuizer.utils.PrefMap
import java.lang.reflect.Proxy

class SystemServerFeaturesWiringTest {

    @Test
    fun installMethodNoLongerContainsDirectIfConditions() {
        val source = source("app/src/main/java/tv/withaibuild/customiuizer/mods/utils/SystemServerInstaller.kt")
        val installMethod = methodBody(source, "fun install(lpparam:")

        // The old direct preference guards and hook calls should be gone from the installer body.
        assertFalse(
            "install() should not directly check system_screenshot_overlay",
            installMethod.contains("mPrefs.getBoolean(\"system_screenshot_overlay\")")
        )
        assertFalse(
            "install() should not directly call TempHideOverlayAppHook",
            installMethod.contains("SystemWindowHooks.TempHideOverlayAppHook(lpparam)")
        )
        assertFalse(
            "install() should not directly check system_screenanim_duration",
            installMethod.contains("mPrefs.getInt(\"system_screenanim_duration\"")
        )
        assertFalse(
            "install() should not directly call ScreenAnimHook",
            installMethod.contains("SystemDisplayHooks.ScreenAnimHook(lpparam)")
        )
        assertFalse(
            "install() should not directly check various_alarmcompat",
            installMethod.contains("mPrefs.getBoolean(\"various_alarmcompat\")")
        )

        // It should now delegate to the registry and the generated features list.
        assertTrue(
            "install() should register features from SystemServerFeatures",
            installMethod.contains("SystemServerFeatures.all(lpparam)")
        )
        assertTrue(
            "install() should call installAll for SYSTEM_SERVER at SYSTEM_SERVER_STARTING",
            installMethod.contains("installAll(FeatureTarget.SYSTEM_SERVER, InstallPhase.SYSTEM_SERVER_STARTING"),
        )
        assertTrue(
            "unready prefs must not decide business features against the live snapshot",
            installMethod.contains("if (prefReady) mPrefs else PrefMap()"),
        )
        assertTrue(
            "first LOADED snapshot must catch up NOT_INSTALLED features",
            source.contains("installPendingIfPrefsLoaded"),
        )
    }

    @Test
    fun allSystemServerFeaturesAreRegistered() {
        val features = SystemServerFeatures.all(fakeSystemServerStartingParam())

        assertEquals(
            "All 61 supported system_server features should be present",
            61,
            features.size
        )
        val uniqueIds = features.map { it.id }.toSet()
        assertTrue("Application overlay lifecycle must have its own system_server feature",
            features.any { it.id == IslandApplicationOverlayFeatureId })
        assertTrue("VPN automation must have its own preference-gated system_server feature",
            features.any { it.id == VpnAutoSwitchFeatureId })
        val location = features.single { it.id == LocationAutomationFeatureId }
        assertEquals("system_locationauto_enabled", location.preferenceKey)
        val locationPrefs = PrefMap().apply { put("system_locationauto_apps", setOf("example.maps")) }
        assertFalse(location.isEnabled(locationPrefs))
        locationPrefs.put("system_locationauto_enabled", true)
        assertTrue(location.isEnabled(locationPrefs))
        val clicks = features.single { it.id == ExternalLinksFeatureId }
        val nfc = features.single { it.id == CardNfcFeatureId }
        val options = PrefMap().apply { put("system_external_links_apps", setOf("com.tencent.mm")) }
        assertFalse(clicks.isEnabled(options))
        options.put("system_external_links", true)
        assertTrue(clicks.isEnabled(options))
        assertFalse(nfc.isEnabled(options))
        options.put("system_card_nfc", true)
        assertTrue(nfc.isEnabled(options))
        assertTrue(features.any { it.id == AppWindowBehaviorFeatureId })
        assertTrue(features.any { it.id == AppVolumeMemoryFeatureId })
        assertEquals("Every feature must have a unique FeatureId", features.size, uniqueIds.size)
        assertFalse("Global notification policy feature 38 is retired", features.any { it.id.id == 38 })

        for (feature in features) {
            assertEquals(FeatureTarget.SYSTEM_SERVER, feature.target)
            assertEquals(InstallPhase.SYSTEM_SERVER_STARTING, feature.phase)
        }
    }

    @Test fun appBehaviorDoesNotInstallBusinessHooksWhenDisabled() {
        val prefs = PrefMap()
        assertFalse(AppWindowBehaviorFeature.evaluateEnabled(prefs))
        assertFalse(AppVolumeMemoryFeature.evaluateEnabled(prefs))
        prefs.put("system_appbehavior_block", true)
        assertTrue(AppWindowBehaviorFeature.evaluateEnabled(prefs))
        assertFalse(AppVolumeMemoryFeature.evaluateEnabled(prefs))
        prefs.put("system_appbehavior_block", false)
        prefs.put("system_appbehavior_volume", true)
        assertFalse(AppWindowBehaviorFeature.evaluateEnabled(prefs))
        assertTrue(AppVolumeMemoryFeature.evaluateEnabled(prefs))
    }

    @Test fun vpnAutomationIsOptInEvenWhenRulesAreAlreadyConfigured() {
        val feature = VpnAutoSwitchFeature(fakeSystemServerStartingParam())
        val prefs = PrefMap().apply {
            put("system_vpnauto_client", "vpn.client")
            put("system_vpnauto_apps", setOf("app.a"))
        }
        assertFalse(feature.isEnabled(prefs))
        prefs.put("system_vpnauto_enabled", true)
        assertTrue(feature.isEnabled(prefs))
        prefs.put("system_vpnauto_enabled", false)
        assertFalse(feature.isEnabled(prefs))
    }

    @Test
    fun tempHideOverlayAppFeatureHasCorrectGuard() {
        val feature = TempHideOverlayAppFeature(fakeSystemServerStartingParam())

        assertEquals(TempHideOverlayAppFeatureId, feature.id)
        assertEquals("system_screenshot_overlay", feature.preferenceKey)
        assertEquals(FeatureTarget.SYSTEM_SERVER, feature.target)
        assertEquals(InstallPhase.SYSTEM_SERVER_STARTING, feature.phase)

        val disabled = PrefMap()
        assertFalse(feature.isEnabled(disabled))

        val enabled = PrefMap().apply { put("system_screenshot_overlay", true) }
        assertTrue(feature.isEnabled(enabled))
    }

    @Test
    fun openAppInFreeFormFeatureHasCorrectMultiKeyGuard() {
        val feature = OpenAppInFreeFormFeature(fakeSystemServerStartingParam())

        assertEquals(OpenAppInFreeFormFeatureId, feature.id)
        assertEquals("system_fw_forcein_actionsend", feature.preferenceKey)
        assertEquals(FeatureTarget.SYSTEM_SERVER, feature.target)

        val off = PrefMap()
        assertFalse(feature.isEnabled(off))

        val on = PrefMap().apply { put("system_fw_forcein_actionsend", true) }
        assertTrue(feature.isEnabled(on))
        val keys = listOf("system_fw_forcein_actionsend", "system_cc_freeform_when_longclick", "system_notify_openinfw", "system_betterpopups_allowfloat")
        for (mask in 0..15) {
            val prefs = PrefMap().apply { keys.forEachIndexed { index, key -> put(key, mask and (1 shl index) != 0) } }
            assertEquals("Only share/tile rules need system_server: $mask", mask and 3 != 0, feature.isEnabled(prefs))
        }
    }

    @Test
    fun navBarActionsFeatureOnlyInstallsWhenAtLeastOneActionIsConfigured() {
        val feature = NavBarActionsFeature(fakeSystemServerStartingParam())

        assertEquals(NavBarActionsFeatureId, feature.id)
        assertEquals("controls_backlong_action", feature.preferenceKey)
        assertEquals(FeatureTarget.SYSTEM_SERVER, feature.target)

        assertFalse(feature.isEnabled(PrefMap()))
        for (key in listOf("controls_backlong_action", "controls_homelong_action", "controls_menulong_action")) {
            assertFalse(feature.isEnabled(PrefMap().apply { put(key, 1) }))
            assertTrue(feature.isEnabled(PrefMap().apply { put(key, 5) }))
        }
    }

    @Test
    fun powerDoubleTapActionFeatureIsAlwaysInstalledForFirstEnable() {
        val feature = PowerDoubleTapActionFeature(fakeSystemServerStartingParam())

        assertEquals(PowerDoubleTapActionFeatureId, feature.id)
        assertEquals("controls_powerdt_action", feature.preferenceKey)
        assertEquals(FeatureTarget.SYSTEM_SERVER, feature.target)

        assertTrue(feature.isEnabled(PrefMap()))
        assertTrue(feature.isEnabled(PrefMap().apply { put("controls_powerdt_action", 8) }))
    }

    @Test
    fun screenAnimFeatureHasCorrectIntThresholdGuard() {
        val feature = ScreenAnimFeature(fakeSystemServerStartingParam())

        assertEquals(ScreenAnimFeatureId, feature.id)
        assertEquals("system_screenanim_duration", feature.preferenceKey)
        assertEquals(FeatureTarget.SYSTEM_SERVER, feature.target)

        val off = PrefMap()
        assertFalse(feature.isEnabled(off))

        val on = PrefMap().apply { put("system_screenanim_duration", 350) }
        assertTrue(feature.isEnabled(on))
    }

    @Test
    fun allRotationsFeatureHasCorrectStringAsIntGuard() {
        val feature = AllRotationsFeature(fakeSystemServerStartingParam())

        assertEquals(AllRotationsFeatureId, feature.id)
        assertEquals("system_allrotations2", feature.preferenceKey)
        assertEquals(FeatureTarget.SYSTEM_SERVER, feature.target)

        val off = PrefMap()
        assertFalse(feature.isEnabled(off))

        val on = PrefMap().apply { put("system_allrotations2", "2") }
        assertTrue(feature.isEnabled(on))
        for (choice in listOf(1, 2, 3, 4)) {
            val prefs = PrefMap().apply { put("system_allrotations2", choice) }
            assertEquals(choice in 2..3, feature.isEnabled(prefs))
            assertEquals(choice in 2..3, AndroidAllRotationsFeature.evaluateEnabled(prefs))
        }
    }

    @Test
    fun statusBarHeightInsetsFeatureEnabled_forAllCustomValues() {
        val feature = StatusBarHeightInsetsFeature(fakeSystemServerStartingParam())

        assertEquals(StatusBarHeightInsetsFeatureId, feature.id)
        assertEquals("system_statusbarheight", feature.preferenceKey)
        assertEquals(FeatureTarget.SYSTEM_SERVER, feature.target)

        val off = PrefMap()
        assertFalse(feature.isEnabled(off))

        assertTrue(feature.isEnabled(PrefMap().apply { put("system_statusbarheight", 12) }))
        assertTrue(feature.isEnabled(PrefMap().apply { put("system_statusbarheight", 27) }))
        assertTrue(feature.isEnabled(PrefMap().apply { put("system_statusbarheight", 28) }))
        assertTrue(feature.isEnabled(PrefMap().apply { put("system_statusbarheight", 35) }))
        assertTrue(feature.isEnabled(PrefMap().apply { put("system_statusbarheight", 38) }))
        assertTrue(feature.isEnabled(PrefMap().apply { put("system_statusbarheight", 40) }))
        assertFalse(feature.isEnabled(PrefMap().apply { put("system_statusbarheight", 11) }))
    }

    @Test
    fun disableWindowBlursPolicy_isAlwaysInstalledFromDefaultOffState() {
        val feature = DisableWindowBlursFeature(fakeSystemServerStartingParam())

        assertEquals(DisableWindowBlursFeatureId, feature.id)
        assertEquals("system_disable_window_blurs", feature.preferenceKey)
        assertEquals(FeatureTarget.SYSTEM_SERVER, feature.target)
        assertTrue(feature.isEnabled(PrefMap()))
        assertTrue(feature.isEnabled(PrefMap().apply { put("system_disable_window_blurs", true) }))
    }

    @Test
    fun noAccessDeviceLogsRequestFeatureHandlesNonHookSuffixMethod() {
        val feature = NoAccessDeviceLogsRequestFeature(fakeSystemServerStartingParam())

        assertEquals(NoAccessDeviceLogsRequestFeatureId, feature.id)
        assertEquals("various_disable_access_devicelogs", feature.preferenceKey)
        assertEquals(FeatureTarget.SYSTEM_SERVER, feature.target)

        val on = PrefMap().apply { put("various_disable_access_devicelogs", true) }
        assertTrue(feature.isEnabled(on))
    }

    @Test
    fun usbDefaultFunctionFeatureIsAlwaysInstalled() {
        val feature = UsbDefaultFunctionFeature(fakeSystemServerStartingParam())

        assertEquals(UsbDefaultFunctionFeatureId, feature.id)
        assertEquals("system_usb_default_function", feature.preferenceKey)
        assertEquals(FeatureTarget.SYSTEM_SERVER, feature.target)
        assertEquals(InstallPhase.SYSTEM_SERVER_STARTING, feature.phase)

        val off = PrefMap()
        assertTrue("USB default function feature must be always-on", feature.isEnabled(off))

        val on = PrefMap().apply { put("system_usb_default_function", 2) }
        assertTrue(feature.isEnabled(on))
    }

    private fun fakeSystemServerStartingParam(): XposedModuleInterface.SystemServerStartingParam {
        return Proxy.newProxyInstance(
            XposedModuleInterface.SystemServerStartingParam::class.java.classLoader,
            arrayOf(XposedModuleInterface.SystemServerStartingParam::class.java)
        ) { _, method, _ ->
            when (method.name) {
                "getClassLoader" -> ClassLoader.getSystemClassLoader()
                "toString" -> "FakeSystemServerStartingParam"
                "equals" -> false
                "hashCode" -> 0
                else -> null
            }
        } as XposedModuleInterface.SystemServerStartingParam
    }

    private fun methodBody(source: String, header: String): String {
        val start = source.indexOf(header)
        check(start >= 0) { "Method header '$header' not found" }
        val bodyStart = source.indexOf('{', start)
        check(bodyStart >= 0) { "Method body start not found for '$header'" }
        var braceCount = 0
        var i = bodyStart
        while (i < source.length) {
            when (source[i]) {
                '{' -> braceCount++
                '}' -> {
                    braceCount--
                    if (braceCount == 0) {
                        return source.substring(start, i + 1)
                    }
                }
            }
            i++
        }
        error("Method closing brace not found for '$header'")
    }
}
