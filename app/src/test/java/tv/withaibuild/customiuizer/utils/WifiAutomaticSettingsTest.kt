package tv.withaibuild.customiuizer.utils

import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import tv.withaibuild.customiuizer.mods.wifiauto.WifiNetworkTracker
import tv.withaibuild.customiuizer.utils.WifiAutomaticSettings as Settings

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class WifiAutomaticSettingsTest {
    private fun options(enabled: Boolean, rules: List<Settings.Rule>) = Settings.read(PrefMap().apply {
        put(Settings.PREFIX + "enabled", enabled)
        put(Settings.PREFIX + "rules", Settings.encode(rules))
    })

    @Test fun onlyTheCurrentEnabledRulesMayDriveQueuedNetworkEvents() {
        val rule = Settings.Rule("home", "Home", "home", dnd = 2)
        val prefs = PrefMap().apply {
            put(Settings.PREFIX + "enabled", true)
            put(Settings.PREFIX + "rules", Settings.encode(listOf(rule)))
        }
        val original = Settings.read(prefs)
        prefs.put("system_vpnauto_enabled", true)
        assertSame(original, Settings.read(prefs, original))
        assertTrue(original.current(prefs))
        prefs.put(Settings.PREFIX + "rules", Settings.encode(listOf(rule.copy(dnd = 3))))
        assertFalse(original.current(prefs))
        val edited = Settings.read(prefs, original)
        assertEquals(3, edited.match(Settings.Identity("home", null))?.dnd)
        prefs.put(Settings.PREFIX + "enabled", false)
        assertFalse(edited.current(prefs))
        assertFalse(Settings.read(prefs, edited).active)
    }

    @Test fun nativeZenConfigurationsWithAutomaticOrTimedRulesAreNeverTakenOver() {
        val loader = javaClass.classLoader!!
        val configType = Class.forName("android.service.notification.ZenModeConfig", true, loader)
        val ruleType = Class.forName("android.service.notification.ZenModeConfig\$ZenRule", true, loader)
        val config = configType.getDeclaredConstructor().newInstance()
        val gate = tv.withaibuild.customiuizer.mods.wifiauto.WifiDndPolicyGate(loader)
        assertTrue(gate.accepts(config))
        val rule = ruleType.getDeclaredConstructor().newInstance()
        @Suppress("UNCHECKED_CAST")
        val automatic = configType.getField("automaticRules").get(config) as MutableMap<String, Any>
        automatic["schedule"] = rule
        ruleType.getField("enabled").setBoolean(rule, true)
        assertFalse(gate.accepts(config))
        ruleType.getField("enabled").setBoolean(rule, false)
        assertTrue(gate.accepts(config))
        configType.getField("manualRule").set(config, rule)
        ruleType.getField("conditionId").set(rule, android.net.Uri.parse("condition://android/countdown/123"))
        assertFalse(gate.accepts(config))
        assertFalse(gate.accepts(null))
    }
    @Test fun unknownSsidAndRedactedBssidNeverBecomeAnExactApMatch() {
        assertNull(Settings.identity("<unknown ssid>", "00:11:22:33:44:55"))
        assertNull(Settings.identity("", null))
        val id = Settings.identity("\"home\"", "02:00:00:00:00:00")!!
        assertEquals("home", id.ssid); assertNull(id.bssid)
        val exact = Settings.Rule("ap", "AP", "home", "00:11:22:33:44:55", dnd = 2)
        assertNull(options(true, listOf(exact)).match(id))
    }

    @Test fun literalHexNamesDoNotMatchNonUtf8BytesOrDropLongIdentities() {
        val literal = checkNotNull(Settings.identity("\"fffe\"", null))
        val bytes = checkNotNull(Settings.identity("fffe", null))
        assertFalse(literal.binary)
        assertTrue(bytes.binary)
        val textRule = Settings.Rule("text", "Text", "fffe", rotation = 1)
        val names = options(true, listOf(textRule))
        assertEquals(textRule, names.match(literal))
        assertNull(names.match(bytes))
        val rawRule = textRule.copy(id = "bytes", binary = true, vpn = 0)
        val both = options(true, listOf(rawRule, textRule))
        assertEquals(rawRule, both.match(bytes))
        assertEquals(textRule, both.match(literal))
        assertFalse(Settings.encode(listOf(textRule)).contains("\"binary\""))
        assertFalse(rawRule.copy(ssid = "fff").valid)
        assertFalse(rawRule.copy(ssid = "not-hex!").valid)
        assertFalse(rawRule.copy(ssid = "ff".repeat(33)).valid)
        assertEquals(Settings.Identity("ff".repeat(32), null, true), Settings.identity("ff".repeat(32), null))
        assertNull(Settings.identity("ff".repeat(33), null))
    }

    @Test fun aPinnedByteSequenceDoesNotBlockATextNameOnTheSameSpelling() {
        val tracker = WifiNetworkTracker()
        val literal = Settings.Rule("text", "Text", "fffe", rotation = 1)
        val pinned = literal.copy(id = "raw", binary = true, bssid = "00:11:22:33:44:55")
        val config = options(true, listOf(literal, pinned))
        tracker.initialReadComplete()
        tracker.wifi("a", Settings.identity("\"fffe\"", null))
        assertEquals(literal, tracker.state(config).identity?.let(config::match))
        tracker.wifi("a", Settings.identity("fffe", null))
        assertFalse(tracker.state(config).known)
        tracker.wifi("a", Settings.identity("fffe", pinned.bssid))
        assertEquals(pinned, tracker.state(config).identity?.let(config::match))
    }

    @Test fun aMissingAddressWaitsOnlyIfTheAddressCouldChangeTheWinningRule() {
        val tracker = WifiNetworkTracker()
        val name = Settings.Rule("name", "Home", "home", dnd = 2)
        val exact = name.copy(id = "ap", bssid = "00:11:22:33:44:55", dnd = 3)
        val pinned = options(true, listOf(name, exact))
        val priority = options(true, listOf(name.copy(priority = 1), exact))
        tracker.initialReadComplete()
        tracker.wifi("a", Settings.Identity("home", null))
        assertFalse(tracker.state(pinned).known)
        assertEquals(name.id, tracker.state(priority).identity?.let(priority::match)?.id)
        tracker.wifi("a", Settings.Identity("home", "00:11:22:33:44:66"))
        tracker.wifi("b", Settings.Identity("home", "00:11:22:33:44:77"))
        assertEquals(name, tracker.state(pinned).identity?.let(pinned::match))
        tracker.wifi("b", Settings.Identity("home", exact.bssid))
        assertFalse(tracker.state(pinned).known)
        tracker.lost("a")
        assertEquals(exact, tracker.state(pinned).identity?.let(pinned::match))
    }
    @Test fun priorityThenBssidThenStableOrderAndAnyApRoaming() {
        val any = Settings.Rule("home", "Home", "home", dnd = 2)
        val exact = any.copy(id = "ap", bssid = "00:11:22:33:44:55")
        val id = Settings.Identity("home", "00:11:22:33:44:55")
        assertEquals(exact, options(true, listOf(any, exact)).match(id))
        assertEquals(any.copy(priority = 1), options(true, listOf(any.copy(priority = 1), exact)).match(id))
        assertEquals(any, options(true, listOf(any)).match(id.copy(bssid = "aa:bb:cc:dd:ee:ff")))
        assertNull(options(false, listOf(any)).match(id))
        assertFalse(options(true, listOf(any.copy(enabled = false))).active)
        assertFalse(options(true, listOf(any.copy(dnd = -1))).active)
    }
    @Test fun sameNameOverlapRechecksAddressRulesWithoutDiscardingEitherAccessPoint() {
        val tracker = WifiNetworkTracker()
        val any = Settings.Rule("home", "Home", "home", dnd = 2)
        val exact = any.copy(id = "ap", bssid = "00:11:22:33:44:55", dnd = 3)
        val names = options(true, listOf(any, exact.copy(ssid = "office")))
        val pinned = options(true, listOf(any, exact))
        tracker.initialReadComplete()
        tracker.wifi("a", Settings.Identity("home", exact.bssid))
        tracker.wifi("b", Settings.Identity("home", "aa:bb:cc:dd:ee:ff"))
        assertEquals(any, tracker.state(names).identity?.let(names::match))
        assertFalse(tracker.state(pinned).known)
        val priority = options(true, listOf(exact, any.copy(priority = 1)))
        assertEquals(any.id, tracker.state(priority).identity?.let(priority::match)?.id)
        tracker.wifi("b", Settings.Identity("home", null))
        assertFalse(tracker.state(pinned).known)
        val disabled = options(true, listOf(any, exact.copy(enabled = false)))
        assertEquals(any, tracker.state(disabled).identity?.let(disabled::match))
        tracker.lost("b")
        assertEquals(exact, tracker.state(pinned).identity?.let(pinned::match))
    }

    @Test fun roundTripAndTypedBackupPreserveAllIndependentChoices() {
        val rules = listOf(
            Settings.Rule("a", "Home", "家里的网络", dnd = 4, ringer = 1, rotation = 1, vpn = 0),
            Settings.Rule("b", "Bytes", "ff".repeat(32), binary = true, priority = 1, rotation = 0),
        )
        val encoded = Settings.encode(rules)
        assertEquals(rules, Settings.decode(encoded))
        val (restored, counts) = BackupRestore.validateAndNormalizeEntries(mapOf("pref_key_system_wifiauto_rules" to encoded))
        assertEquals(encoded, restored["pref_key_system_wifiauto_rules"]); assertEquals(0, counts.unknownIgnored)
        assertTrue(Settings.decode("broken").isEmpty())
        assertTrue(Settings.decode("[{}]").isEmpty())
    }
}
