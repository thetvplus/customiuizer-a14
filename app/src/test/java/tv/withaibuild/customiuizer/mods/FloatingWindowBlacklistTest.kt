package tv.withaibuild.customiuizer.mods

import io.github.libxposed.api.XposedInterface
import org.junit.Assert.*
import org.junit.Test
import java.lang.reflect.Proxy

class FloatingWindowBlacklistTest {
    private fun run(value: Any? = null, failure: Throwable? = null, shared: Boolean = false): Any? {
        var calls = 0
        val chain = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(XposedInterface.Chain::class.java)) { _, method, _ ->
            check(method.name == "proceed") { "Unexpected chain access: ${method.name}" }
            calls++
            failure?.let { throw it }
            value
        } as XposedInterface.Chain
        return try { SystemWindowHooks.floatingWindowBlacklistHook(shared).intercept(chain) }
        finally { assertEquals(1, calls) }
    }

    @Test fun nativeFailurePreservesIdentity() {
        val failure = IllegalStateException("Synthetic native failure")
        assertSame(failure, assertThrows(IllegalStateException::class.java) { run(failure = failure) })
    }

    @Test fun nativeFatalFailurePreservesIdentity() {
        val failure = OutOfMemoryError("Synthetic native fatal failure")
        assertSame(failure, assertThrows(OutOfMemoryError::class.java) { run(failure = failure) })
    }

    @Test fun successfulListKeepsIdentityAndRequiredCameraEntry() {
        val list = arrayListOf("synthetic.example")
        assertSame(list, run(list))
        assertEquals(listOf("com.android.camera"), list)
    }

    @Test fun localReadsNeverEditSharedListsAndFixedSizeCloudListsAreSupported() {
        val source = arrayListOf("stock.example")
        val expected = listOf("com.android.camera")
        val result = run(source, shared = true)
        assertEquals(expected, result)
        assertSame(result, run(source, shared = true))
        assertEquals(listOf("stock.example"), source)
        val empty = arrayListOf<String>()
        assertEquals(expected, run(empty, shared = true))
        assertTrue(empty.isEmpty())
        assertEquals(expected, run(java.util.Arrays.asList("stock.example")))
    }

    @Test fun nativeNullRemainsNull() {
        assertNull(run())
        assertNull(run(shared = true))
    }
}
