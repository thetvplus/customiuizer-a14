package tv.withaibuild.customiuizer.utils

import android.app.Application
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import tv.withaibuild.customiuizer.mods.appbehavior.AppBehaviorPolicy
import tv.withaibuild.customiuizer.mods.locationauto.LocationAutomationOptions
import tv.withaibuild.customiuizer.mods.utils.PreferenceBootstrap
import tv.withaibuild.customiuizer.qs.AutoRotateService

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class CommittedSystemPreferencesTest {
    private val enabled = "pref_key_system_wifiauto_enabled"
    private val rules = "pref_key_system_wifiauto_rules"
    private fun read(prefs: FakeSharedPreferences, key: String? = null) =
        CommittedSystemPreferences.values(CommittedSystemPreferences.read(prefs, key))

    @Test fun singleChangesUseTypedReadsAndDeletionExplicitlyPublishesTheDefault() {
        val committed = FakeSharedPreferences().apply { put(enabled, true) }
        assertEquals(mapOf(enabled to true), read(committed, enabled))
        committed.edit().remove(enabled).commit()
        assertEquals(mapOf(enabled to false), read(committed, enabled))
        assertEquals(0, committed.getAllCount)
        assertThrows(IllegalArgumentException::class.java) { read(committed, "pref_key_other") }
        assertFalse(CommittedSystemPreferences.owns("pref_key_system_appbehavior_unrecognized"))
    }

    @Test fun bulkSnapshotIsAtomicTypedAndRestrictedToTheSystemAllowlist() {
        val apps = linkedSetOf("sample.player")
        val committed = FakeSharedPreferences().apply {
            put("pref_key_system_appbehavior_rotation_apps", apps)
            put("pref_key_system_appbehavior_block_limit", 30)
            put(rules, "[]")
            put("pref_key_other_private", "secret")
        }
        val snapshot = read(committed)
        assertEquals(1, committed.getAllCount)
        assertEquals(52, snapshot.size)
        assertEquals("exclude", snapshot["pref_key_system_vpnauto_network_mode"])
        assertEquals(false, snapshot["pref_key_system_external_links"])
        assertEquals(emptySet<String>(), snapshot["pref_key_system_external_links_apps"])
        assertEquals(false, snapshot["pref_key_system_card_nfc"])
        assertFalse(snapshot.containsKey("pref_key_system_chargeanimtime")) // SystemUI only
        assertEquals(30, snapshot["pref_key_system_appbehavior_block_limit"])
        assertEquals("[]", snapshot[rules])
        assertEquals(0, snapshot["pref_key_system_locationauto_close_delay"])
        assertFalse(snapshot.containsKey("pref_key_other_private"))
        apps.clear()
        assertEquals(setOf("sample.player"), snapshot["pref_key_system_appbehavior_rotation_apps"])
    }

    @Test fun vpnTargetTriggersAndNetworkRulesRefreshTogetherAndDeletionClearsStaleRules() {
        val prefix = "pref_key_system_vpnauto_"
        val key = prefix + "exclude_networks"
        val home = WifiAutomaticSettings.Identity(" 家|Home ", "aa:bb:cc:dd:ee:ff")
        val rules = setOf(VpnAutoSwitchSettings.NetworkRules.encode(home), "|Mesh")
        val committed = FakeSharedPreferences().apply {
            put(prefix + "enabled", true)
            put(prefix + "apps", setOf("app.a"))
            put(prefix + "client", "vpn.client")
            put(key, rules)
            put(prefix + "exclude_mobile", true)
        }
        val stale = FakeSharedPreferences().apply { put(key, setOf("|old")) }
        val prefs = PrefMap()
        val snapshots = mutableListOf<VpnAutoSwitchSettings.Options>()
        val bootstrap = PreferenceBootstrap.create(prefs, { stale }) { snapshots.add(VpnAutoSwitchSettings.Options.read(prefs)) }
        assertTrue(bootstrap.bootstrap())
        bootstrap.refreshRemoteKey(null, read(committed))
        val initial = snapshots.single()
        assertTrue(initial.configured)
        assertEquals(setOf(home, WifiAutomaticSettings.Identity("Mesh", null)), initial.networkRules.wifi)
        assertTrue(initial.networkRules.mobile)
        assertFalse(initial.networkRules.allWifi)
        assertFalse(initial.networkRules.onlySelected)
        val mode = prefix + "network_mode"
        committed.put(mode, "include")
        bootstrap.refreshRemoteKey(mode, read(committed, mode))
        assertEquals(initial.networkRules.copy(onlySelected = true), snapshots.last().networkRules)
        committed.edit().remove(mode).commit()
        bootstrap.refreshRemoteKey(mode, read(committed, mode))
        assertEquals(initial, snapshots.last())
        committed.edit().remove(key).commit()
        bootstrap.refreshRemoteKey(key, read(committed, key))
        assertEquals(initial.copy(networkRules = VpnAutoSwitchSettings.NetworkRules(mobile = true)), snapshots.last())
        committed.put(key, (0..WifiAutomaticSettings.MAX_RULES).map { "|wifi$it" }.toSet())
        committed.put(prefix + "apps", (0..VpnAutoSwitchSettings.MAX_APPS).map { "app.$it" }.toSet())
        assertEquals(emptySet<String>(), read(committed, key)[key])
        assertEquals(emptySet<String>(), read(committed)[prefix + "apps"])
        val backup = mapOf(key to rules, prefix + "exclude_wifi" to true, prefix + "exclude_mobile" to false, mode to "include")
        assertEquals(backup, BackupRestore.validateAndNormalizeEntries(backup).first)
    }

    @Test fun numericChargeChoiceDoesNotBreakBulkAutomationOrSingleUpdates() {
        val key = "pref_key_system_nolightuponcharges"
        val committed = FakeSharedPreferences().apply { put(key, 2); put(enabled, true) }
        assertEquals(mapOf(key to "2"), read(committed, key))
        assertEquals(0, committed.getAllCount)
        val bulk = read(committed)
        assertEquals("2", bulk[key])
        assertEquals(true, bulk[enabled])
    }

    @Test fun allRotationsFollowsCommittedChoicesAndRestoresTheNativeDefault() {
        val key = "pref_key_system_allrotations2"
        val committed = FakeSharedPreferences().apply { put(key, 2) }
        assertEquals(mapOf(key to "2"), read(committed, key))
        assertEquals(0, committed.getAllCount)
        assertEquals("2", read(committed)[key])
        committed.put(key, "3")
        assertEquals(mapOf(key to "3"), read(committed, key))
        committed.edit().remove(key).commit()
        assertEquals(mapOf(key to "1"), read(committed, key))
        assertEquals("1", read(committed)[key])
    }

    @Test fun keyControlsPublishTheirDisabledValuesAndAcceptBothMediaChoiceEncodings() {
        val up = "pref_key_controls_volumemedia_up"
        val down = "pref_key_controls_volumemedia_down"
        val torch = "pref_key_controls_powerflash"
        val prefs = FakeSharedPreferences().apply { put(up, 87); put(down, "88"); put(torch, true) }
        assertEquals("87", read(prefs, up)[up])
        assertEquals("88", read(prefs, down)[down])
        assertEquals(true, read(prefs, torch)[torch])
        assertEquals("87", read(prefs)[up])
        prefs.edit().clear().commit()
        val cleared = read(prefs)
        assertEquals("0", cleared[up])
        assertEquals("0", cleared[down])
        assertEquals(1, cleared["pref_key_controls_powerdt_action"])
        for (key in listOf(torch, torch + "_delay", "pref_key_controls_volumedowndt_torch")) {
            assertEquals(false, cleared[key])
            assertEquals(false, read(prefs, key)[key])
        }
    }

    @Test fun removingRotationTileClearsTheLockAndPublishesUnrestrictedRotation() {
        val key = "pref_key_qs_autorotate_state"
        val prefs = FakeSharedPreferences().apply { put(key, 2) }
        val original = AppHelper.appPrefs
        try {
            AppHelper.appPrefs = prefs
            AutoRotateService().onTileRemoved()
            assertFalse(prefs.contains(key))
            assertEquals(0, read(prefs, key)[key])
        } finally {
            AppHelper.appPrefs = original
        }
    }

    @Test fun clearingDisplayOverridesReleasesStaleSettingsBeforeDispatch() {
        val defaults = mapOf(
            "pref_key_system_orientationlock" to false, "pref_key_qs_autorotate_state" to 0,
            "pref_key_system_allrotations2" to "1",
            "pref_key_system_screenanim_duration" to 0, "pref_key_system_dimtime" to 0,
            "pref_key_system_other_wallpaper_scale" to 6, "pref_key_system_force_darken_allapps" to false,
            "pref_key_system_nolightuponcharges" to "1", "pref_key_system_autobrightness" to false,
            "pref_key_system_autobrightness_limitmin" to false, "pref_key_system_autobrightness_limitmax" to false,
            "pref_key_system_autobrightness_min" to 25, "pref_key_system_autobrightness_max" to 75,
            "pref_key_system_autobrightness_reset_when_screenoff" to false
        )
        val stale = FakeSharedPreferences().apply {
            for ((key, value) in defaults) put(key, when (value) {
                is Boolean -> true
                is Int -> 50
                else -> "2"
            })
        }
        val cleared = FakeSharedPreferences()
        val prefs = PrefMap()
        val observed = mutableListOf<Map<String, Any>>()
        val bootstrap = PreferenceBootstrap.create(prefs, { stale }) { observed.add(prefs.getAll()) }
        assertTrue(bootstrap.bootstrap())
        for ((key, value) in defaults) {
            bootstrap.refreshRemoteKey(key, read(cleared, key))
            assertEquals(value, observed.last()[key.removePrefix("pref_key_")])
        }
        assertEquals(0, cleared.getAllCount)
        bootstrap.refreshRemoteKey(null, read(cleared))
        assertEquals(defaults.size + 1, observed.size)
        for ((key, value) in defaults) assertEquals(value, observed.last()[key.removePrefix("pref_key_")])
        assertEquals("2", stale.getString("pref_key_system_nolightuponcharges", ""))
    }

    @Test fun acknowledgedBulkAndSingleChangesReplaceAStaleSystemServerCacheBeforeDispatch() {
        val stale = FakeSharedPreferences().apply {
            put("pref_key_system_noscreenlock", "1")
            put(enabled, true)
            put("pref_key_system_appbehavior_brightness", true)
            put("pref_key_system_appbehavior_brightness_apps", setOf("sample.player"))
            put("pref_key_system_appbehavior_brightness_values", "sample.player=10")
        }
        val committed = FakeSharedPreferences().apply {
            put(enabled, false)
            put("pref_key_system_appbehavior_brightness", true)
            put("pref_key_system_appbehavior_brightness_apps", setOf("sample.player"))
            put("pref_key_system_appbehavior_brightness_values", "sample.player=45")
        }
        val prefs = PrefMap()
        val observations = mutableListOf<Pair<Boolean, Float>>()
        val bootstrap = PreferenceBootstrap.create(prefs, { stale }) {
            observations.add(prefs.getBoolean("system_wifiauto_enabled") to
                AppBehaviorPolicy.read(prefs).brightness("sample.player", "Player", .9f))
        }
        assertTrue(bootstrap.bootstrap())
        bootstrap.refreshRemoteKey(null, read(committed))
        assertEquals(listOf(false to .45f), observations)
        committed.put(enabled, true)
        bootstrap.refreshRemoteKey(enabled, read(committed, enabled))
        committed.edit().remove(enabled).commit()
        bootstrap.refreshRemoteKey(enabled, read(committed, enabled))
        assertEquals(listOf(false to .45f, true to .45f, false to .45f), observations)
        assertTrue(stale.getBoolean(enabled, false))
        assertEquals("sample.player=10", stale.getString("pref_key_system_appbehavior_brightness_values", ""))
    }

    @Test fun transportIsBoundedWithoutMakingOversizedRulesValid() {
        val committed = FakeSharedPreferences().apply {
            put(rules, "x".repeat(100000))
            put("pref_key_system_appbehavior_volume_apps", (0..999).map { "sample.player$it" }.toSet())
        }
        val snapshot = read(committed)
        assertEquals(65537, (snapshot[rules] as String).length)
        assertTrue(WifiAutomaticSettings.decode(snapshot[rules] as String).isEmpty())
        assertEquals(256, (snapshot["pref_key_system_appbehavior_volume_apps"] as Set<*>).size)
    }

    @Test fun brightnessEditorAndBothPublicationPathsKeepTheSameAppsAndWholeLevels() {
        val key = "pref_key_system_appbehavior_brightness"
        val apps = (0..256).map { "sample." + "a".repeat(245) + it.toString().padStart(3, '0') }
        val edited = apps.take(256)
        val committed = FakeSharedPreferences().apply {
            put(key, true)
            put(key + "_apps", apps.reversed().toSet())
            put(key + "_values", edited.joinToString(";") { "$it=100" })
        }
        for (values in listOf(committed.all, read(committed))) {
            val prefs = PrefMap().apply { replaceSnapshot(values) }
            val policy = AppBehaviorPolicy.read(prefs)
            assertTrue(edited.first() in policy.brightness)
            assertFalse(apps.last() in policy.brightness)
            assertEquals(256, policy.levels.size)
            assertEquals(100, policy.levels[edited.last()])
        }
    }

    @Test fun committedLocationRulesReplaceStaleValuesBeforeObserversRun() {
        val prefix = "pref_key_system_locationauto_"
        val stale = FakeSharedPreferences().apply {
            put(prefix + "enabled", true)
            put(prefix + "close", true)
            put(prefix + "apps", setOf("sample.old"))
        }
        val committed = FakeSharedPreferences().apply {
            put(prefix + "enabled", true)
            put(prefix + "apps", setOf("sample.maps"))
        }
        val prefs = PrefMap()
        val observed = mutableListOf<LocationAutomationOptions>()
        val bootstrap = PreferenceBootstrap.create(prefs, { stale }) {
            observed.add(LocationAutomationOptions.read(prefs))
        }
        assertTrue(bootstrap.bootstrap())
        bootstrap.refreshRemoteKey(null, read(committed))
        committed.put(prefix + "mode", "block")
        bootstrap.refreshRemoteKey(prefix + "mode", read(committed, prefix + "mode"))
        committed.put(prefix + "close_delay", 99)
        bootstrap.refreshRemoteKey(prefix + "close_delay", read(committed, prefix + "close_delay"))
        assertEquals(listOf(
            LocationAutomationOptions(true, "allow", setOf("sample.maps"), false),
            LocationAutomationOptions(true, "block", setOf("sample.maps"), false),
            LocationAutomationOptions(true, "block", setOf("sample.maps"), false, 30),
        ), observed)
    }
}
