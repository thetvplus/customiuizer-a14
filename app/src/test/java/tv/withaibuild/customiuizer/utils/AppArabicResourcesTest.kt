package tv.withaibuild.customiuizer.utils

import android.content.res.Configuration
import android.view.View
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import tv.withaibuild.customiuizer.R
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class AppArabicResourcesTest {
    @Test
    fun arabicRegionsResolveToTheSameRtlResources() {
        val app = RuntimeEnvironment.getApplication()
        for (tag in listOf("ar", "ar-SA", "ar-EG")) {
            val config = Configuration(app.resources.configuration).apply {
                setLocale(Locale.forLanguageTag(tag))
            }
            val localized = app.createConfigurationContext(config)

            assertEquals(tag, View.LAYOUT_DIRECTION_RTL, localized.resources.configuration.layoutDirection)
            assertEquals(tag, "لغة الواجهة", localized.getString(R.string.miuizer_locale_title))
            assertEquals(tag, "نقطة الاتصال", localized.getString(R.string.system_statusbaricons_hotspot_title))
            assertEquals(tag, "الإصدار r1", localized.getString(R.string.about_version, "r1"))
        }
    }
}
