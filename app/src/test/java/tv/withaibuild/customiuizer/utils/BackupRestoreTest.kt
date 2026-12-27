package tv.withaibuild.customiuizer.utils

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.ObjectOutputStream
import java.nio.file.Files
import java.nio.file.StandardOpenOption
import java.util.HashMap
import java.util.HashSet
import java.util.LinkedHashMap
import java.util.LinkedHashSet
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class BackupRestoreTest {

    private val retiredHyperOsOneEntries = linkedMapOf<String, Any?>(
        "pref_key_system_betterpopups_nohide" to true,
        "pref_key_system_betterpopups_delay" to 12,
        "pref_key_system_minimalnotifview" to true,
        "pref_key_launcher_nozoomanim" to true,
        "pref_key_system_shortcut_app" to "com.retired|com.retired.MainActivity",
        "pref_key_system_shortcut_app_user" to 10,
        "pref_key_system_hidestatusbar_whenscreenrecord" to true,
        "pref_key_system_cc_tile_enabled_color_usemonet" to true,
        "pref_key_system_statusbar_icons_atleft_onkeyguard" to true,
        "pref_key_various_memorystats" to true,
        "pref_key_various_appusagestats" to true,
        "pref_key_various_aospnotiflog" to true,
    )

    private val retainedHyperOsOneEntries = linkedMapOf<String, Any?>(
        "pref_key_system_cc_tile_enabled_color" to true,
        "pref_key_system_cc_tile_enabled_color_custom" to 0xFF245678.toInt(),
        "pref_key_system_cc_tile_enabled_iconcolor_custom" to 0xFFEDCBA9.toInt(),
        "pref_key_system_clock_app" to "com.clock|com.clock.AlarmActivity",
        "pref_key_system_clock_app_user" to 10,
        "pref_key_system_calendar_app" to "com.calendar|com.calendar.MainActivity",
        "pref_key_system_calendar_app_user" to 0,
        "pref_key_system_statusbar_duo" to true,
        "pref_key_system_statusbar_duo_percent" to true,
        "pref_key_system_statusbar_duo_chargingbolt" to false,
        "pref_key_system_statusbar_duo_horizontalpadding" to 3,
    )

    @Test
    fun generateBackupFilenameHasCorrectPrefixAndTimestamp() {
        val filename = BackupRestore.generateBackupFilename()
        assertTrue("Filename should start with r14bak_", filename.startsWith("r14bak_"))
        assertEquals("r14bak_".length + 10, filename.length)
        val timestamp = filename.substring("r14bak_".length)
        assertTrue("Timestamp should be 10 digits", timestamp.matches(Regex("\\d{10}")))
    }

    @Test
    fun capturePreRestoreSnapshotDefensiveCopiesStringSet() {
        val prefs = FakeSharedPreferences()
        val original = HashSet<String>().apply { add("a") }
        prefs.put("key1", original)

        val snapshot = BackupRestore.capturePreRestoreSnapshot(prefs)
        assertEquals("Capture one consistent preference snapshot", 1, prefs.getAllCount)
        @Suppress("UNCHECKED_CAST")
        val copied = snapshot["key1"] as HashSet<String>

        assertEquals(original, copied)
        copied.add("b")

        @Suppress("UNCHECKED_CAST")
        val live = prefs.getStringSet("key1", emptySet()) as Set<String>
        assertFalse(live.contains("b"))
    }

    @Test
    fun validateAndNormalizeEntriesSkipsTombstones() {
        val map = LinkedHashMap<Any?, Any?>()
        map["pref_key_system_notif_disable_strong_toast_always"] = true
        map["pref_key_system_notif_strong_toast_width"] = 100
        map["pref_key_miuizer_launchericon"] = true

        val (normalized, counts) = BackupRestore.validateAndNormalizeEntries(map)

        assertFalse(normalized.containsKey("pref_key_system_notif_disable_strong_toast_always"))
        assertFalse(normalized.containsKey("pref_key_system_notif_strong_toast_width"))
        assertEquals(true, normalized["pref_key_miuizer_launchericon"])
        assertEquals(2, counts.deprecatedIgnored)
        assertEquals(0, counts.unknownIgnored)
        assertEquals(1, counts.restored)
    }

    @Test
    fun validateAndNormalizeEntriesMigratesLegacyStrongToastDisable() {
        val map = LinkedHashMap<Any?, Any?>()
        map["pref_key_system_notif_disable_strong_toast"] = true
        map["pref_key_miuizer_locale"] = "en"

        val (normalized, counts) = BackupRestore.validateAndNormalizeEntries(map)

        assertFalse(normalized.containsKey("pref_key_system_notif_disable_strong_toast"))
        assertEquals("2", normalized["pref_key_system_strong_toast_mode"])
        assertEquals("en", normalized["pref_key_miuizer_locale"])
        assertEquals(1, counts.migrated)
        assertEquals(2, counts.restored)
        assertEquals(0, counts.unknownIgnored)
        assertEquals(0, counts.invalidSkipped)
    }

    @Test
    fun validateAndNormalizeEntriesIgnoresUnknownKeys() {
        val map = LinkedHashMap<Any?, Any?>()
        map["pref_key_removed_old_feature"] = true
        map["pref_key_miuizer_launchericon"] = false

        val (normalized, counts) = BackupRestore.validateAndNormalizeEntries(map)

        assertFalse(normalized.containsKey("pref_key_removed_old_feature"))
        assertEquals(false, normalized["pref_key_miuizer_launchericon"])
        assertEquals(1, counts.unknownIgnored)
        assertEquals(0, counts.invalidSkipped)
        assertEquals(1, counts.restored)
    }

    @Test
    fun validateAndNormalizeEntriesSkipsNonStringKey() {
        val map = LinkedHashMap<Any?, Any?>()
        map[123] = "value"
        map["pref_key_miuizer_launchericon"] = true

        val (normalized, counts) = BackupRestore.validateAndNormalizeEntries(map)

        assertEquals(1, counts.invalidSkipped)
        assertEquals(1, counts.restored)
        assertTrue(normalized.containsKey("pref_key_miuizer_launchericon"))
    }

    @Test
    fun validateAndNormalizeEntriesSkipsUnsupportedValue() {
        val map = LinkedHashMap<Any?, Any?>()
        map["pref_key_double"] = 1.5
        map["pref_key_miuizer_launchericon"] = 42

        val (normalized, counts) = BackupRestore.validateAndNormalizeEntries(map)

        assertEquals(1, counts.invalidSkipped)
        assertEquals(1, counts.restored)
        assertEquals(42, normalized["pref_key_miuizer_launchericon"])
    }

    @Test
    fun validateAndNormalizeEntriesSkipsMalformedStringSet() {
        val map = LinkedHashMap<Any?, Any?>()
        map["pref_key_system_blocktoasts_apps"] = LinkedHashSet<Any?>().apply { add("com.example"); add(123) }
        map["pref_key_miuizer_locale"] = "keep"

        val (normalized, counts) = BackupRestore.validateAndNormalizeEntries(map)

        assertEquals(1, counts.invalidSkipped)
        assertEquals(1, counts.restored)
        assertNull(normalized["pref_key_system_blocktoasts_apps"])
        assertEquals("keep", normalized["pref_key_miuizer_locale"])
    }

    @Test
    fun performRestoreReplacesOldSettingsWithValidBackup() {
        val map = HashMap<String, Any?>()
        map["pref_key_miuizer_launchericon"] = false
        map["pref_key_miuizer_locale"] = "en"
        val input = ByteArrayInputStream(BackupFormatV2.encode(map))

        val prefs = FakeSharedPreferences().apply {
            put("pref_key_removed_old_feature", "value")
        }

        val result = BackupRestore.performRestore(
            input,
            prefs,
            installedPackages = emptySet(),
            launcherReconciler = { true },
        )

        assertEquals(BackupRestore.Status.SUCCESS, result.status)
        assertTrue(result.commitSucceeded)
        assertTrue(result.deviceReconciled)
        assertEquals(2, result.restored)
        assertFalse(prefs.getBoolean("pref_key_miuizer_launchericon", true))
        assertEquals("en", prefs.getString("pref_key_miuizer_locale", null))
        assertEquals("", prefs.getString(AppLocaleController.APPLIED_LOCALE_PREF_KEY, null))
        assertNull(prefs.getString("pref_key_removed_old_feature", null))
    }

    @Test fun musicReturnBackupKeepsItsExplicitAppSetAndOffSwitch() {
        val input = ByteArrayInputStream(BackupFormatV2.encode(hashMapOf<String, Any?>(
            "pref_key_system_island_media_return" to false,
            "pref_key_system_island_media_apps" to hashSetOf("chosen.music"))))
        val prefs = FakeSharedPreferences()
        assertTrue(BackupRestore.performRestore(input, prefs, emptySet(), { true }).commitSucceeded)
        assertFalse(prefs.getBoolean("pref_key_system_island_media_return", true))
        assertEquals(setOf("chosen.music"), prefs.getStringSet("pref_key_system_island_media_apps", emptySet()))
    }

    @Test fun numericModeImportsAndStartupAreCanonicalBeforeTheStringPreferenceIsRead() {
        val input = ByteArrayInputStream(BackupFormatV2.encode(hashMapOf<String, Any?>(
            "pref_key_system_island_waveform_mode" to 2, "pref_key_system_island_waveform" to false)))
        val prefs = FakeSharedPreferences()
        assertTrue(BackupRestore.performRestore(input, prefs, emptySet(), { true }).commitSucceeded)
        assertEquals("2", prefs.getString(IslandPreferenceDefaults.waveformModeKey, null))
        assertFalse(prefs.getBoolean("pref_key_system_island_waveform", true))
        prefs.put(IslandPreferenceDefaults.waveformModeKey, 0)
        IslandPreferenceDefaults.initialize(prefs)
        assertEquals("0", prefs.getString(IslandPreferenceDefaults.waveformModeKey, null))
    }

    @Test fun restoringOldIslandBackupsMigratesBeforeTheSettingsActivityCanPersistDefaults() {
        for (mode in listOf("3", "4")) {
            val input = ByteArrayInputStream(BackupFormatV2.encode(hashMapOf<String, Any?>(
                "pref_key_system_strong_toast_mode" to mode, "pref_key_system_island_waveform" to false)))
            val prefs = FakeSharedPreferences()
            val result = BackupRestore.performRestore(input, prefs, emptySet(), { true })
            assertTrue(result.commitSucceeded)
            assertTrue(IslandPreferenceDefaults.feedbackKeys.all { prefs.getBoolean(it, false) })
            assertEquals("0", prefs.getString(IslandPreferenceDefaults.waveformModeKey, null))
            assertFalse(prefs.getBoolean("pref_key_system_island_waveform", true))
        }
    }

    @Test
    fun performRestorePrimaryCommitFalseAndRollbackTrueUpdatesAndRestoresVisibleState() {
        val map = HashMap<String, Any?>()
        map["pref_key_system_strong_toast_mode"] = "2"
        val input = ByteArrayInputStream(BackupFormatV2.encode(map))

        val prefs = FakeSharedPreferences().apply {
            put("pref_key_miuizer_locale", "original")
            put(AppLocaleController.APPLIED_LOCALE_PREF_KEY, "original-marker")
            commitSequence = listOf(false, true).iterator()
        }

        val result = BackupRestore.performRestore(
            input,
            prefs,
            installedPackages = emptySet(),
            launcherReconciler = { true },
        )

        assertEquals(BackupRestore.Status.FAILURE, result.status)
        assertFalse(result.commitSucceeded)
        assertTrue(result.rollbackAttempted)
        assertTrue(result.rollbackSucceeded)

        // Primary commit applies to in-memory map even though durability result is false.
        val primaryState = prefs.commitSnapshot(0)
        assertNull(primaryState["pref_key_miuizer_locale"])
        assertEquals("2", primaryState["pref_key_system_strong_toast_mode"])
        assertEquals("", primaryState[AppLocaleController.APPLIED_LOCALE_PREF_KEY])

        // Rollback restores original snapshot.
        val rollbackState = prefs.commitSnapshot(1)
        assertEquals("original", rollbackState["pref_key_miuizer_locale"])
        assertNull(rollbackState["pref_key_system_strong_toast_mode"])
        assertEquals("original-marker", rollbackState[AppLocaleController.APPLIED_LOCALE_PREF_KEY])

        // Final live state is original.
        assertEquals("original", prefs.getString("pref_key_miuizer_locale", null))
        assertNull(prefs.getString("pref_key_system_strong_toast_mode", null))
        assertEquals("original-marker", prefs.getString(AppLocaleController.APPLIED_LOCALE_PREF_KEY, null))
    }

    @Test
    fun performRestorePrimaryCommitFalseAndRollbackFalseRestoresOriginalReconcileMarker() {
        val map = HashMap<String, Any?>()
        map["pref_key_system_strong_toast_mode"] = "2"
        val input = ByteArrayInputStream(BackupFormatV2.encode(map))

        val prefs = FakeSharedPreferences().apply {
            put("pref_key_miuizer_locale", "original")
            put(AppLocaleController.APPLIED_LOCALE_PREF_KEY, "original-marker")
            commitSequence = listOf(false, false).iterator()
        }

        val result = BackupRestore.performRestore(
            input,
            prefs,
            installedPackages = emptySet(),
            launcherReconciler = { true },
        )

        assertEquals(BackupRestore.Status.FAILURE, result.status)
        assertFalse(result.commitSucceeded)
        assertTrue(result.rollbackAttempted)
        assertFalse(result.rollbackSucceeded)

        // Both commits applied to in-memory map; rollback attempted even if durability result false.
        assertEquals("original", prefs.getString("pref_key_miuizer_locale", null))
        assertNull(prefs.getString("pref_key_system_strong_toast_mode", null))
        assertEquals("original-marker", prefs.getString(AppLocaleController.APPLIED_LOCALE_PREF_KEY, null))
    }

    @Test
    fun performRestoreDoesNotReconcileWhenCommitFails() {
        val map = HashMap<String, Any?>()
        map["pref_key_system_strong_toast_mode"] = "2"
        val input = ByteArrayInputStream(BackupFormatV2.encode(map))

        val prefs = FakeSharedPreferences().apply {
            put("pref_key_miuizer_locale", "value")
            commitSequence = listOf(false, true).iterator()
        }

        var reconcileCalled = false
        BackupRestore.performRestore(
            input,
            prefs,
            installedPackages = emptySet(),
            launcherReconciler = {
                reconcileCalled = true
                true
            },
        )

        assertFalse(reconcileCalled)
    }

    @Test
    fun performRestoreReturnsPartialFailureWhenReconcileFails() {
        val map = HashMap<String, Any?>()
        map["pref_key_miuizer_launchericon"] = true
        val input = ByteArrayInputStream(BackupFormatV2.encode(map))

        val prefs = FakeSharedPreferences()

        val result = BackupRestore.performRestore(
            input,
            prefs,
            installedPackages = emptySet(),
            launcherReconciler = { false },
        )

        assertEquals(BackupRestore.Status.PARTIAL_FAILURE, result.status)
        assertTrue(result.commitSucceeded)
        assertFalse(result.deviceReconciled)
    }

    @Test
    fun performRestorePrimaryCommitFalseRestoresOriginalReconcileMarker() {
        val map = HashMap<String, Any?>()
        map["pref_key_miuizer_locale"] = "en"
        val input = ByteArrayInputStream(BackupFormatV2.encode(map))

        val prefs = FakeSharedPreferences().apply {
            put("pref_key_miuizer_locale", "zh-CN")
            put(AppLocaleController.APPLIED_LOCALE_PREF_KEY, "zh-CN")
            commitSequence = listOf(false, true).iterator()
        }

        val result = BackupRestore.performRestore(
            input,
            prefs,
            installedPackages = emptySet(),
            launcherReconciler = { true },
        )

        assertEquals(BackupRestore.Status.FAILURE, result.status)
        assertFalse(result.commitSucceeded)
        assertTrue(result.rollbackAttempted)
        assertTrue(result.rollbackSucceeded)
        assertEquals(1, result.restored)

        // Primary commit in-memory state contains the local reconcile marker.
        val primaryState = prefs.commitSnapshot(0)
        assertEquals("en", primaryState["pref_key_miuizer_locale"])
        assertEquals("", primaryState[AppLocaleController.APPLIED_LOCALE_PREF_KEY])

        // Rollback restores the original snapshot, including its original marker.
        val rollbackState = prefs.commitSnapshot(1)
        assertEquals("zh-CN", rollbackState["pref_key_miuizer_locale"])
        assertEquals("zh-CN", rollbackState[AppLocaleController.APPLIED_LOCALE_PREF_KEY])

        // Final live state is the original snapshot.
        assertEquals("zh-CN", prefs.getString("pref_key_miuizer_locale", null))
        assertEquals("zh-CN", prefs.getString(AppLocaleController.APPLIED_LOCALE_PREF_KEY, null))
    }

    @Test
    fun performRestoreReconcilesBothLocaleAndLauncherWhenBothSucceed() {
        val map = HashMap<String, Any?>()
        map["pref_key_miuizer_locale"] = "en"
        map["pref_key_miuizer_launchericon"] = true
        val input = ByteArrayInputStream(BackupFormatV2.encode(map))

        val prefs = FakeSharedPreferences()

        var launcherCalled = false
        val result = BackupRestore.performRestore(
            input,
            prefs,
            installedPackages = emptySet(),
            launcherReconciler = { enabled ->
                launcherCalled = true
                assertEquals(true, enabled)
                true
            },
        )

        assertEquals(BackupRestore.Status.SUCCESS, result.status)
        assertTrue(result.commitSucceeded)
        assertTrue(result.deviceReconciled)
        assertTrue(launcherCalled)
        assertEquals(2, result.restored)
        assertEquals("", prefs.getString(AppLocaleController.APPLIED_LOCALE_PREF_KEY, null))
    }

    @Test
    fun performRestorePrimaryCommitSnapshotContainsReconcileMarker() {
        val map = HashMap<String, Any?>()
        map["pref_key_miuizer_locale"] = "en"
        val input = ByteArrayInputStream(BackupFormatV2.encode(map))

        val prefs = FakeSharedPreferences()

        val result = BackupRestore.performRestore(
            input,
            prefs,
            installedPackages = emptySet(),
            launcherReconciler = { true },
        )

        assertEquals(BackupRestore.Status.SUCCESS, result.status)
        assertTrue(result.commitSucceeded)
        assertEquals(1, result.restored)
        assertEquals(1, prefs.commitSnapshotCount())
        assertEquals("en", prefs.commitSnapshot(0)["pref_key_miuizer_locale"])
        assertEquals("", prefs.commitSnapshot(0)[AppLocaleController.APPLIED_LOCALE_PREF_KEY])
        assertEquals("en", prefs.getString("pref_key_miuizer_locale", null))
        assertEquals("", prefs.getString(AppLocaleController.APPLIED_LOCALE_PREF_KEY, null))
    }

    @Test
    fun performRestoreAutoLocaleAfterExplicitLocalLeavesReconcileMarker() {
        val map = HashMap<String, Any?>()
        map["pref_key_miuizer_locale"] = "auto"
        val input = ByteArrayInputStream(BackupFormatV2.encode(map))

        val prefs = FakeSharedPreferences().apply {
            put("pref_key_miuizer_locale", "en")
            put(AppLocaleController.APPLIED_LOCALE_PREF_KEY, "en")
        }

        val result = BackupRestore.performRestore(
            input,
            prefs,
            installedPackages = emptySet(),
            launcherReconciler = { true },
        )

        assertEquals(BackupRestore.Status.SUCCESS, result.status)
        assertTrue(result.commitSucceeded)
        assertEquals(1, result.restored)
        assertEquals("auto", prefs.getString("pref_key_miuizer_locale", null))
        assertEquals("", prefs.getString(AppLocaleController.APPLIED_LOCALE_PREF_KEY, null))
    }

    @Test
    fun performRestoreDoesNotCallApplyForLocaleMarker() {
        val map = HashMap<String, Any?>()
        map["pref_key_miuizer_locale"] = "en"
        val input = ByteArrayInputStream(BackupFormatV2.encode(map))

        val prefs = FakeSharedPreferences().apply {
            // If the restore path uses apply() for the marker, this will throw.
            applyShouldThrow = true
        }

        val result = BackupRestore.performRestore(
            input,
            prefs,
            installedPackages = emptySet(),
            launcherReconciler = { true },
        )

        assertEquals(BackupRestore.Status.SUCCESS, result.status)
        assertTrue(result.commitSucceeded)
        assertEquals(1, prefs.commitSnapshotCount())
        assertEquals("", prefs.getString(AppLocaleController.APPLIED_LOCALE_PREF_KEY, null))
    }

    @Test
    fun performRestoreRejectsTruncatedInput() {
        val map = HashMap<String, Any?>()
        map["pref_key_enabled"] = true
        val full = BackupFormatV2.encode(map)
        val truncated = full.copyOfRange(0, full.size / 2)
        val input = ByteArrayInputStream(truncated)

        val prefs = FakeSharedPreferences()
        val result = BackupRestore.performRestore(
            input,
            prefs,
            installedPackages = emptySet(),
            launcherReconciler = { true },
        )

        assertEquals(BackupRestore.Status.FAILURE, result.status)
        assertFalse(result.commitSucceeded)
    }

    @Test
    fun performRestoreRejectsOversizedInput() {
        val huge = ByteArray(BackupFormatV2.MAX_FILE_SIZE.toInt() + 1)
        val input = ByteArrayInputStream(huge)

        val prefs = FakeSharedPreferences()
        val result = BackupRestore.performRestore(
            input,
            prefs,
            installedPackages = emptySet(),
            launcherReconciler = { true },
        )

        assertEquals(BackupRestore.Status.FAILURE, result.status)
        assertFalse(result.commitSucceeded)
    }

    @Test
    fun performRestoreSanitizesAppSelectionsAndReportsRestoredCount() {
        val map = HashMap<String, Any?>()
        map["pref_key_system_clock_app"] = "com.missing|com.missing.Clock"
        map["pref_key_system_clock_app_user"] = "123"
        map["pref_key_system_blocktoasts_apps"] = HashSet<String>().apply {
            add("com.present")
            add("com.missing")
        }
        map["pref_key_miuizer_locale"] = "keep"
        val input = ByteArrayInputStream(BackupFormatV2.encode(map))

        val prefs = FakeSharedPreferences()

        val result = BackupRestore.performRestore(
            input,
            prefs,
            installedPackages = setOf("com.present"),
            launcherReconciler = { true },
        )

        assertEquals(BackupRestore.Status.SUCCESS, result.status)
        assertEquals(2, result.appSelectionsSanitized)
        // Only pref_key_system_blocktoasts_apps and pref_key_miuizer_locale survive.
        assertEquals(2, result.restored)
        assertEquals("keep", prefs.getString("pref_key_miuizer_locale", null))
        assertNull(prefs.getString("pref_key_system_clock_app", null))
        assertNull(prefs.getString("pref_key_system_clock_app_user", null))
        @Suppress("UNCHECKED_CAST")
        val set = prefs.getStringSet("pref_key_system_blocktoasts_apps", emptySet()) as Set<String>
        assertEquals(setOf("com.present"), set)
    }

    @Test
    fun performRestoreIgnoresDeviceDerivedKeys() {
        val map = HashMap<String, Any?>()
        map["pref_key_miuizer_locale"] = "en"
        map["pref_key_miuizer_locale_applied"] = "zh"
        map["pref_key_miuizer_synced_from_lsposed"] = true
        val input = ByteArrayInputStream(BackupFormatV2.encode(map))

        val prefs = FakeSharedPreferences()

        val result = BackupRestore.performRestore(
            input,
            prefs,
            installedPackages = emptySet(),
            launcherReconciler = { true },
        )

        assertEquals(BackupRestore.Status.SUCCESS, result.status)
        assertEquals(2, result.deprecatedIgnored)
        assertEquals(1, result.restored)
        assertEquals("en", prefs.getString("pref_key_miuizer_locale", null))
        // Source marker ignored; stageReconcileMarker writes the local reconcile marker.
        assertEquals("", prefs.getString(AppLocaleController.APPLIED_LOCALE_PREF_KEY, null))
        assertNull(prefs.getString("pref_key_miuizer_synced_from_lsposed", null))
    }

    @Test
    fun putSupportedPreferenceEntriesWritesAllSupportedTypes() {
        val prefs = FakeSharedPreferences()
        val editor = prefs.edit()
        val entries = LinkedHashMap<String, Any?>()
        entries["bool"] = true
        entries["int"] = 1
        entries["long"] = 2L
        entries["float"] = 1.5f
        entries["string"] = "value"
        entries["set"] = LinkedHashSet<String>().apply { add("a") }

        BackupRestore.putSupportedPreferenceEntries(editor, entries)
        assertTrue((editor as FakeSharedPreferences.FakeEditor).commit())

        assertTrue(prefs.getBoolean("bool", false))
        assertEquals(1, prefs.getInt("int", 0))
        assertEquals(2L, prefs.getLong("long", 0L))
        assertEquals(1.5f, prefs.getFloat("float", 0f), 0.001f)
        assertEquals("value", prefs.getString("string", null))
        @Suppress("UNCHECKED_CAST")
        assertEquals(setOf("a"), prefs.getStringSet("set", emptySet()) as Set<String>)
    }

    @Test
    fun performRestoreDetectsV2AndSucceeds() {
        val entries = linkedMapOf(
            "pref_key_miuizer_launchericon" to false,
        )
        val input = ByteArrayInputStream(BackupFormatV2.encode(entries))

        val prefs = FakeSharedPreferences()
        val result = BackupRestore.performRestore(
            input,
            prefs,
            installedPackages = emptySet(),
            launcherReconciler = { true },
        )

        assertEquals(BackupRestore.Status.SUCCESS, result.status)
        assertTrue(result.commitSucceeded)
        assertEquals(1, result.restored)
        assertFalse(prefs.getBoolean("pref_key_miuizer_launchericon", true))
    }

    @Test
    fun rejectsJavaSerializationBeforeOpeningTheEditor() {
        val bytes = ByteArrayOutputStream()
        ObjectOutputStream(bytes).use { it.writeObject(hashMapOf("pref_key_miuizer_launchericon" to false)) }
        val prefs = FakeSharedPreferences().apply { editShouldThrow = true }
        val result = BackupRestore.performRestore(bytes.toByteArray().inputStream(), prefs, emptySet())
        assertEquals(BackupRestore.Status.FAILURE, result.status)
        assertFalse(result.commitSucceeded)
        assertEquals(0, prefs.getAllCount)
    }

    @Test
    fun performRestoreRejectsUnrecognizedFormat() {
        val input = ByteArrayInputStream(byteArrayOf(0x01, 0x02, 0x03, 0x04, 0x05, 0x06))

        val prefs = FakeSharedPreferences()
        val result = BackupRestore.performRestore(
            input,
            prefs,
            installedPackages = emptySet(),
            launcherReconciler = { true },
        )

        assertEquals(BackupRestore.Status.FAILURE, result.status)
        assertFalse(result.commitSucceeded)
    }

    @Test
    fun performBackupWritesV2AndFiltersDroppedAndNonExportable() {
        val prefs = FakeSharedPreferences().apply {
            put("pref_key_miuizer_launchericon", true)
            put("pref_key_miuizer_locale", "en")
            put("pref_key_system_notif_disable_strong_toast", true)
            put("pref_key_removed_old_feature", true)
            put("pref_key_miuizer_locale_applied", "zh")
        }

        val output = ByteArrayOutputStream()
        val success = BackupRestore.performBackup(prefs) { output }

        assertTrue(success)

        val decoded = BackupFormatV2.decode(output.toByteArray())
        assertTrue(decoded.containsKey("pref_key_miuizer_launchericon"))
        assertTrue(decoded.containsKey("pref_key_miuizer_locale"))
        assertEquals("2", decoded["pref_key_system_strong_toast_mode"])
        assertFalse(decoded.containsKey("pref_key_system_notif_disable_strong_toast"))
        assertFalse(decoded.containsKey("pref_key_removed_old_feature"))
        assertFalse(decoded.containsKey("pref_key_miuizer_locale_applied"))
    }

    @Test
    fun filterBackupEntriesKeepsCurrentMigrationTargetAndOwnsStringSets() {
        val selected = LinkedHashSet(listOf("com.a", "com.b"))
        val prefs = FakeSharedPreferences().apply {
            put("pref_key_system_nooverscroll_apps", selected)
            put("pref_key_system_strong_toast_mode", "3")
            put("pref_key_system_notif_disable_strong_toast", true)
            put("pref_key_removed_old_feature", true)
            put("pref_key_miuizer_locale_applied", "zh-TW")
        }

        val entries = BackupRestore.filterBackupEntries(prefs)
        assertEquals(
            setOf("pref_key_system_nooverscroll_apps", "pref_key_system_strong_toast_mode"),
            entries.keys,
        )
        assertEquals("3", entries["pref_key_system_strong_toast_mode"])
        assertTrue(prefs.getBoolean("pref_key_system_notif_disable_strong_toast", false))
        assertTrue(prefs.getBoolean("pref_key_removed_old_feature", false))
        assertEquals("zh-TW", prefs.getString("pref_key_miuizer_locale_applied", null))

        @Suppress("UNCHECKED_CAST")
        val exportedSelection = entries["pref_key_system_nooverscroll_apps"] as MutableSet<String>
        assertEquals(selected, exportedSelection)
        exportedSelection.remove("com.a")
        assertEquals(setOf("com.a", "com.b"), selected)
        selected.add("com.c")
        assertEquals(setOf("com.b"), exportedSelection)
    }

    @Test
    fun performBackupFailsOnUnsupportedValueType() {
        val prefs = FakeSharedPreferences().apply {
            put("pref_key_miuizer_launchericon", 1.5)
        }
        try {
            BackupRestore.performBackup(prefs) { error("Invalid settings must not open the document") }
            fail("Expected BackupFormatV2.BackupFormatException")
        } catch (e: BackupFormatV2.BackupFormatException) {
            assertTrue(e.message?.contains("Unsupported") == true)
        }
    }

    @Test
    fun shorterBackupReplacesTheWholeDocumentAndRestoresImmediately() {
        val file = Files.createTempFile("backup-overwrite", ".bin")
        val prefs = FakeSharedPreferences().apply {
            put("pref_key_miuizer_launchericon", true)
            put("pref_key_miuizer_locale", "en")
        }
        try {
            fun save() = BackupRestore.performBackup(prefs) { mode ->
                // Model a document provider that truncates only when explicitly requested.
                Files.newOutputStream(file, if (mode == "wt") StandardOpenOption.TRUNCATE_EXISTING else StandardOpenOption.WRITE)
            }
            assertTrue(save())
            val previousSize = Files.size(file)
            prefs.edit().remove("pref_key_miuizer_locale").commit()
            assertTrue(save())
            assertTrue(Files.size(file) < previousSize)
            val restored = FakeSharedPreferences()
            assertTrue(BackupRestore.performRestore(Files.newInputStream(file), restored, emptySet()).isSuccess)
            assertTrue(restored.getBoolean("pref_key_miuizer_launchericon", false))
            assertFalse(restored.contains("pref_key_miuizer_locale"))
        } finally {
            Files.deleteIfExists(file)
        }
    }

    @Test
    fun performRestoreV2IgnoresDroppedAndDeviceDerivedKeys() {
        val entries = linkedMapOf(
            "pref_key_miuizer_launchericon" to true,
            "pref_key_system_notif_strong_toast_width" to 100,
            "pref_key_removed_old_feature" to true,
            "pref_key_miuizer_locale" to "en",
            "pref_key_miuizer_locale_applied" to "zh",
        )
        val input = ByteArrayInputStream(BackupFormatV2.encode(entries))

        val prefs = FakeSharedPreferences()
        val result = BackupRestore.performRestore(
            input,
            prefs,
            installedPackages = emptySet(),
            launcherReconciler = { true },
        )

        assertEquals(BackupRestore.Status.SUCCESS, result.status)
        assertEquals(2, result.deprecatedIgnored)
        assertEquals(1, result.unknownIgnored)
        assertEquals(0, result.invalidSkipped)
        assertEquals(2, result.restored)
        assertTrue(prefs.getBoolean("pref_key_miuizer_launchericon", false))
        assertEquals("en", prefs.getString("pref_key_miuizer_locale", null))
        assertNull(prefs.getString("pref_key_system_notif_strong_toast_width", null))
        assertNull(prefs.getString("pref_key_removed_old_feature", null))
        // Device-derived marker gets local reconcile marker, not source value.
        assertEquals("", prefs.getString(AppLocaleController.APPLIED_LOCALE_PREF_KEY, null))
    }

    @Test
    fun catalogKnownPreferenceRoundTripsWithoutBackupWhitelist() {
        assertTrue(
            "launchericon must come from the generated catalog, not BackupRestore.DROPPED_KEYS",
            "pref_key_miuizer_launchericon" !in BackupRestore.DROPPED_KEYS,
        )
        val prefs = FakeSharedPreferences().apply {
            put("pref_key_miuizer_launchericon", true)
        }
        val output = ByteArrayOutputStream()
        assertTrue(BackupRestore.performBackup(prefs) { output })

        val restored = FakeSharedPreferences()
        val result = BackupRestore.performRestore(
            ByteArrayInputStream(output.toByteArray()),
            restored,
            installedPackages = emptySet(),
            launcherReconciler = { true },
        )
        assertEquals(BackupRestore.Status.SUCCESS, result.status)
        assertEquals(0, result.unknownIgnored)
        assertTrue(restored.getBoolean("pref_key_miuizer_launchericon", false))
    }

    @Test
    fun backupOmitsOrphanKeysWhileKeepingCurrentKeys() {
        val prefs = FakeSharedPreferences().apply {
            put("pref_key_miuizer_locale", "en")
            put("pref_key_removed_old_feature", true)
        }
        val output = ByteArrayOutputStream()
        assertTrue(BackupRestore.performBackup(prefs) { output })
        val decoded = BackupFormatV2.decode(output.toByteArray())
        assertEquals("en", decoded["pref_key_miuizer_locale"])
        assertFalse(decoded.containsKey("pref_key_removed_old_feature"))
    }

    @Test
    fun restoreIgnoresUnknownKeysWithoutTreatingThemAsCorruption() {
        val entries = linkedMapOf(
            "pref_key_miuizer_launchericon" to true,
            "pref_key_removed_old_feature" to true,
        )
        val result = BackupRestore.performRestore(
            ByteArrayInputStream(BackupFormatV2.encode(entries)),
            FakeSharedPreferences(),
            installedPackages = emptySet(),
            launcherReconciler = { true },
        )
        assertEquals(BackupRestore.Status.SUCCESS, result.status)
        assertEquals(1, result.unknownIgnored)
        assertEquals(0, result.invalidSkipped)
        assertEquals(1, result.restored)
        assertTrue(result.commitSucceeded)
    }

    @Test
    fun restoreMigratesLegacyStrongToastDisableAndDropsOldKey() {
        val entries = linkedMapOf(
            "pref_key_system_notif_disable_strong_toast" to true,
            "pref_key_miuizer_locale" to "en",
        )
        val prefs = FakeSharedPreferences()
        val result = BackupRestore.performRestore(
            ByteArrayInputStream(BackupFormatV2.encode(entries)),
            prefs,
            installedPackages = emptySet(),
            launcherReconciler = { true },
        )
        assertEquals(BackupRestore.Status.SUCCESS, result.status)
        assertEquals(1, result.migrated)
        assertEquals("2", prefs.getString("pref_key_system_strong_toast_mode", null))
        assertNull(prefs.getString("pref_key_system_notif_disable_strong_toast", null))
        assertEquals("en", prefs.getString("pref_key_miuizer_locale", null))
    }

    @Test
    fun restoreKeepsDynamicFamilyAndOnlyLocalMaintenanceState() {
        val uuid = "0123456789abcdef0123456789abcdef"
        val entries = linkedMapOf<String, Any?>(
            "pref_key_launcher_renameapps_list:com.foo|com.foo.Bar|0" to "Renamed",
            "pref_key_system_cleanopenwith_apps_com.foo_bar|0" to 7,
            "pref_key_system_lockscreenshortcuts_right_${uuid}_action" to 8,
            "pref_key_system_clock_app_user" to 10,
            "pref_key_system_betterpopups_allowfloat_apps_black" to HashSet(setOf("com.present")),
            "pref_key_system_vibration_amp_period_startstart_hour" to 22,
            "internal_updater_service_names" to "foreign",
            "internal_updater_service_states" to "2",
            "pref_key_various_disable_update_services" to false,
            "various_disable_miui_daemon" to true,
            "pref_key_various_disable_xiaomi_analytics_states" to "3",
            "pref_key_qs_autorotate_state" to 1,
        )
        val prefs = FakeSharedPreferences().apply {
            put("internal_updater_service_names", "svc.one")
            put("internal_updater_service_states", "0")
            put("pref_key_various_disable_update_services", true)
        }
        assertTrue(BackupRestore.filterBackupEntries(prefs).isEmpty())
        val result = BackupRestore.performRestore(
            ByteArrayInputStream(BackupFormatV2.encode(entries)),
            prefs,
            installedPackages = setOf("com.present"),
            launcherReconciler = { true },
        )
        assertEquals(BackupRestore.Status.SUCCESS, result.status)
        assertEquals(0, result.unknownIgnored)
        assertEquals("Renamed", prefs.getString("pref_key_launcher_renameapps_list:com.foo|com.foo.Bar|0", null))
        assertEquals(7, prefs.getInt("pref_key_system_cleanopenwith_apps_com.foo_bar|0", 0))
        assertEquals(8, prefs.getInt("pref_key_system_lockscreenshortcuts_right_${uuid}_action", 0))
        assertEquals(10, prefs.getInt("pref_key_system_clock_app_user", 0))
        @Suppress("UNCHECKED_CAST")
        assertEquals(
            setOf("com.present"),
            prefs.getStringSet("pref_key_system_betterpopups_allowfloat_apps_black", emptySet()) as Set<String>,
        )
        assertEquals(22, prefs.getInt("pref_key_system_vibration_amp_period_startstart_hour", 0))
        assertEquals("svc.one", prefs.getString("internal_updater_service_names", null))
        assertEquals("0", prefs.getString("internal_updater_service_states", null))
        assertTrue(prefs.getBoolean("pref_key_various_disable_update_services", false))
        assertFalse(prefs.contains("various_disable_miui_daemon"))
        assertFalse(prefs.contains("pref_key_various_disable_xiaomi_analytics_states"))
        assertEquals(1, prefs.getInt("pref_key_qs_autorotate_state", 0))
    }

    @Test
    fun localOrphanPruneRemovesStaleKeysOnce() {
        val prefs = FakeSharedPreferences().apply {
            put("pref_key_miuizer_locale", "en")
            put("pref_key_removed_old_feature", true)
            put("pref_key_system_notif_disable_strong_toast", true)
            put("internal_updater_service_names", "svc.one")
            put(AppLocaleController.APPLIED_LOCALE_PREF_KEY, "en")
        }
        assertTrue(CurrentPreferenceContract.pruneOrphanPreferences(prefs))
        assertEquals("en", prefs.getString("pref_key_miuizer_locale", null))
        assertEquals("2", prefs.getString("pref_key_system_strong_toast_mode", null))
        assertNull(prefs.getString("pref_key_removed_old_feature", null))
        assertNull(prefs.getString("pref_key_system_notif_disable_strong_toast", null))
        assertEquals("svc.one", prefs.getString("internal_updater_service_names", null))
        assertEquals("en", prefs.getString(AppLocaleController.APPLIED_LOCALE_PREF_KEY, null))
        assertEquals(
            CurrentPreferenceContract.CONTRACT_REVISION,
            prefs.getInt(CurrentPreferenceContract.CONTRACT_REVISION_KEY, 0),
        )
        assertFalse(CurrentPreferenceContract.pruneOrphanPreferences(prefs))
    }

    @Test
    fun revisionOneUpgradePrunesRetiredPreferencesAndPreservesActiveValues() {
        val prefs = FakeSharedPreferences().apply {
            for ((key, value) in retiredHyperOsOneEntries + retainedHyperOsOneEntries) put(key, value)
            put("pref_key_system_notif_disable_strong_toast", true)
            put(CurrentPreferenceContract.CONTRACT_REVISION_KEY, 1)
        }

        assertTrue(CurrentPreferenceContract.pruneOrphanPreferences(prefs))
        assertEquals(1, prefs.getAllCount)
        assertEquals(1, prefs.commitSnapshotCount())
        val durable = prefs.commitSnapshot(0)
        for (key in retiredHyperOsOneEntries.keys) assertFalse(key, durable.containsKey(key))
        for ((key, value) in retainedHyperOsOneEntries) assertEquals(key, value, durable[key])
        assertFalse(durable.containsKey("pref_key_system_notif_disable_strong_toast"))
        assertEquals("2", durable["pref_key_system_strong_toast_mode"])
        assertEquals(2, durable[CurrentPreferenceContract.CONTRACT_REVISION_KEY])

        assertFalse(CurrentPreferenceContract.pruneOrphanPreferences(prefs))
        assertEquals(1, prefs.getAllCount)
        assertEquals(1, prefs.commitSnapshotCount())
    }

    @Test
    fun revisionTwoSkipsSnapshotAndEditorCreation() {
        val prefs = FakeSharedPreferences().apply {
            put(CurrentPreferenceContract.CONTRACT_REVISION_KEY, 2)
            editShouldThrow = true
        }

        assertFalse(CurrentPreferenceContract.pruneOrphanPreferences(prefs))
        assertEquals(0, prefs.getAllCount)
        assertEquals(0, prefs.commitSnapshotCount())
    }

    @Test fun revisionTwoRetiresOnlyIslandPanelWidthWithoutGeneralCleanup() {
        val prefs = FakeSharedPreferences().apply {
            put(CurrentPreferenceContract.CONTRACT_REVISION_KEY, 2)
            put("pref_key_system_island_expanded_width", 364)
            for (key in listOf("system_island_icons", "system_island_concise", "system_island_controls",
                "system_island_gestures", "system_island_gestures_horizontal", "system_island_gestures_vertical")) {
                put(key, false); put("pref_key_$key", false)
            }
            put("system_island_expanded_width", 600)
            put("pref_key_system_island_width_medium", 260)
            put("unrelated_preserved_value", "unchanged")
        }
        assertTrue(CurrentPreferenceContract.pruneOrphanPreferences(prefs))
        assertFalse(prefs.contains("pref_key_system_island_expanded_width"))
        assertFalse(prefs.contains("system_island_expanded_width"))
        for (key in listOf("system_island_icons", "system_island_concise", "system_island_controls",
            "system_island_gestures", "system_island_gestures_horizontal", "system_island_gestures_vertical")) {
            assertFalse(prefs.contains(key)); assertFalse(prefs.contains("pref_key_$key"))
        }
        assertEquals(260, prefs.getInt("pref_key_system_island_width_medium", 0))
        assertEquals("unchanged", prefs.getString("unrelated_preserved_value", null))
        assertEquals(0, prefs.getAllCount)
        assertFalse(CurrentPreferenceContract.pruneOrphanPreferences(prefs))
        assertEquals(1, prefs.commitSnapshotCount())
    }

    @Test
    fun backupOmitsRetiredPreferencesAndPreservesActiveValues() {
        val prefs = FakeSharedPreferences().apply {
            for ((key, value) in retiredHyperOsOneEntries + retainedHyperOsOneEntries) put(key, value)
            put("pref_key_system_notif_disable_strong_toast", true)
            put(CurrentPreferenceContract.CONTRACT_REVISION_KEY, 1)
        }
        val output = ByteArrayOutputStream()

        assertTrue(BackupRestore.performBackup(prefs) { output })
        val decoded = BackupFormatV2.decode(output.toByteArray())
        for (key in retiredHyperOsOneEntries.keys) assertFalse(key, decoded.containsKey(key))
        for ((key, value) in retainedHyperOsOneEntries) assertEquals(key, value, decoded[key])
        assertFalse(decoded.containsKey(CurrentPreferenceContract.CONTRACT_REVISION_KEY))
        assertFalse(decoded.containsKey("pref_key_system_notif_disable_strong_toast"))
        assertEquals("2", decoded["pref_key_system_strong_toast_mode"])
    }

    @Test
    fun restoringOldV2BackupsCannotReviveRetiredPreferences() {
        val entries = LinkedHashMap(retiredHyperOsOneEntries + retainedHyperOsOneEntries).apply {
            put("pref_key_system_notif_disable_strong_toast", true)
        }
        val backup = BackupFormatV2.encode(entries)
        val prefs = FakeSharedPreferences().apply {
            for ((key, value) in retiredHyperOsOneEntries) put(key, value)
            put(CurrentPreferenceContract.CONTRACT_REVISION_KEY, 1)
        }
        val result = BackupRestore.performRestore(
            ByteArrayInputStream(backup),
            prefs,
            installedPackages = setOf("com.clock", "com.calendar", "com.retired"),
            launcherReconciler = { true },
        )

        assertEquals(BackupRestore.Status.SUCCESS, result.status)
        assertTrue(result.commitConfirmedDurable)
        assertEquals(12, result.deprecatedIgnored)
        assertEquals(0, result.unknownIgnored)
        assertEquals(0, result.invalidSkipped)
        assertEquals(0, result.appSelectionsSanitized)
        assertEquals(1, result.migrated)
        assertEquals(retainedHyperOsOneEntries.size + 1, result.restored)
        assertEquals(1, prefs.commitSnapshotCount())
        val durable = prefs.commitSnapshot(0)
        for (key in retiredHyperOsOneEntries.keys) assertFalse(key, durable.containsKey(key))
        for ((key, value) in retainedHyperOsOneEntries) assertEquals(key, value, durable[key])
        assertFalse(durable.containsKey("pref_key_system_notif_disable_strong_toast"))
        assertEquals("2", durable["pref_key_system_strong_toast_mode"])
        assertEquals(2, durable[CurrentPreferenceContract.CONTRACT_REVISION_KEY])
    }
}
