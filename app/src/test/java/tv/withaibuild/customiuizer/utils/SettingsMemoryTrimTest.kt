package tv.withaibuild.customiuizer.utils

import android.app.Application
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.PackageManager
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import tv.withaibuild.customiuizer.ui.apps.AppCatalog

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class SettingsMemoryTrimTest {

    @After
    fun tearDown() {
        AppCatalog.entries.forEach { it.invalidate() }
    }

    @Test
    fun runningLevelsKeepCaches() {
        assertFalse(SettingsMemoryTrim.shouldReleaseRegenerableCaches(ComponentCallbacks2.TRIM_MEMORY_RUNNING_MODERATE))
        assertFalse(SettingsMemoryTrim.shouldReleaseRegenerableCaches(ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW))
        assertFalse(SettingsMemoryTrim.shouldReleaseRegenerableCaches(ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL))
    }

    @Test
    fun hiddenAndBackgroundLevelsReleaseCaches() {
        assertTrue(SettingsMemoryTrim.shouldReleaseRegenerableCaches(ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN))
        assertTrue(SettingsMemoryTrim.shouldReleaseRegenerableCaches(ComponentCallbacks2.TRIM_MEMORY_BACKGROUND))
        assertTrue(SettingsMemoryTrim.shouldReleaseRegenerableCaches(ComponentCallbacks2.TRIM_MEMORY_COMPLETE))
    }

    @Test
    fun releaseRebuildsEachCatalogWithoutChangingCallerSnapshots() {
        val context = RuntimeEnvironment.getApplication()
        val before = AppCatalog.entries.associateWith { it.load(context) }
        val contents = before.mapValues { it.value.toList() }
        for ((catalog, apps) in before) assertSame(apps, catalog.load(context))

        SettingsMemoryTrim.releaseRegenerableCaches()

        for ((catalog, apps) in before) {
            assertNotSame(apps, catalog.load(context))
            assertEquals(contents.getValue(catalog), apps)
        }
    }

    @Test
    fun packageChangeDuringQueryKeepsTheReplacementSnapshot() {
        val app = RuntimeEnvironment.getApplication()
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val delayed = object : ContextWrapper(app) {
            override fun getApplicationContext(): Context = this
            override fun getPackageManager(): PackageManager {
                entered.countDown()
                check(release.await(10, TimeUnit.SECONDS))
                return super.getPackageManager()
            }
        }
        val worker = Executors.newSingleThreadExecutor()
        try {
            val catalog = AppCatalog.INSTALLED
            val old = worker.submit<List<AppData>> { catalog.load(delayed) }
            assertTrue(entered.await(10, TimeUnit.SECONDS))
            SettingsMemoryTrim.releaseRegenerableCaches()
            val replacement = catalog.load(app)
            release.countDown()
            assertNotSame(replacement, old.get(10, TimeUnit.SECONDS))
            assertSame(replacement, catalog.current())
        } finally {
            release.countDown()
            worker.shutdownNow()
        }
    }
}
