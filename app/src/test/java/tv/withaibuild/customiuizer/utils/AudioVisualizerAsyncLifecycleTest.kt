package tv.withaibuild.customiuizer.utils

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Color
import android.media.AudioManager
import android.media.audiofx.Visualizer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import tv.withaibuild.customiuizer.MainModule
import tv.withaibuild.customiuizer.mods.utils.ModuleHelper

/** Tests the real View's asynchronous work without creating a native audio effect. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class AudioVisualizerAsyncLifecycleTest {
    private val scheduler = TestCoroutineScheduler()
    private var controllerReads = 0
    private var artReads = 0
    private var artwork: Bitmap? = null
    private lateinit var view: AudioVisualizer

    @Before
    fun setUp() {
        Dispatchers.setMain(StandardTestDispatcher(scheduler))
        MainModule.mPrefs.clear()
    }

    @After
    fun tearDown() = runTest(StandardTestDispatcher(scheduler)) {
        if (::view.isInitialized) {
            view.dispose()
            (get("viewScope") as CoroutineScope).coroutineContext[Job]?.cancelAndJoin()
        }
        MainModule.mPrefs.clear()
        Dispatchers.resetMain()
    }

    @Test
    fun intervalChangesWhileHiddenDoNotSchedulePeriodicWork() {
        create(AudioVisualizer.ColorMode.DYNAMIC, displaying = false)
        change("system_visualizer_dyntime", 3)
        scheduler.runCurrent()

        assertFalse("hidden views must not own a periodic job", job("randomizeColorJob")?.isActive == true)
        val color = get("mOpaqueColor")
        scheduler.advanceTimeBy(30_000)
        scheduler.runCurrent()
        assertEquals("virtual time must not produce hidden color updates", color, get("mOpaqueColor"))
    }

    @Test
    fun switchingToDynamicWhileVisibleStartsOnlyOnePeriodicJob() {
        create(AudioVisualizer.ColorMode.STATIC)
        change("system_visualizer_color", AudioVisualizer.ColorMode.DYNAMIC.ordinal.toString())
        scheduler.runCurrent()
        val timer = job("randomizeColorJob")
        assertTrue("switching modes must start dynamic colors immediately", timer?.isActive == true)

        repeat(16) { change("system_visualizer_color", AudioVisualizer.ColorMode.DYNAMIC.ordinal.toString()) }
        scheduler.runCurrent()
        assertSame("repeated notifications must keep one timer and its cadence", timer, job("randomizeColorJob"))
    }

    @Test
    fun switchingToStaticCancelsPeriodicWorkAndKeepsTheSelectedColor() {
        create(AudioVisualizer.ColorMode.DYNAMIC)
        change("system_visualizer_dyntime", 3)
        scheduler.runCurrent()
        val timer = job("randomizeColorJob")!!
        change("system_visualizer_colorval", Color.BLUE)
        change("system_visualizer_color", AudioVisualizer.ColorMode.STATIC.ordinal.toString())

        assertTrue("leaving dynamic mode must cancel its timer", timer.isCancelled)
        scheduler.advanceTimeBy(30_000)
        scheduler.runCurrent()
        assertEquals(Color.BLUE, get("mOpaqueColor"))
    }

    @Test
    fun stoppingDisplayCancelsPeriodicWork() {
        create(AudioVisualizer.ColorMode.DYNAMIC)
        change("system_visualizer_dyntime", 3)
        scheduler.runCurrent()
        val timer = job("randomizeColorJob")!!

        view.setPlaying(false)

        assertTrue(timer.isCancelled)
        scheduler.advanceTimeBy(30_000)
        scheduler.runCurrent()
        assertFalse(job("randomizeColorJob")?.isActive == true)
    }

    @Test
    fun removingArtCancelsTheQueuedPaletteBeforeItCanPublish() {
        create(AudioVisualizer.ColorMode.MATCH)
        publishArt(bitmap())
        val palette = job("paletteGenerationJob")!!

        publishArt(null)

        assertTrue("old artwork must lose publication rights when media clears", palette.isCancelled)
        assertNull(get("mProcessedArt"))
        scheduler.runCurrent()
        assertEquals(Color.WHITE, get("mOpaqueColor"))
    }

    @Test
    fun leavingMatchModeCancelsTheQueuedPalette() {
        create(AudioVisualizer.ColorMode.MATCH)
        publishArt(bitmap())
        val palette = job("paletteGenerationJob")!!
        change("system_visualizer_colorval", Color.GREEN)

        change("system_visualizer_color", AudioVisualizer.ColorMode.STATIC.ordinal.toString())

        assertTrue("a stale palette must not overwrite a static color", palette.isCancelled)
        assertNull(get("mProcessedArt"))
        scheduler.runCurrent()
        assertEquals(Color.GREEN, get("mOpaqueColor"))
    }

    @Test
    fun hiddenViewsDeferPaletteWorkUntilTheyCanDisplayIt() {
        create(AudioVisualizer.ColorMode.MATCH, displaying = false)
        val art = bitmap()
        publishArt(art)
        assertNull("hidden art must not start background extraction", job("paletteGenerationJob"))
        assertEquals(0, artReads)

        set("mDisplaying", true)
        publishArt(art)
        assertTrue(job("paletteGenerationJob")?.isActive == true)
        assertEquals(1, artReads)
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun reusingAnArtworkBufferOnlyReplacesThePaletteWhenPixelsChange() = runTest(StandardTestDispatcher(scheduler)) {
        create(AudioVisualizer.ColorMode.MATCH)
        val art = bitmap().apply { eraseColor(Color.RED) }
        publishArt(art)
        val first = job("paletteGenerationJob")!!
        publishArt(art)
        assertSame(first, job("paletteGenerationJob"))
        art.eraseColor(Color.BLUE)
        publishArt(art)
        val next = job("paletteGenerationJob")!!
        assertNotSame("A new cover can reuse the same Bitmap", first, next)
        assertTrue(first.isCancelled)
        next.join()
        val blue = get("mOpaqueColor") as Int
        assertTrue(Color.blue(blue) > Color.red(blue))
        publishArt(art)
        assertSame("The completed palette is still reusable", next, job("paletteGenerationJob"))

        art.eraseColor(Color.GREEN)
        publishArt(art)
        val last = job("paletteGenerationJob")!!
        assertNotSame(next, last)
        last.join()
        val green = get("mOpaqueColor") as Int
        assertTrue(Color.green(green) > Color.blue(green))
        assertEquals(Color.GREEN, art.getPixel(0, 0))
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun queuedPaletteCannotPublishPixelsFromAnUnannouncedGeneration() = runTest(StandardTestDispatcher(scheduler)) {
        create(AudioVisualizer.ColorMode.MATCH)
        val art = bitmap().apply { eraseColor(Color.RED) }
        publishArt(art)
        val queued = job("paletteGenerationJob")!!
        val before = get("mOpaqueColor")
        art.eraseColor(Color.BLUE)
        queued.join()
        assertEquals(before, get("mOpaqueColor"))
        publishArt(art)
        val current = job("paletteGenerationJob")!!
        assertNotSame(queued, current)
        current.join()
        val color = get("mOpaqueColor") as Int
        assertTrue(Color.blue(color) > Color.red(color))
    }

    @Test
    fun aCancelledPaletteCanBeRetriedForTheSameBitmap() {
        create(AudioVisualizer.ColorMode.MATCH)
        val art = bitmap()
        publishArt(art)
        val first = job("paletteGenerationJob")!!
        view.setPlaying(false)
        assertTrue("hiding must cancel color extraction", first.isCancelled)

        set("mDisplaying", true)
        publishArt(art)
        val retry = job("paletteGenerationJob")
        assertNotSame(first, retry)
        assertTrue("the same source must remain retryable after cancellation", retry?.isActive == true)
    }

    @Test
    fun preferenceObserverMovesViewMutationToTheMainDispatcher() {
        create(AudioVisualizer.ColorMode.STATIC)
        view.setColor(Color.BLUE)
        MainModule.mPrefs.put("system_visualizer_colorval", Color.RED)
        val observer = get("preferenceObserver") as ModuleHelper.PreferenceObserver

        val listener = Thread { observer.onChange("system_visualizer_colorval") }
        listener.start()
        listener.join(5_000)
        assertFalse("preference listener must finish without waiting for Main", listener.isAlive)
        assertEquals("listener thread must not mutate paint or animation state", Color.BLUE, get("mOpaqueColor"))

        scheduler.runCurrent()
        assertEquals(Color.RED, get("mOpaqueColor"))
    }

    @Test
    fun disposedOwnersDropQueuedPreferenceChanges() {
        create(AudioVisualizer.ColorMode.STATIC)
        view.setColor(Color.BLUE)
        MainModule.mPrefs.put("system_visualizer_colorval", Color.RED)
        (get("preferenceObserver") as ModuleHelper.PreferenceObserver).onChange("system_visualizer_colorval")
        view.dispose()
        scheduler.runCurrent()

        assertEquals("released views must not receive queued changes", Color.BLUE, get("mOpaqueColor"))
    }

    @Test fun visibilityOptionsReevaluateTheCurrentPanelWithoutAnotherNativeEvent() {
        create(AudioVisualizer.ColorMode.STATIC, displaying = false)
        set("viewAttached", false) // Keep the native capture outside this visibility test.
        view.updateViewState(isOn = true, isKeyguard = false, isExpanded = true)
        assertFalse(get("mPlaying") as Boolean)
        change("system_visualizer_drawer", true)
        assertTrue(get("mPlaying") as Boolean)
        assertEquals(0, controllerReads)
        change("system_visualizer_controller", true)
        assertFalse(get("mPlaying") as Boolean)
        assertEquals(1, controllerReads)
        change("system_visualizer_controller", false)
        assertTrue(get("mPlaying") as Boolean)
        change("system_visualizer_drawer", false)
        assertFalse(get("mPlaying") as Boolean)
        assertEquals(1, controllerReads)
        MainModule.mPrefs.replaceSnapshot(mapOf("system_visualizer" to true, "system_visualizer_drawer" to true))
        (get("preferenceObserver") as ModuleHelper.PreferenceObserver).onChange(null)
        scheduler.runCurrent()
        assertTrue(get("mPlaying") as Boolean)
    }

    @Test fun masterSwitchStopsActiveCaptureAndColorWorkAndRespectsPlaybackOnReenable() {
        create(AudioVisualizer.ColorMode.DYNAMIC)
        change("system_visualizer_dyntime", 3)
        scheduler.runCurrent()
        val job = job("randomizeColorJob")!!
        set("isScreenOn", true)
        set("isExpandedPanel", true)
        MainModule.mPrefs.put("system_visualizer_drawer", true)
        val observer = get("preferenceObserver") as ModuleHelper.PreferenceObserver
        MainModule.mPrefs.put("system_visualizer", false)
        observer.onChange("system_visualizer")
        scheduler.runCurrent()
        assertTrue(job.isCancelled)
        assertFalse(get("mDisplaying") as Boolean)
        assertFalse(get("mFrameCallbackScheduled") as Boolean)
        view.onMediaChanged()
        assertFalse(get("mDisplaying") as Boolean)
        assertEquals(0, artReads)
        set("viewAttached", false)
        shadowOf(view.context.getSystemService(AudioManager::class.java)).setIsMusicActive(false)
        change("system_visualizer", true)
        assertFalse(get("mPlaying") as Boolean)
        shadowOf(view.context.getSystemService(AudioManager::class.java)).setIsMusicActive(true)
        view.onMediaChanged()
        assertTrue(get("mPlaying") as Boolean)
    }

    @Test fun repeatedSilenceAndStaleSessionsStayIdleAndNewRatesRecomputeBandEdges() {
        create(AudioVisualizer.ColorMode.STATIC)
        val source = Visualizer(0)
        val listener = get("mVisualizerListener") as Visualizer.OnDataCaptureListener
        val fft = ByteArray(512)
        try {
            view.layout(0, 0, 1080, 2400)
            set("mVisualizer", source)
            repeat(120) { listener.onFftDataCapture(source, fft, 44_100_000) }
            assertFalse(get("mNewDataPending") as Boolean)
            assertFalse(get("mFrameCallbackScheduled") as Boolean)
            fft[2] = 80 // Bin 1 is 86 Hz at 44.1 kHz and 93.75 Hz at 48 kHz.
            listener.onFftDataCapture(source, fft, 44_100_000)
            val levels = get("mPendingTargets") as FloatArray
            assertTrue(levels[1] < 2400f)
            assertTrue(get("mFrameCallbackScheduled") as Boolean)
            listener.onFftDataCapture(source, fft, 48_000_000)
            assertEquals(2400f, levels[1], 0f)
            assertTrue(levels[2] < 2400f)
            set("mVisualizer", null)
            view.setPlaying(false)
            set("mDisplaying", true)
            listener.onFftDataCapture(source, fft, 48_000_000)
            assertFalse(get("mNewDataPending") as Boolean)
            assertFalse(get("mFrameCallbackScheduled") as Boolean)
        } finally {
            set("mVisualizer", null)
            source.release()
        }
    }

    @Test fun lastSpectrumFramePublishesTheExactTargetAndParksWithoutAnExtraFrame() {
        create(AudioVisualizer.ColorMode.STATIC)
        view.layout(0, 0, 1080, 2400)
        val callback = get("mFrameCallback") as android.view.Choreographer.FrameCallback
        val points = get("mFFTPoints") as FloatArray
        val targets = get("mBandTargets") as FloatArray
        targets[0] = 2187.5f
        set("mFrameCallbackScheduled", true)
        callback.doFrame(1_000_000_000L)
        assertEquals(targets[0], points[3], 0f)
        assertFalse(get("mFrameCallbackScheduled") as Boolean)
    }

    @Test fun unchangedColorIntervalDoesNotRestartTheTimer() {
        create(AudioVisualizer.ColorMode.STATIC)
        change("system_visualizer_color", AudioVisualizer.ColorMode.DYNAMIC.ordinal.toString())
        scheduler.runCurrent()
        val timer = job("randomizeColorJob")!!
        change("system_visualizer_dyntime", 10)
        assertSame(timer, job("randomizeColorJob"))
    }

    @Test fun screenOffDropsPendingArtAndStaticPlaybackDoesNotReadIt() {
        create(AudioVisualizer.ColorMode.MATCH)
        set("isScreenOn", true)
        set("isExpandedPanel", true)
        set("showInDrawer", true)
        artwork = bitmap()
        view.onMediaChanged()
        val pending = job("paletteGenerationJob")!!
        view.updateViewState(isOn = false, isKeyguard = false, isExpanded = true)
        assertTrue(pending.isCancelled)
        assertNull(get("mProcessedArt"))
        assertFalse(get("mDisplaying") as Boolean)
        repeat(5) { view.onMediaChanged() }
        assertEquals(1, artReads)
        change("system_visualizer_color", AudioVisualizer.ColorMode.STATIC.ordinal.toString())
        set("isScreenOn", true)
        set("mPlaying", true)
        set("mDisplaying", true)
        view.onMediaChanged()
        assertTrue(get("mDisplaying") as Boolean)
        assertEquals(1, artReads)
    }

    private fun publishArt(art: Bitmap?) {
        artwork = art
        view.updateMusicArt()
    }

    private fun create(mode: AudioVisualizer.ColorMode, displaying: Boolean = true) {
        MainModule.mPrefs.put("system_visualizer", true)
        MainModule.mPrefs.put("system_visualizer_color", mode.ordinal.toString())
        val context = RuntimeEnvironment.getApplication()
        shadowOf(context.getSystemService(AudioManager::class.java)).setIsMusicActive(true)
        view = AudioVisualizer(context, { artReads++; artwork }) { controllerReads++; false }
        // Only emulate visibility; native Visualizer linking is outside this scheduler test.
        set("mPlaying", displaying)
        set("mDisplaying", displaying)
        set("viewAttached", true)
    }

    private fun bitmap(): Bitmap = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)

    private fun change(key: String, value: Any) {
        MainModule.mPrefs.put(key, value)
        AudioVisualizer::class.java.getDeclaredMethod("handlePreferenceChanged", String::class.java).apply {
            isAccessible = true
        }.invoke(view, key)
    }

    private fun job(name: String) = get(name) as Job?
    private fun get(name: String): Any? = field(name).get(view)
    private fun set(name: String, value: Any?) = field(name).set(view, value)
    private fun field(name: String) = AudioVisualizer::class.java.getDeclaredField(name).apply { isAccessible = true }
}
