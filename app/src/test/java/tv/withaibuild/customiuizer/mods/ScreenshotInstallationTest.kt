package tv.withaibuild.customiuizer.mods

import android.app.Application
import android.content.ContentValues
import android.graphics.Bitmap
import android.net.Uri
import android.provider.MediaStore
import android.os.Environment
import io.github.libxposed.api.XposedInterface
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import tv.withaibuild.customiuizer.mods.utils.FeatureInstallResult
import tv.withaibuild.customiuizer.mods.utils.HookerClassHelper.CustomMethodUnhooker
import tv.withaibuild.customiuizer.mods.utils.HookerClassHelper.MethodHook
import java.lang.reflect.Executable
import java.lang.reflect.Method
import java.io.OutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ScreenshotInstallationTest {
    private val old = System.systemMiscConfig
    private val loader = javaClass.classLoader!!
    class Saver { fun save(a: Any?, b: Bitmap, c: Uri, d: OutputStream?, format: Bitmap.CompressFormat, f: Any?, g: Boolean, h: Boolean) = true }
    private val save = Saver::class.java.declaredMethods.single { it.name == "save" }
    private val bitmap by lazy { Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888) }
    private val encoder = System.ScreenshotEncoder()
    @After fun restore() { System.systemMiscConfig = old }
    private fun config(format: Int = 3, quality: Int = 100) {
        System.systemMiscConfig = old.copy(screenshotEnabled = true, screenshotFormat = format, screenshotQuality = quality, screenshotPath = 1)
    }
    private fun handle(onClose: () -> Unit = {}) = object : CustomMethodUnhooker { override fun unhook() = onClose() }
    @Test fun noUniqueSaverCannotReportInstalledOrRegisterPartialHooks() {
        config(); var installs = 0
        assertEquals(FeatureInstallResult.FAILED_PERMANENT, System.installScreenshotHooks(loader, { null }) { _, _ -> installs++; handle() })
        assertEquals(0, installs)
    }
    @Test fun resolutionCompletesBeforeAnyFrameworkHookIsRegistered() {
        config(); var installs = 0; var installsAtResolution = -1
        assertEquals(FeatureInstallResult.INSTALLED, System.installScreenshotHooks(loader, { installsAtResolution = installs; save }) { _, _ -> installs++; handle() })
        assertEquals(0, installsAtResolution); assertTrue(installs > 0)
    }
    @Test fun queryFailureIsTransientWithoutAnyPartialHook() {
        config(); var installs = 0
        assertEquals(FeatureInstallResult.FAILED_TRANSIENT, System.installScreenshotHooks(loader, { throw IllegalStateException("query unavailable") }) { _, _ -> installs++; handle() })
        assertEquals(0, installs)
    }
    @Test fun fatalQueryEscapesWithoutRegisteringHooks() {
        config(); var installs = 0; val failure = OutOfMemoryError("query fatal")
        assertSame(failure, assertThrows(OutOfMemoryError::class.java) { System.installScreenshotHooks(loader, { throw failure }) { _, _ -> installs++; handle() } })
        assertEquals(0, installs)
    }
    @Test fun failedInstallationRollsBackEarlierHooks() {
        config(); var attempts = 0; var closes = 0
        assertEquals(FeatureInstallResult.FAILED_TRANSIENT, System.installScreenshotHooks(loader, { save }) { _, _ -> attempts++; if (attempts == 2) null else handle { closes++ } })
        assertEquals(2, attempts); assertEquals(1, closes)
    }
    @Test fun fatalInstallationPreservesItsIdentityAndReleasesEarlierHooks() {
        config(); var attempts = 0; var closes = 0; val failure = OutOfMemoryError("install fatal")
        assertSame(failure, assertThrows(OutOfMemoryError::class.java) { System.installScreenshotHooks(loader, { save }) { _, _ -> attempts++; if (attempts == 2) throw failure else handle { closes++ } } })
        assertEquals(2, attempts); assertEquals(1, closes)
    }
    @Test fun frameworkCallbacksStayPassiveUntilTheWholeBatchCommits() {
        config(); val registered = ArrayList<Pair<Method, MethodHook>>(); var nameDuringInstall: String? = null
        assertEquals(FeatureInstallResult.INSTALLED, System.installScreenshotHooks(loader, { save }) { method, hook ->
            registered.add(method to hook)
            if (method.name == "update" && method.parameterCount == 4) {
                val values = ContentValues().apply { put("_display_name", "Screenshot_original.jpg") }
                val chain = Chain(listOf(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values, null, null))
                hook.intercept(chain); nameDuringInstall = (chain.received!![1] as ContentValues).getAsString("_display_name"); assertEquals(1, chain.calls)
            }
            handle()
        })
        assertEquals("Screenshot_original.jpg", nameDuringInstall)
        val hook = registered.single { it.first.name == "update" && it.first.parameterCount == 4 }.second
        val values = ContentValues().apply { put("_display_name", "Screenshot_original.jpg") }; val chain = Chain(listOf(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values, null, null))
        assertEquals(4, registered.size)
        assertSame(chain.result, hook.intercept(chain))
        assertEquals("Screenshot_original.png", (chain.received!![1] as ContentValues).getAsString("_display_name"))
        assertEquals("Screenshot_original.jpg", values.getAsString("_display_name"))
        assertEquals(1, chain.calls)
    }
    @Test fun jpegAlsoPreparesTheSaverForLaterDynamicFormatChanges() {
        config(2); var resolutions = 0; var saveInstalls = 0
        assertEquals(FeatureInstallResult.INSTALLED, System.installScreenshotHooks(loader, { resolutions++; save }) { method, _ -> if (method == save) saveInstalls++; handle() })
        assertEquals(1, resolutions); assertEquals(1, saveInstalls)
    }
    private fun saveArgs() = listOf(Any(), bitmap, Uri.EMPTY, null, Bitmap.CompressFormat.JPEG, Any(), false, true)
    private fun compress(format: Bitmap.CompressFormat, quality: Int, owner: Bitmap = bitmap,
                         stream: OutputStream = OutputStream.nullOutputStream(), input: Int = 100) {
        val chain = Chain(listOf(format, input, stream), owner = owner)
        assertSame(chain.result, encoder.compress.intercept(chain))
        assertEquals(listOf(format, quality, stream), chain.received)
        assertEquals(1, chain.calls)
        assertEquals(if (quality == input) 0 else 1, chain.copies)
    }

    @Test fun saverReadsTheCurrentFormatAndPreservesEveryOtherArgument() {
        config(3)
        val hook = encoder.save
        config(4)
        val args = saveArgs()
        val chain = Chain(args)
        assertSame(chain.result, hook.intercept(chain))
        assertEquals(1, chain.calls)
        assertEquals(Bitmap.CompressFormat.WEBP_LOSSLESS, chain.received!![4])
        for (i in args.indices.filter { it != 4 }) assertSame(args[i], chain.received!![i])
    }

    @Test fun saverRetainsNativeFailureAndReleasesTheOverrideWithoutRetry() {
        config(2, 54)
        val failure = IllegalStateException("native save failed")
        val chain = Chain(saveArgs(), failure) { compress(Bitmap.CompressFormat.JPEG, 54) }
        assertSame(failure, assertThrows(IllegalStateException::class.java) { encoder.save.intercept(chain) })
        assertEquals(1, chain.calls)
        assertEquals(0, chain.copies)
        compress(Bitmap.CompressFormat.JPEG, 100)
    }

    @Test fun customQualityOnlyAffectsTheSynchronousSaveOfTheSelectedBitmap() {
        config(4, 42)
        val chain = Chain(saveArgs()) { args ->
            val format = args[4] as Bitmap.CompressFormat
            assertEquals(Bitmap.CompressFormat.WEBP_LOSSY, format)
            compress(format, 100, stream = java.io.ByteArrayOutputStream())
            compress(format, 100, owner = Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888))
            compress(format, 76, input = 76)
            config(3, 42)
            encoder.save.intercept(Chain(saveArgs()) { png ->
                assertEquals(Bitmap.CompressFormat.PNG, png[4])
                compress(Bitmap.CompressFormat.PNG, 100)
            })
            compress(format, 42)
        }
        assertSame(chain.result, encoder.save.intercept(chain))
        assertEquals(1, chain.calls)
        compress(Bitmap.CompressFormat.JPEG, 100)
    }

    @Test fun disablingInstalledHooksAndUnrelatedProvidersLeaveTheOriginalArgumentsAlone() {
        config(4, 42)
        val values = ContentValues().apply { put("_display_name", "Screenshot_a.jpg.b.JPEG") }
        val uri = MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        val rename = System.screenshotUpdateHook()
        val other = Chain(listOf(Uri.parse("content://other/external/images/media/1"), values, null, null))
        rename.intercept(other)
        assertSame(other.arguments, other.received)
        val image = Chain(listOf(Uri.withAppendedPath(uri, "1"), values, null, null))
        rename.intercept(image)
        val updated = image.received!![1] as ContentValues
        assertEquals("Screenshot_a.jpg.b.webp", updated.getAsString("_display_name"))
        assertEquals("image/webp", updated.getAsString("mime_type"))
        System.systemMiscConfig = System.systemMiscConfig.copy(screenshotEnabled = false)
        for ((hook, chain) in listOf(
            encoder.save to Chain(saveArgs()) { compress(Bitmap.CompressFormat.JPEG, 100) },
            System.screenshotInsertHook() to Chain(listOf(uri, values)),
            rename to Chain(image.arguments),
        )) {
            assertSame(chain.result, hook.intercept(chain))
            assertSame(chain.arguments, chain.received)
            assertEquals(0, chain.copies)
            assertEquals(1, chain.calls)
        }
    }
    @Test fun customInsertionUsesRelativePathAndKeepsDataAbsentWhenNativeRequestUsesScopedStorage() {
        config(3)
        val folder = java.io.File(Environment.getExternalStorageDirectory(), "Pictures/SyntheticScreenshots").path
        System.systemMiscConfig = System.systemMiscConfig.copy(screenshotPath = 4, screenshotMyPath = folder)
        val original = ContentValues().apply { put(MediaStore.MediaColumns.DISPLAY_NAME, "Screenshot_test.jpg") }
        val chain = Chain(listOf(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, original), owner = RuntimeEnvironment.getApplication().contentResolver)
        assertSame(chain.result, System.screenshotInsertHook().intercept(chain))
        val result = chain.received!![1] as ContentValues
        assertEquals("Pictures/SyntheticScreenshots/", result.getAsString(MediaStore.MediaColumns.RELATIVE_PATH))
        assertEquals("Screenshot_test.png", result.getAsString(MediaStore.MediaColumns.DISPLAY_NAME))
        assertEquals("image/png", result.getAsString(MediaStore.MediaColumns.MIME_TYPE))
        assertFalse(result.containsKey(MediaStore.MediaColumns.DATA))
        assertFalse(original.containsKey(MediaStore.MediaColumns.RELATIVE_PATH))
        assertEquals(1, chain.calls)
    }
    @Test fun providerRejectedTopLevelDirectoryKeepsTheNativeDestination() {
        config(3)
        val folder = java.io.File(Environment.getExternalStorageDirectory(), "Documents/SyntheticScreenshots").path
        System.systemMiscConfig = System.systemMiscConfig.copy(screenshotPath = 4, screenshotMyPath = folder)
        val original = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, "Screenshot_test.png")
            put(MediaStore.MediaColumns.DATA, "/native/Screenshot_test.png")
        }
        val chain = Chain(listOf(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, original))
        System.screenshotInsertHook().intercept(chain)
        val result = chain.received!![1] as ContentValues
        assertEquals("/native/Screenshot_test.png", result.getAsString(MediaStore.MediaColumns.DATA))
        assertFalse(result.containsKey(MediaStore.MediaColumns.RELATIVE_PATH))
        assertEquals(1, chain.calls)
    }
    @Test fun invalidCustomFolderKeepsNativeLocationAndNativeFailureIsNeverRetried() {
        config(4)
        System.systemMiscConfig = System.systemMiscConfig.copy(screenshotPath = 4, screenshotMyPath = "/not-a-storage-volume/Pictures/Test")
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, "Screenshot_test.png")
            put(MediaStore.MediaColumns.RELATIVE_PATH, "DCIM/Screenshots/")
        }
        val failure = IllegalArgumentException("Synthetic provider rejection")
        val chain = Chain(listOf(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values), failure, RuntimeEnvironment.getApplication().contentResolver)
        assertSame(failure, assertThrows(IllegalArgumentException::class.java) { System.screenshotInsertHook().intercept(chain) })
        assertEquals("DCIM/Screenshots/", (chain.received!![1] as ContentValues).getAsString(MediaStore.MediaColumns.RELATIVE_PATH))
        assertEquals(1, chain.calls)
    }
    private class Chain(val arguments: List<Any?>, val failure: Throwable? = null, val owner: Any? = null,
                        val native: (List<Any?>) -> Unit = {}) : XposedInterface.Chain {
        val result = Any(); var calls = 0; var received: List<Any?>? = null
        var copies = 0
        override fun getExecutable(): Executable = error("No reflective native method access")
        override fun getThisObject(): Any = owner ?: error("No owner access")
        override fun getArgs(): List<Any?> { copies++; return arguments }
        override fun getArg(index: Int): Any? = arguments[index]
        override fun proceed(): Any = deliver(arguments)
        override fun proceed(args: Array<Any?>): Any = deliver(args.toList())
        private fun deliver(args: List<Any?>): Any {
            calls++
            received = args
            native(args)
            failure?.let { throw it }
            return result
        }
        override fun proceedWith(receiver: Any): Any? = error("No receiver rewriting")
        override fun proceedWith(receiver: Any, args: Array<Any>): Any? = error("No receiver rewriting")
    }
}
