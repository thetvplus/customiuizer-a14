package tv.withaibuild.customiuizer.mods.statusicons

import android.util.TypedValue
import android.view.View.MeasureSpec
import android.view.ViewGroup.LayoutParams
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BatteryReadingTextTest {
    @Test fun aShorterReadingRestoresTheRequestedSizeWithoutWideningTheLane() {
        val reading = BatteryReadingText(RuntimeEnvironment.getApplication()).apply {
            layoutParams = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT)
            includeFontPadding = false
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 32f)
            fitToLane(32f, 26f)
        }
        val width = MeasureSpec.makeMeasureSpec(110, MeasureSpec.AT_MOST)
        val height = MeasureSpec.makeMeasureSpec(50, MeasureSpec.AT_MOST)
        reading.text = "−192.00 A 4.25 V"
        reading.measure(width, height)
        assertEquals(26f, reading.textSize, .5f)

        reading.text = "4.25 V"
        reading.measure(width, height)
        assertEquals(32f, reading.textSize, .5f)
    }
}
