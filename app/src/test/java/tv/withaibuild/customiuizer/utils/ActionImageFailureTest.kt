package tv.withaibuild.customiuizer.utils

import android.app.Application
import android.content.ContextWrapper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.lang.reflect.InvocationTargetException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ActionImageFailureTest {
    @Test
    fun shortcutLookupFallsBackForUnavailableStorageAndPropagatesFatalCause() {
        val app = RuntimeEnvironment.getApplication()
        val original = AppHelper.appPrefs
        val preferences = app.getSharedPreferences("action-image-test", 0)
        try {
            preferences.edit().putInt("pref_key_shortcut_action", 9).commit()
            AppHelper.appPrefs = preferences
            var failure: Throwable = IllegalStateException("Storage unavailable")
            var reads = 0
            val context = object : ContextWrapper(app) {
                override fun getFilesDir(): File {
                    reads++
                    throw failure
                }
            }
            assertNull(Helpers.getActionImageLocal(context, "shortcut"))
            assertEquals(1, reads)
            val fatal = OutOfMemoryError("fixture")
            failure = InvocationTargetException(fatal)
            assertSame(fatal, assertThrows(OutOfMemoryError::class.java) {
                Helpers.getActionImageLocal(context, "shortcut")
            })
        } finally {
            AppHelper.appPrefs = original
        }
    }
}
