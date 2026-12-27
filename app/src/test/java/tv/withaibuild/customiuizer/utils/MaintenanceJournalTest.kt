package tv.withaibuild.customiuizer.utils

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.Signature
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import tv.withaibuild.customiuizer.mods.GlobalActions

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MaintenanceJournalTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val profile = "pref_key_various_trim_miui_daemon_network"
    private val first = MaintenanceJournal.Target("com.miui.daemon", "com.miui.daemon.First")
    private val second = MaintenanceJournal.Target("com.miui.daemon", "com.miui.daemon.Second")
    private val backend = object : MaintenanceJournal.Backend {
        var id = "sdk34|user0|certA|version1"
        val states = mutableMapOf(first to 1, second to 0)
        override fun identity(packageName: String) = id
        override fun state(target: MaintenanceJournal.Target): Int = states.getValue(target)
    }
    private lateinit var storage: SharedPreferences
    private lateinit var journal: MaintenanceJournal
    @Before fun setup() {
        storage = context.getSharedPreferences("journal", 0)
        storage.edit().clear().commit()
        journal = MaintenanceJournal(storage, backend)
    }
    private fun intent(states: IntArray = intArrayOf(2, 2)) = Intent(GlobalActions.SET_XIAOMI_COMPONENTS_ACTION)
        .putExtra(GlobalActions.EXTRA_PACKAGE_NAMES, arrayOf(first.packageName, second.packageName))
        .putExtra(GlobalActions.EXTRA_COMPONENT_NAMES, arrayOf(first.component, second.component))
        .putExtra(GlobalActions.EXTRA_COMPONENT_STATES, states)

    @Test fun disabledByDefaultDoesNoWorkAndTheOriginalIsDurableBeforeMutation() {
        assertFalse(journal.contains(profile))
        journal.prepare(profile, intent(), true)
        assertArrayEquals(intArrayOf(1, 0), MaintenanceJournal(storage, backend).snapshot(profile)!!.original)
        assertEquals(mapOf(first to 1, second to 0), backend.states)
    }

    @Test fun restrictionAndRestoreVerifyRealStateAndKeepTheExactOriginals() {
        val attempt = journal.prepare(profile, intent(), true)
        assertFalse(attempt.verify())
        backend.states[first] = 2; backend.states[second] = 2
        assertTrue(attempt.verify()); attempt.finish()
        assertThrows(IllegalArgumentException::class.java) { journal.prepare(profile, intent(), true) }
        val restore = journal.prepare(profile, intent(intArrayOf(1, 0)), false)
        backend.states[first] = 1; backend.states[second] = 0
        assertTrue(restore.verify()); restore.finish()
        assertFalse(journal.contains(profile))
    }

    @Test fun interruptionAndPartialFailureRetainRecoveryWithoutOverwritingTheOriginal() {
        journal.prepare(profile, intent(), true)
        backend.states[first] = 2
        journal = MaintenanceJournal(storage, backend)
        assertThrows(IllegalArgumentException::class.java) { journal.prepare(profile, intent(), true) }
        val restore = journal.prepare(profile, intent(intArrayOf(1, 0)), false)
        assertFalse(restore.verify())
        assertThrows(IllegalStateException::class.java) { restore.recovered() }
        assertArrayEquals(intArrayOf(1, 0), journal.snapshot(profile)!!.original)
    }

    @Test fun completeRollbackClearsOnlyTheUnusedNewRestrictionRecord() {
        journal.prepare(profile, intent(), true).recovered()
        assertFalse(journal.contains(profile))
    }

    @Test fun rollbackPreservesAnExternalChangeEvenWhenOnlyPartOfTheBatchApplied() {
        val request = intent()
        val attempt = journal.prepare(profile, request, true)
        backend.states[first] = 2
        backend.states[second] = 1
        val rollback = requireNotNull(attempt.rollbackIntent(request))
        assertArrayEquals(intArrayOf(1, 1), rollback.getIntArrayExtra(GlobalActions.EXTRA_COMPONENT_STATES))
        backend.states[first] = 1
        attempt.recovered()
        assertFalse(journal.contains(profile))
    }

    @Test fun packageRestoreLeavesAnotherToolsNewRestrictionInPlace() {
        val pkg = "com.miui.daemon"
        val key = "pref_key_various_disable_miui_daemon"
        val daemon = MaintenanceJournal.Target(pkg)
        fun request(state: Int) = Intent(GlobalActions.SET_MIUI_DAEMON_STATE_ACTION)
            .putExtra(GlobalActions.EXTRA_APPLICATION_STATE, state)
        backend.states[daemon] = 0
        journal.prepare(key, request(3), true)
        backend.states[daemon] = 2
        val restore = request(0)
        val attempt = journal.prepare(key, restore, false)
        assertEquals(2, restore.getIntExtra(GlobalActions.EXTRA_APPLICATION_STATE, -1))
        assertArrayEquals(intArrayOf(0), journal.snapshot(key)!!.original)
        assertTrue(attempt.verify())
        attempt.finish()
        assertFalse(journal.contains(key))
    }

    @Test fun compensationUsesExactOriginalStatesAndNeverRetriesAfterAStaleResult() {
        val request = intent()
        val attempt = journal.prepare(profile, request, true)
        backend.states[first] = 2
        assertArrayEquals(intArrayOf(1, 0), attempt.rollbackIntent(request)!!.getIntArrayExtra(GlobalActions.EXTRA_COMPONENT_STATES))
        backend.states[first] = 1
        assertNull(attempt.rollbackIntent(request))
        assertTrue(attempt.rollbackComplete())
        attempt.recovered()
        assertNull(attempt.rollbackIntent(request))
    }

    @Test fun lateResultCannotCommitOrDeleteANewerRecoveryOperation() {
        val stale = journal.prepare(profile, intent(), true)
        val recovery = journal.prepare(profile, intent(intArrayOf(1, 0)), false)
        assertFalse(stale.verify())
        assertThrows(IllegalStateException::class.java) { stale.finish() }
        assertThrows(IllegalStateException::class.java) { stale.recovered() }
        assertTrue(journal.contains(profile))
        assertTrue(recovery.verify())
        recovery.finish()
        assertFalse(journal.contains(profile))
    }

    @Test fun changedUserSignatureVersionOrRomRefusesRecoveryAndKeepsTheRecord() {
        journal.prepare(profile, intent(), true)
        for (identity in listOf("sdk34|user10|certA|version1", "sdk34|user0|certB|version1",
            "sdk34|user0|certA|version2", "sdk35|user0|certA|version1")) {
            backend.id = identity
            assertThrows(IllegalArgumentException::class.java) { journal.prepare(profile, intent(intArrayOf(1, 0)), false) }
            assertTrue(journal.contains(profile))
        }
    }

    @Test fun completionCannotClearAnEditedRecordWithTheSameOperationId() {
        val restore = journal.prepare(profile, intent(intArrayOf(1, 0)), false)
        val record = org.json.JSONObject(storage.getString(profile, null)!!)
        record.getJSONArray("targets").getJSONObject(0).put("original", 0)
        storage.edit().putString(profile, record.toString()).commit()
        assertFalse(restore.verify())
        assertThrows(IllegalStateException::class.java) { restore.finish() }
        assertArrayEquals(intArrayOf(0, 0), journal.snapshot(profile)!!.original)
    }

    @Test fun upgradeConsentRequiresAnUnchangedUserSignerRomRecordAndLiveState() {
        val pkg = "com.miui.daemon"
        val key = "pref_key_various_disable_miui_daemon"
        val target = MaintenanceJournal.Target(pkg)
        fun request(state: Int) = Intent(GlobalActions.SET_MIUI_DAEMON_STATE_ACTION)
            .putExtra(GlobalActions.EXTRA_APPLICATION_STATE, state)
        backend.id = "rom|34|1000|15|certA"
        backend.states[target] = 1
        journal.prepare(key, request(3), true)
        backend.states[target] = 3
        val original = storage.getString(key, null)
        for (identity in listOf("rom|34|1000|14|certA", "rom|34|1000|16|certB", "rom|34|1001000|16|certA",
            "newRom|34|1000|16|certA", "rom|35|1000|16|certA")) {
            backend.id = identity
            assertThrows(IllegalArgumentException::class.java) { journal.prepare(key, request(1), false) }
        }
        backend.id = "rom|34|1000|16|certA"
        val intent = request(1)
        val pending = journal.prepare(key, intent, false)
        assertTrue(pending.needsConfirmation)
        assertEquals(pkg, pending.packageNames)
        assertFalse(intent.hasExtra(MaintenanceJournal.EXTRA_IDENTITY))
        assertEquals(original, storage.getString(key, null))
        backend.states[target] = 0
        assertFalse(pending.confirmUpgrade(intent, context.packageManager))
        backend.states[target] = 3
        storage.edit().remove(key).commit()
        assertFalse(pending.confirmUpgrade(intent, context.packageManager))
        assertFalse(intent.hasExtra(MaintenanceJournal.EXTRA_IDENTITY))
        assertFalse(journal.contains(key))
    }

    @Test fun staleBackupCannotReplaceLocalRecoveryTargetsOrStates() {
        journal.prepare(profile, intent(), true)
        assertThrows(IllegalArgumentException::class.java) { journal.prepare(profile, intent(intArrayOf(0, 0)), false) }
        assertArrayEquals(intArrayOf(1, 0), journal.snapshot(profile)!!.original)
    }

    @Test fun invalidServiceStateFallsBackToConfirmedRepairWithoutDiscardingTheJournal() {
        val pkg = UpdaterServices.PACKAGE
        val key = UpdaterServices.KEY
        val service = "$pkg.UpdateService"
        val target = MaintenanceJournal.Target(pkg, service)
        val disable = Intent(GlobalActions.SET_UPDATER_SERVICES_ACTION)
            .putExtra(GlobalActions.EXTRA_UPDATER_SERVICE_NAMES, arrayOf(service))
            .putExtra(GlobalActions.EXTRA_UPDATER_SERVICE_STATES, intArrayOf(2))
        backend.states[target] = 3
        assertThrows(IllegalArgumentException::class.java) { journal.prepare(key, disable, true) }
        assertFalse(journal.contains(key))
        backend.states[target] = 0
        journal.prepare(key, disable, true)
        val record = org.json.JSONObject(storage.getString(key, null)!!)
        for (state in listOf(3, 4, 1.5, "1")) {
            record.getJSONArray("targets").getJSONObject(0).put("original", state)
            storage.edit().putString(key, record.toString()).commit()
            assertNull(journal.snapshot(key, pkg))
            assertTrue(journal.contains(key))
        }
        journal.ComponentRepair(key, pkg, listOf(service)).finish {}
        assertFalse(journal.contains(key))
    }

    @Test fun updaterRepairRejectsStaleIdentityWrongReadbackAndNewerRecords() {
        val pkg = UpdaterServices.PACKAGE
        val key = UpdaterServices.KEY
        val service = "$pkg.UpdateService"
        val target = MaintenanceJournal.Target(pkg, service)
        backend.states[target] = 1
        val disable = Intent(GlobalActions.SET_UPDATER_SERVICES_ACTION)
            .putExtra(GlobalActions.EXTRA_UPDATER_SERVICE_NAMES, arrayOf(service))
            .putExtra(GlobalActions.EXTRA_UPDATER_SERVICE_STATES, intArrayOf(2))
        journal.prepare(key, disable, true)
        assertEquals(1, journal.snapshot(key, pkg)!!.original.single())
        backend.id = "sdk34|user0|certA|version2"
        assertNull(journal.snapshot(key, pkg))
        val repair = journal.ComponentRepair(key, pkg, listOf(service))
        assertThrows(IllegalStateException::class.java) { repair.finish { fail() } }
        backend.states[target] = 0
        backend.id = "sdk34|user0|certA|version3"
        assertFalse(repair.current())
        val stale = journal.ComponentRepair(key, pkg, listOf(service))
        storage.edit().putString(key, "newer").commit()
        assertThrows(IllegalStateException::class.java) { stale.finish { fail() } }
        assertEquals("newer", storage.getString(key, null))
    }

    @Test fun missingTargetAndFailedPersistenceNeverProduceAnAttempt() {
        backend.states.remove(first)
        assertThrows(NoSuchElementException::class.java) { journal.prepare(profile, intent(), true) }
        assertFalse(journal.contains(profile))
        backend.states[first] = 1
        val failing = object : SharedPreferences by storage {
            override fun edit(): SharedPreferences.Editor {
                val editor = storage.edit()
                return object : SharedPreferences.Editor by editor {
                    override fun putString(key: String, value: String?): SharedPreferences.Editor {
                        editor.putString(key, value)
                        return this
                    }
                    override fun commit() = false
                }
            }
        }
        assertThrows(IllegalStateException::class.java) { MaintenanceJournal(failing, backend).prepare(profile, intent(), true) }
        assertFalse(journal.contains(profile))
    }

    @Test fun duplicateOrUnboundedTargetsAndInvalidStatesAreRejected() {
        assertThrows(IllegalArgumentException::class.java) { journal.prepare(profile, intent(intArrayOf(2, 99)), true) }
        assertThrows(IllegalArgumentException::class.java) { journal.prepare(profile,
            intent().putExtra(GlobalActions.EXTRA_COMPONENT_NAMES, arrayOf(first.component, first.component)), true) }
        assertFalse(journal.contains(profile))
    }

    @Test @Suppress("DEPRECATION")
    fun nativeIdentityAndBridgeRejectPackageReplacementAndUnverifiedSigners() {
        val packageId = "com.miui.daemon"
        val info = PackageInfo().apply {
            packageName = packageId; versionCode = 30
            applicationInfo = ApplicationInfo().apply {
                packageName = packageId; uid = 1000
                flags = ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_INSTALLED
            }
            signatures = arrayOf(Signature(byteArrayOf(1, 2, 3)))
        }
        shadowOf(context.packageManager).installPackage(info)
        val native = MaintenanceJournal.NativeBackend(context)
        assertTrue(native.identity(packageId).endsWith("|30|039058c6f2c0cb492c533b0a4d14ef77cc0f78abccced5287d84a1a2011cfb81"))
        val wire = Intent(GlobalActions.SET_MIUI_DAEMON_STATE_ACTION)
            .putExtra(MaintenanceJournal.EXTRA_IDENTITY, org.json.JSONObject().put(packageId, native.identity(packageId)).toString())
        assertTrue(MaintenanceJournal.matches(context, wire))
        info.versionCode = 31
        shadowOf(context.packageManager).installPackage(info)
        assertFalse(MaintenanceJournal.matches(context, wire))
        info.signatures = null
        shadowOf(context.packageManager).installPackage(info)
        assertThrows(IllegalStateException::class.java) { native.identity(packageId) }
    }

    @Test @Config(sdk = [35]) fun wrongAndroidVersionCannotPrepareNativeIdentity() {
        assertThrows(IllegalStateException::class.java) { MaintenanceJournal.NativeBackend(context).identity("com.miui.daemon") }
    }
}
