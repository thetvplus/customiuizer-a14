package tv.withaibuild.customiuizer.mods.utils

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class WeakIdentityMapTest {

    private class EqualOwner {
        override fun equals(other: Any?): Boolean = other is EqualOwner
        override fun hashCode(): Int = 1
    }

    @Test
    fun sameInstanceSharesPendingState() {
        val map = WeakIdentityMap<Any, Any>()
        val owner = Any()
        val state = Any()
        assertNull(map.put(owner, state))
        assertSame(state, map[owner])
    }

    @Test
    fun equalButDistinctOwnersDoNotShareState() {
        val map = WeakIdentityMap<EqualOwner, String>()
        val a = EqualOwner()
        val b = EqualOwner()
        map.put(a, "A")
        map.put(b, "B")
        assertEquals("A", map[a])
        assertEquals("B", map[b])
        assertNotSame(map[a], map[b])
    }

    @Test
    fun lookupDoesNotInvokeOwnerEqualityOrHashCode() {
        class Owner {
            override fun equals(other: Any?): Boolean = error("Owner equality called")
            override fun hashCode(): Int = error("Owner hashCode called")
        }
        val map = WeakIdentityMap<Owner, String>()
        val a = Owner()
        val b = Owner()
        map.put(a, "A")
        map.put(b, "B")
        assertEquals("A", map[a])
        assertEquals("B", map[b])
    }

    @Test
    fun removeByIdentityIsExact() {
        val map = WeakIdentityMap<EqualOwner, String>()
        val a = EqualOwner()
        val b = EqualOwner()
        map.put(a, "A")
        map.put(b, "B")
        map.remove(a)
        assertNull(map[a])
        assertEquals("B", map[b])
    }

    @Test
    fun replaceRefreshesValueForSameIdentity() {
        val map = WeakIdentityMap<Any, String>()
        val owner = Any()
        assertNull(map.put(owner, "first"))
        assertEquals("first", map.put(owner, "second"))
        assertEquals("second", map[owner])
    }

    @Test
    fun expungeReturnsClearedValuesAndRemovesThem() {
        val map = WeakIdentityMap<Any, String>()
        map.put(Any(), "state")
        val cleared = mutableListOf<String>()
        awaitOwnerGc("Cleared key was never returned by expunge") {
            cleared.addAll(map.expunge())
            cleared.isNotEmpty()
        }
        assertEquals(listOf("state"), cleared)
        assertEquals(emptyList<String>(), map.allValuesSnapshot())
        assertEquals(0, map.size)
    }

    @Test
    fun valuesSnapshotOnlyReturnsReachableValues() {
        val map = WeakIdentityMap<Any, String>()
        afterOwnerCollection { owner ->
            map.put(owner, "alive")
            assertEquals(listOf("alive"), map.valuesSnapshot())
            java.lang.ref.Reference.reachabilityFence(owner)
        }
        assertEquals(emptyList<String>(), map.valuesSnapshot())
        assertEquals(listOf("alive"), map.allValuesSnapshot())
    }
}
