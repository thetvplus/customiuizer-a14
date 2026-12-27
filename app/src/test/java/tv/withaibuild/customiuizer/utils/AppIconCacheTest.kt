package tv.withaibuild.customiuizer.utils

import android.graphics.Bitmap
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], manifest = Config.NONE)
class AppIconCacheTest {
    @Test fun smallIconsCountTowardTheBudgetAndTrimPreservesVisibleBitmaps() {
        val icon = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
        AppIconCache.evictAll()
        AppIconCache.put("small", icon)
        assertEquals(8 * 8 * 4, AppIconCache.size())

        SettingsMemoryTrim.releaseRegenerableCaches()
        assertNull(AppIconCache["small"])
        assertFalse(icon.isRecycled)
    }
}
