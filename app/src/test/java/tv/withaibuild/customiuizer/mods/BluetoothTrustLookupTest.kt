package tv.withaibuild.customiuizer.mods

import android.Manifest
import android.app.Application
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.ContextWrapper
import com.android.systemui.Dependency
import com.android.systemui.statusbar.policy.BluetoothControllerImpl
import io.github.libxposed.api.XposedInterface
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowBluetoothDevice
import tv.withaibuild.customiuizer.MainModule
import java.lang.reflect.Executable
import java.lang.reflect.InvocationTargetException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class BluetoothTrustLookupTest {
    private val app = RuntimeEnvironment.getApplication()
    private val prefs = MainModule.mPrefs
    private val saved = prefs.getAll()
    private val key = "system_noscreenlock_bt"
    private val controller = BluetoothControllerImpl()
    private val check = SystemLockScreenHooks::class.java.getDeclaredMethod(
        "isTrustedBt", Context::class.java, ClassLoader::class.java
    ).apply { isAccessible = true }

    private class Peer(@JvmField val mDevice: BluetoothDevice) {
        var connected = true
        var queries = 0
        fun isConnected(): Boolean { queries++; return connected }
    }

    @Before fun prepare() {
        prefs.clear()
        shadowOf(app).grantPermissions(Manifest.permission.BLUETOOTH_CONNECT)
        Dependency.bluetooth = controller
    }

    @After fun restore() {
        Dependency.bluetooth = null
        prefs.replaceSnapshot(saved)
    }

    private fun trusted(context: Context) = check.invoke(SystemLockScreenHooks, context, javaClass.classLoader) as Boolean

    private class Controller(@JvmField val mContext: Context)

    private class Callback(val owner: Any, val failure: Throwable? = null) : XposedInterface.Chain {
        val result = Any()
        var calls = 0
        var reads = 0
        override fun getExecutable(): Executable = error("unexpected reflection")
        override fun getThisObject(): Any { reads++; return owner }
        override fun getArgs(): List<Any?> = error("unexpected argument copy")
        override fun getArg(index: Int): Any? { reads++; return null }
        override fun proceed(): Any { calls++; failure?.let { throw it }; return result }
        override fun proceed(args: Array<Any?>): Any? = error("unexpected rewrite")
        override fun proceedWith(receiver: Any): Any? = error("unexpected receiver")
        override fun proceedWith(receiver: Any, args: Array<Any>): Any? = error("unexpected rewrite")
    }

    @Test fun failedConstructionMustNotRegisterAnIncompleteController() {
        val failure = IllegalStateException("construction failed")
        val chain = Callback(Controller(app), failure)
        val hook = SystemLockScreenHooks.bluetoothDeviceReceiverHook()
        assertSame(failure, assertThrows(IllegalStateException::class.java) { hook.intercept(chain) })
        assertEquals(1, chain.calls)
        assertEquals(0, chain.reads)
    }

    @Test fun failedRefreshMustNotPublishStaleState() {
        val hook = SystemLockScreenHooks.bluetoothConnectionChangedHook()
        val before = shadowOf(app).broadcastIntents.size
        for (failure in listOf(IllegalStateException("refresh failed"), OutOfMemoryError("fixture"))) {
            val chain = Callback(Controller(app), failure)
            assertSame(failure, assertThrows(failure.javaClass) { hook.intercept(chain) })
            assertEquals(1, chain.calls)
            assertEquals(before, shadowOf(app).broadcastIntents.size)
            assertEquals(0, chain.reads)
        }
    }

    @Test fun successfulRefreshOnlyNotifiesSystemUiOnce() {
        val chain = Callback(Controller(app))
        val before = shadowOf(app).broadcastIntents.size
        assertSame(chain.result, SystemLockScreenHooks.bluetoothConnectionChangedHook().intercept(chain))
        assertEquals(1, chain.calls)
        val event = shadowOf(app).broadcastIntents.drop(before).single()
        assertTrue(event.action!!.endsWith(".BTConnectionChanged"))
        assertEquals("com.android.systemui", event.`package`)
    }

    @Test fun emptyOrRemovedTrustDoesNotTouchBluetooth() {
        var reads = 0
        val context = object : ContextWrapper(app) {
            override fun getSystemService(name: String): Any? {
                if (name == Context.BLUETOOTH_SERVICE) { reads++; return null }
                return super.getSystemService(name)
            }
        }
        assertFalse(trusted(context))
        assertEquals(0, reads)
        prefs.put(key, setOf("AA:BB:CC:DD:EE:FF|Audio"))
        assertFalse(trusted(context))
        assertEquals(1, reads)
        prefs.clear()
        assertFalse(trusted(context))
        assertEquals(1, reads)
    }

    @Implements(BluetoothDevice::class)
    class CountingDevice : ShadowBluetoothDevice() {
        var reads = 0
        @Implementation override fun getBondState(): Int { reads++; return super.getBondState() }
    }

    @Config(shadows = [CountingDevice::class])
    @Test fun onlyConfiguredBondedPeersNeedAConnectionQuery() {
        val adapter = app.getSystemService(BluetoothManager::class.java).adapter
        shadowOf(adapter).setEnabled(true)
        val other = Peer(adapter.getRemoteDevice("AA:BB:CC:DD:EE:01"))
        val selected = Peer(adapter.getRemoteDevice("AA:BB:CC:DD:EE:02"))
        controller.cachedDevices.addAll(listOf(other, selected))
        val unrelated = Shadow.extract<CountingDevice>(other.mDevice)
        val configured = Shadow.extract<CountingDevice>(selected.mDevice)
        unrelated.setBondState(BluetoothDevice.BOND_BONDED)
        prefs.put(key, setOf("aa:bb:cc:dd:ee:02|Audio"))
        assertFalse(trusted(app))
        assertEquals(0, other.queries)
        assertEquals(0, selected.queries)
        configured.setBondState(BluetoothDevice.BOND_BONDED)
        selected.connected = false
        assertFalse(trusted(app))
        selected.connected = true
        assertTrue(trusted(app))
        assertEquals(0, unrelated.reads)
        assertEquals(3, configured.reads)
        assertEquals(0, other.queries)
        assertEquals(2, selected.queries)
    }

    @Test fun wrappedFatalLookupFailureEscapesTheHookBoundary() {
        prefs.put(key, setOf("AA:BB:CC:DD:EE:FF|Audio"))
        val fatal = OutOfMemoryError("fixture")
        val context = object : ContextWrapper(app) {
            override fun getSystemService(name: String): Any? {
                if (name == Context.BLUETOOTH_SERVICE) throw InvocationTargetException(fatal)
                return super.getSystemService(name)
            }
        }
        val thrown = assertThrows(InvocationTargetException::class.java) { trusted(context) }
        assertSame(fatal, thrown.cause)
    }
}
