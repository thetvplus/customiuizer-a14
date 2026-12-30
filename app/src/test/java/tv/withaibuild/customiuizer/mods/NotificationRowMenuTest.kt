package tv.withaibuild.customiuizer.mods

import android.widget.LinearLayout
import android.widget.TextView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w840dp-h400dp-land-mdpi")
class NotificationRowMenuTest {
    private val menu = LinearLayout(RuntimeEnvironment.getApplication())
    private val titles = List(6) {
        TextView(menu.context).apply { id = android.R.id.title; menu.addView(this) }
    }

    @Test fun landscapeAndWidePanelsUseTheNativeWidthForEachVisibleAction() {
        val nativeLayout = titles.first().layoutParams
        SystemNotificationHooks.sizeMenuTitles(menu, android.R.id.title, 3, 420)
        titles.forEach { assertEquals(64, it.maxWidth) }
        assertSame(nativeLayout, titles.first().layoutParams)
        menu.removeView(titles.last())
        SystemNotificationHooks.sizeMenuTitles(menu, android.R.id.title, 3, 504)
        titles.take(5).forEach { assertEquals(94, it.maxWidth) }
        assertEquals(64, titles.last().maxWidth)
    }

    @Test fun missingOrMatchParentWidthFallsBackToTheCurrentDisplay() {
        val expected = menu.resources.displayMetrics.widthPixels / 6 - 6
        for (width in listOf(0, -1)) {
            SystemNotificationHooks.sizeMenuTitles(menu, android.R.id.title, 3, width)
            titles.forEach { assertEquals(expected, it.maxWidth) }
        }
    }

    @Test fun narrowOrEmptyMenusDoNotProduceNegativeWidthsOrDivideByZero() {
        SystemNotificationHooks.sizeMenuTitles(menu, android.R.id.title, 3, 24)
        titles.forEach { assertEquals(0, it.maxWidth) }
        menu.removeAllViews()
        SystemNotificationHooks.sizeMenuTitles(menu, android.R.id.title, 3, 420)
    }
}
