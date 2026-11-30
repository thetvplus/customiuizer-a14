package tv.withaibuild.customiuizer.mods.appbehavior

import org.junit.Assert.*
import org.junit.Test

class VolumeMemoryTest {
    @Test fun rapidSwitchDeathDisableAndManualInputInvalidatePendingRestores() {
        val session = VolumeFocusSession()
        session.configure(setOf("app.a", "app.b"))
        val a = Any(); val b = Any()
        val first = session.gained(a, "app.a", 10001, true)!!
        assertTrue(session.canRestore(first))
        assertNull(session.gained(a, "app.a", 10001, true)) // Duplicate native gain is not another restore.
        assertSame(first, session.manuallyChanged())
        assertFalse(session.canRestore(first))
        val second = session.gained(b, "app.b", 10002, true)!!
        assertFalse(session.canRestore(first))
        session.released(a) // Delayed release from the old process must not clear the new owner.
        assertTrue(session.canRestore(second))
        session.configure(emptySet())
        assertFalse(session.canRestore(second))
        assertNull(session.manuallyChanged())
        assertNull(session.gained(a, "app.a", 10001, true))
        session.configure(setOf("app.a"))
        val revived = session.gained(a, "app.a", 10001, true)!!
        session.released(a)
        assertFalse(session.canRestore(revived))
        session.gained(b, "transient", 10003, false)
        assertNull(session.owner)
    }

    @Test fun aManualChangeBeforeTheHandlerRunsCancelsOnlyThatGain() {
        val session = VolumeFocusSession()
        val requester = Any()
        session.configure(setOf("app"))
        val firstGain = session.gained(requester, "app", 10001, true)!!
        assertSame(firstGain, session.manuallyChanged())
        assertNull(session.gained(requester, "app", 10001, true))
        assertFalse(session.canRestore(firstGain))
        session.released(requester)
        val nextGain = session.gained(requester, "app", 10001, true)!!
        assertFalse(session.canRestore(firstGain))
        assertTrue(session.canRestore(nextGain))
        nextGain.clear()
        assertFalse(session.canRestore(nextGain))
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

    @Test fun corruptPersistedValuesAreIgnored() {
        val memory = VolumeMemory().apply { decode("bad;app@2=NaN;app@128=-1;app@4=5000;app@2=4") }
        assertEquals(4, memory.get("app", 2))
        assertNull(memory.get("app", 128))
        assertNull(memory.get("app", 4))
    }

    @Test fun settingsLimitKeepsTheNewestWholeRecordsIncludingOnLegacyReads() {
        val memory = VolumeMemory()
        val base = "example." + "a".repeat(180)
        val legacy = (0 until 256).joinToString(";") { index ->
            memory.put(base + index, 2, 15)
            "${base}${index}@2=15"
        }
        assertTrue(legacy.length > 32768)
        val encoded = memory.encode()
        assertTrue(encoded.length <= 32768)
        assertTrue(legacy.endsWith(";$encoded"))
        for (input in listOf(legacy, encoded)) {
            val rebuilt = VolumeMemory().apply { decode(input) }
            assertEquals(encoded, rebuilt.encode())
            assertNull(rebuilt.get(base + 0, 2))
            assertEquals(15, rebuilt.get(base + 255, 2))
        }
    }

    @Test fun excessDelimitersCannotDisplaceOrSplitTheLast256Records() {
        val records = (0..256).joinToString(";") { "app$it@2=15" }
        val memory = VolumeMemory().apply { decode(";".repeat(10000) + records) }
        assertNull(memory.get("app0", 2))
        assertEquals(15, memory.get("app1", 2))
        assertEquals(15, memory.get("app256", 2))
    }
}
