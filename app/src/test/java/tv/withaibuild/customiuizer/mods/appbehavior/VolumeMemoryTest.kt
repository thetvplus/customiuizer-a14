package tv.withaibuild.customiuizer.mods.appbehavior

import org.junit.Assert.*
import org.junit.Test

class VolumeMemoryTest {
    @Test fun manualInputBeforeTheGainCallbackQueuesItsRestoreWins() {
        val session = VolumeFocusSession()
        session.configure(setOf("music"))
        val requester = Any()
        val current = session.gained(requester, "music", 10001, true)!!
        current.manuallyAdjusted = true
        assertFalse(session.canRestore(current))
    }

    @Test fun rapidSwitchDeathDisableAndManualInputInvalidatePendingRestores() {
        val session = VolumeFocusSession()
        session.configure(setOf("app.a", "app.b"))
        val a = Any(); val b = Any()
        val first = session.gained(a, "app.a", 10001, true)!!
        assertTrue(session.canRestore(first))
        assertNull(session.gained(a, "app.a", 10001, true)) // Duplicate native gain is not another restore.
        first.manuallyAdjusted = true
        assertFalse(session.canRestore(first))
        val second = session.gained(b, "app.b", 10002, true)!!
        assertFalse(session.canRestore(first))
        first.manuallyAdjusted = true // Late manual callback from the old owner.
        session.released(a) // Delayed release from the old process must not clear the new owner.
        assertTrue(session.canRestore(second))
        session.configure(emptySet())
        assertFalse(session.canRestore(second))
        assertNull(session.gained(a, "app.a", 10001, true))
        session.configure(setOf("app.a"))
        val revived = session.gained(a, "app.a", 10001, true)!!
        session.released(a)
        assertFalse(session.canRestore(revived))
        session.gained(b, "transient", 10003, false)
        assertNull(session.owner)
    }
    @Test fun applicationsAndSpeakerBluetoothRoutesRemainIndependentAfterReconstruction() {
        val memory = VolumeMemory()
        assertNull(memory.get("app", 2))
        memory.put("app", 2, 5)
        memory.put("app", 128, 8)
        memory.put("other", 2, 3)
        val rebuilt = VolumeMemory().apply { decode(memory.encode()) }
        assertEquals(5, rebuilt.get("app", 2))
        assertEquals(8, rebuilt.get("app", 128))
        assertEquals(3, rebuilt.get("other", 2))
        assertNull(rebuilt.get("other", 128))
    }

    @Test fun onlyActualChangesNeedPersistenceAndGrowthIsBounded() {
        val memory = VolumeMemory()
        assertTrue(memory.put("app", 2, 5))
        assertFalse(memory.put("app", 2, 5))
        repeat(300) { memory.put("app$it", 2, it) }
        assertEquals(256, memory.encode().split(';').size)
        assertNull(memory.get("app", 2))
        assertEquals(299, memory.get("app299", 2))
    }

    @Test fun longPackageNamesKeepTheNewestCompleteRecordsAcrossRestartAndLegacyReads() {
        val prefix = "com." + "media".repeat(33)
        val packages = List(256) { "$prefix.player" + it.toString().padStart(3, '0') }
        val memory = VolumeMemory()
        packages.forEachIndexed { index, pkg -> memory.put(pkg, 2, index % 10) }
        val records = packages.mapIndexed { index, pkg -> "$pkg@2=${index % 10}" }
        val capacity = (32768 + 1) / (records.first().length + 1)
        val first = packages.size - capacity
        val saved = memory.encode()
        assertTrue(saved.length <= 32768)
        for (stored in listOf(saved, records.joinToString(";"))) {
            val rebuilt = VolumeMemory().apply { decode(stored) }
            assertEquals(capacity, rebuilt.encode().split(';').size)
            assertNull(rebuilt.get(packages[first - 1], 2))
            for (index in first until packages.size) {
                assertEquals(index % 10, rebuilt.get(packages[index], 2))
            }
        }
    }

    @Test fun corruptPersistedValuesAreIgnored() {
        val memory = VolumeMemory().apply { decode("bad;app@2=NaN;app@128=-1;app@4=5000;app@2=4") }
        assertEquals(4, memory.get("app", 2))
        assertNull(memory.get("app", 128))
        assertNull(memory.get("app", 4))
    }
}
