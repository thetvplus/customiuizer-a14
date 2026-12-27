package tv.withaibuild.customiuizer.prefs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ScreenDisplayTest {
    @Test fun smallestWidthUsesTheEffectiveResolutionAndNativeIntegerDensity() {
        assertEquals(374, ScreenDisplay.widthDp(1080, 462))
        assertEquals(432, ScreenDisplay.densityForWidth(1080, 400))
        assertEquals(576, ScreenDisplay.densityForWidth(1440, 400))
        assertEquals(400, ScreenDisplay.widthDp(1440, 576))
    }

    @Test fun widthLimitsTrackDisplaySizeAndKeepResetSeparateFromUserInput() {
        assertEquals(120, ScreenDisplay.densityForWidth(1080, 1440))
        assertEquals(540, ScreenDisplay.densityForWidth(1080, 320))
        for (width in listOf(-1, ScreenDisplay.RESET_WIDTH, 319, 1441, Int.MAX_VALUE)) {
            assertNull(ScreenDisplay.densityForWidth(1080, width))
        }
    }
}
