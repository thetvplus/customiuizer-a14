package tv.withaibuild.customiuizer.mods

import android.app.Application
import android.view.View
import android.os.Handler
import android.os.Looper
import com.android.systemui.qs.tileimpl.QSTileImpl
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModuleInterface.PackageReadyParam
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowSystemClock
import org.robolectric.shadows.ShadowToast
import tv.withaibuild.customiuizer.MainModule
import tv.withaibuild.customiuizer.R
import tv.withaibuild.customiuizer.mods.utils.ModuleHelper
import java.lang.reflect.Executable
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34],application=Application::class)
class CollapseControlCenterTest {
    @Test fun queuedStateUpdatesDoNotLeaveAHeaderLeaseForLaterNativeMessages() = withTileHooks { hooks ->
        val tile=QSTileImpl()
        val handler=Handler(Looper.getMainLooper())
        invoke(hooks,"click",tile,arrayOfNulls<Any>(1)) {
            tile.click(null)
            handler.post { tile.refresh(1) }
        }
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(0,tile.headerMessages)
        handler.post { tile.refresh(2);tile.showStateMessage("Independent hint") }
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(1,tile.headerMessages)
        assertEquals(2,tile.accessibilityCallbacks)
    }
    @Test fun nativeClickStillRunsButItsLateHeaderMessageCannotSurviveAutoCollapse() = withTileHooks { hooks ->
        val tile=QSTileImpl()
        invoke(hooks,"click",tile,arrayOfNulls<Any>(1)) { tile.click(null) }
        assertEquals(1,tile.nativeClicks)
        assertEquals(1,tile.mHost.collapses)
        tile.refresh(1)
        assertEquals(0,tile.headerMessages)
        assertEquals(1,tile.stateCallbacks)
        assertEquals(1,tile.accessibilityCallbacks)
        invoke(hooks,"showStateMessage",tile,arrayOf("Mode enabled")) { tile.showStateMessage("Mode enabled") }
        assertEquals("Explicit native feedback must remain available",1,tile.headerMessages)
        assertEquals(1,tile.getState().state)
    }

    @Test fun unavailableAndEditTilesKeepTheNativePanelAndMessages() = withTileHooks { hooks ->
        for(tile in listOf(QSTileImpl(state=0),QSTileImpl(spec="edit"))) {
            invoke(hooks,"click",tile,arrayOfNulls<Any>(1)) { tile.click(null) }
            invoke(hooks,"showStateMessage",tile,arrayOf("Native hint")) { tile.showStateMessage("Native hint") }
            assertEquals(1,tile.nativeClicks)
            assertEquals(0,tile.mHost.collapses)
            assertEquals(1,tile.headerMessages)
        }
    }

    @Test fun failedNativeClickDoesNotCloseThePanel() = withTileHooks { hooks ->
        val tile=QSTileImpl()
        val error=IllegalStateException("native click failed")
        assertSame(error,assertThrows(IllegalStateException::class.java) {
            invoke(hooks,"click",tile,arrayOfNulls<Any>(1)) { throw error }
        })
        assertEquals(0,tile.mHost.collapses)
    }

    @Test fun failedCollapseOrStateReadPreservesNativeFeedback() = withTileHooks { hooks ->
        for(failState in listOf(false,true)) {
            val tile=QSTileImpl()
            if(failState) tile.stateFailure=IllegalStateException("state read")
            else tile.mHost.failure=IllegalStateException("collapse")
            invoke(hooks,"click",tile,arrayOfNulls<Any>(1)) { tile.click(null) }
            assertEquals(0,tile.mHost.collapses)
            assertTrue(tile.mPendingShowStateMessage)
            tile.stateFailure=null;tile.refresh(1)
            assertEquals(1,tile.headerMessages)
        }
    }

    @Test fun reentrantNewClickAndDestroyedTilesKeepNativeOneShotOwnership() = withTileHooks { hooks ->
        val tile=QSTileImpl()
        tile.mHost.collapsing={ tile.click(null) }
        invoke(hooks,"click",tile,arrayOfNulls<Any>(1)) { tile.click(null) }
        assertTrue("Do not consume a newer click",tile.mPendingShowStateMessage)
        tile.refresh(1);assertEquals(1,tile.headerMessages)
        tile.mHost.collapsing=null
        invoke(hooks,"click",tile,arrayOfNulls<Any>(1)) { tile.click(null) }
        tile.destroy();tile.refresh(2)
        assertEquals(1,tile.headerMessages)
    }

    private fun withToggleFeedback(block: (Map<Executable, XposedInterface.Hooker>) -> Unit) {
        MainModule.mPrefs.put(QsToggleToast.PREF_KEY, true)
        try {
            withTileHooks(install = { assertTrue(QsToggleToast.install(it).isActive) }, block = block)
        } finally {
            MainModule.mPrefs.remove(QsToggleToast.PREF_KEY)
            QsToggleToast.onChange(null)
        }
    }

    private fun feedback(enabled: Boolean) {
        MainModule.mPrefs.put(QsToggleToast.PREF_KEY, enabled)
        ModuleHelper.handlePreferenceChanged(QsToggleToast.PREF_KEY)
    }

    private fun click(hooks: Map<Executable, XposedInterface.Hooker>, tile: QSTileImpl) =
        invoke(hooks, "click", tile, arrayOfNulls<Any>(1)) { tile.click(null) }

    private fun refresh(hooks: Map<Executable, XposedInterface.Hooker>, tile: QSTileImpl, on: Boolean) =
        invoke(hooks, "handleRefreshState", tile, arrayOf(on)) { tile.handleRefreshState(on) }

    @Test fun toggleFeedbackRequiresASuccessfulTapAndASettledStateChange() = withToggleFeedback { hooks ->
        val tile = QSTileImpl(state = 1)
        fun settle(on: Boolean) {
            refresh(hooks, tile, on)
            shadowOf(Looper.getMainLooper()).idle()
        }
        val error = IllegalStateException("click failed")
        assertSame(error, assertThrows(IllegalStateException::class.java) {
            invoke(hooks, "click", tile, arrayOfNulls<Any>(1)) { throw error }
        })
        settle(true)
        assertNull(ShadowToast.getTextOfLatestToast())
        click(hooks, tile)
        tile.getState().isTransient = true
        settle(false)
        assertNull(ShadowToast.getTextOfLatestToast())
        tile.getState().isTransient = false
        settle(false)
        assertEquals(tile.mContext.getString(R.string.system_cc_tile_state_off, tile.getTileLabel()),
            ShadowToast.getTextOfLatestToast())
        feedback(false)
        click(hooks, tile)
        settle(true)
        assertEquals(1, ShadowToast.shownToastCount())
    }

    @Test fun disableAndReenableDropsPendingTapsButAnUnchangedSnapshotKeepsThem() = withToggleFeedback { hooks ->
        val tile = QSTileImpl(state = 1)
        click(hooks, tile)
        feedback(false)
        feedback(true)
        refresh(hooks, tile, true)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(0, ShadowToast.shownToastCount())
        click(hooks, tile)
        QsToggleToast.onChange(null)
        refresh(hooks, tile, false)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(1, ShadowToast.shownToastCount())
    }

    @Test fun reenableDoesNotReviveAQueuedToast() = withToggleFeedback { hooks ->
        val tile = QSTileImpl(state = 1)
        click(hooks, tile)
        refresh(hooks, tile, true)
        feedback(false)
        feedback(true)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(0, ShadowToast.shownToastCount())
    }

    @Test fun mainThreadDelayCannotExtendTheTapDeadline() = withToggleFeedback { hooks ->
        val tile = QSTileImpl(state = 1)
        click(hooks, tile)
        refresh(hooks, tile, true)
        ShadowSystemClock.advanceBy(Duration.ofSeconds(4))
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(0, ShadowToast.shownToastCount())
    }

    @Test fun policyRedirectDoesNotClaimALaterStateChange() = withToggleFeedback { hooks ->
        val tile = QSTileImpl(state = 1)
        click(hooks, tile)
        tile.getState().disabledByPolicy = true
        click(hooks, tile)
        tile.getState().disabledByPolicy = false
        refresh(hooks, tile, true)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(2, tile.nativeClicks)
        assertEquals(0, ShadowToast.shownToastCount())
        click(hooks, tile)
        tile.getState().disabledByPolicy = true
        refresh(hooks, tile, false)
        tile.getState().disabledByPolicy = false
        refresh(hooks, tile, false)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(0, ShadowToast.shownToastCount())
    }

    private fun invoke(hooks: Map<Executable,XposedInterface.Hooker>,name: String,tile: QSTileImpl,
        args: Array<out Any?>,original: ()->Unit) {
        val parameter = when (name) {
            "click" -> View::class.java
            "handleRefreshState" -> Any::class.java
            else -> CharSequence::class.java
        }
        val method = QSTileImpl::class.java.getDeclaredMethod(name, parameter)
        val chain=object: XposedInterface.Chain {
            override fun getExecutable()=method
            override fun getThisObject()=tile
            override fun getArgs(): List<Any?> = args.toList()
            override fun getArg(index: Int)=args[index]
            override fun proceed(): Any? { original(); return null }
            override fun proceed(args: Array<Any?>)=proceed()
            override fun proceedWith(thisObject: Any)=proceed()
            override fun proceedWith(thisObject: Any,args: Array<Any?>)=proceed()
        }
        val hook=hooks[method]
        if(hook==null) original() else hook.intercept(chain)
    }
}

internal fun withTileHooks(
    loader: ClassLoader = CollapseControlCenterTest::class.java.classLoader!!,
    install: (PackageReadyParam) -> Unit = SystemUIControlCenterHooks::CollapseCCAfterClickHook,
    block: (Map<Executable, XposedInterface.Hooker>) -> Unit,
) = withPackageHooks(loader, install, block)
