package tv.withaibuild.customiuizer.mods

import android.app.Application
import android.app.WallpaperManager.FLAG_LOCK
import android.app.WallpaperManager.FLAG_SYSTEM
import android.os.IBinder
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class LockWallpaperCompletionTest {
    @Test fun onlySupplementsLockWritesWithoutANativeCompletion() {
        for (which in listOf(FLAG_LOCK, FLAG_SYSTEM or FLAG_LOCK)) {
            assertTrue(SystemLockScreenHooks.needsLockWallpaperCompletion(which, null))
            assertFalse(SystemLockScreenHooks.needsLockWallpaperCompletion(which, Any()))
        }
        assertFalse(SystemLockScreenHooks.needsLockWallpaperCompletion(FLAG_SYSTEM, null))
    }

    @Test fun notifiesOnceAfterTheServiceFinishesEvenIfItCallsBackTwice() {
        val type = Class.forName("android.app.IWallpaperManagerCallback")
        var notifications = 0
        val callback = SystemLockScreenHooks.lockWallpaperCompletion(type) { notifications++ }
        val binder = type.getMethod("asBinder")
        assertTrue(binder.invoke(callback) is IBinder)
        assertSame(binder.invoke(callback), binder.invoke(callback))
        assertEquals(0, notifications)
        repeat(2) { type.getMethod("onWallpaperChanged").invoke(callback) }
        assertEquals(1, notifications)
    }
}
