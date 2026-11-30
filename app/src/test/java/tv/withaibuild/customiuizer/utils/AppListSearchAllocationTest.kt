package tv.withaibuild.customiuizer.utils

import com.sun.management.ThreadMXBean
import java.lang.management.ManagementFactory
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import tv.withaibuild.customiuizer.AppSelectionRow
import tv.withaibuild.customiuizer.filterAppSelectionRows

/** Host-JVM allocation comparison through the production application selector. */
class AppListSearchAllocationTest {
    @Volatile private var sink: List<AppSelectionRow> = emptyList()

    @Test
    fun preparedSearchEliminatesPerRowLowercaseAllocation() {
        val bean = ManagementFactory.getThreadMXBean() as? ThreadMXBean
        assumeTrue("HotSpot allocation counter required", bean?.isThreadAllocatedMemorySupported == true)
        bean!!
        val allocationTrackingEnabled = bean.isThreadAllocatedMemoryEnabled
        bean.isThreadAllocatedMemoryEnabled = true
        try {
            val source = List(1000) { index ->
                AppSelectionRow(AppData().apply {
                    pkgName = "example.app$index"
                    label = "Example APPLICATION $index"
                    prepareForList()
                })
            }
            val query = "application 2"
            val previous = { source.filter { it.app.label.lowercase(Locale.ROOT).contains(query) } }
            val current = { filterAppSelectionRows(source, query, activities = false) }
            assertEquals(previous(), current())
            repeat(64) {
                sink = previous()
                sink = current()
            }

            val iterations = 64
            fun bytesFor(block: () -> List<AppSelectionRow>): Long {
                val thread = Thread.currentThread().threadId()
                val before = bean.getThreadAllocatedBytes(thread)
                repeat(iterations) { sink = block() }
                return bean.getThreadAllocatedBytes(thread) - before
            }
            val before = bytesFor(previous)
            val after = bytesFor(current)
            assertTrue("positive control must observe lowercase strings", before > 40L * source.size * iterations)
            assertTrue("production matching should allocate result storage without a String per row",
                after < before / 4)
            println("APP_LIST_SEARCH rows=${source.size} iterations=$iterations previousBytes=$before currentBytes=$after")
        } finally {
            bean.isThreadAllocatedMemoryEnabled = allocationTrackingEnabled
        }
    }
}
