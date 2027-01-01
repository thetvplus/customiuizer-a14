package tv.withaibuild.customiuizer.mods.appbehavior

import android.app.Application
import android.media.AudioManager
import android.os.Process
import io.github.libxposed.api.XposedInterface
import java.lang.reflect.Executable
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowBinder

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class VolumeInputTest {
    private val music = AudioManager.STREAM_MUSIC
    private val fromKey = 0x1000
    private val session = VolumeFocusSession().apply { configure(setOf("player", "other")) }
    private val requester = Any()
    private val owner = checkNotNull(session.gained(requester, "player", 10001, true))
    private val recorded = mutableListOf<Pair<VolumeFocusSession.Owner, Int>>()
    private val input = VolumeInput(session, fromKey) { target, device -> recorded.add(target to device) }

    @Before fun remoteSystemCaller() {
        ShadowBinder.setCallingUid(Process.SYSTEM_UID)
        ShadowBinder.setCallingPid(Process.myPid() + 1)
    }

    @After fun resetCaller() = ShadowBinder.reset()

    @Test fun dialogAndControlCenterWriteOnlyTheRouteReportedByTheNativeUpdate() {
        for ((pkg, device) in listOf("com.android.systemui" to 2, "miui.systemui.plugin" to 128)) {
            panel(pkg) { update(device = device) }
            assertFalse(session.canRestore(owner))
            update(device = 4)
        }
        assertEquals(listOf(owner to 2, owner to 128), recorded)
    }

    @Test fun sharedUidAloneAndAnUntrustedPackageClaimNeverAttributeSilentWrites() {
        panel("android") { update() }
        panel("background") { update() }
        panel(stream = AudioManager.STREAM_RING) { update() }
        panel(flags = AudioManager.FLAG_PLAY_SOUND) { update() }
        ShadowBinder.setCallingPid(Process.myPid())
        panel { update() }
        ShadowBinder.setCallingPid(Process.myPid() + 1)
        ShadowBinder.setCallingUid(10001)
        panel { update() }
        assertTrue(session.canRestore(owner))
        assertTrue(recorded.isEmpty())
    }

    @Test fun nativeRejectionFailureAndNestedNonPanelRequestsDoNotLeakAttribution() {
        panel { /* no update */ }
        val failure = IllegalStateException("native")
        assertSame(failure, assertThrows(IllegalStateException::class.java) { panel { update(failure = failure) } })
        update()
        assertTrue(session.canRestore(owner))
        panel {
            panel("android") { update(device = 4) }
            update(device = 2)
        }
        assertEquals(listOf(owner to 2), recorded)
    }

    @Test fun aFailedSourceReadDoesNotConsumeTheNativeCallOrInheritAnOuterPanel() {
        panel {
            val missingSource = Call(listOf(music, 5, 0)) { update(device = 4) }
            input.attributed.intercept(missingSource)
            assertEquals(1, missingSource.calls)
            assertTrue(recorded.isEmpty())
            update(device = 2)
        }
        assertEquals(listOf(owner to 2), recorded)
    }

    @Test fun aPanelMuteWithAnUnchangedRawIndexOnlyCancelsTheRestore() {
        panel { update(changed = false) }
        assertFalse(session.canRestore(owner))
        assertTrue(recorded.isEmpty())
    }

    @Test fun aFocusHandoffOrDisabledSelectionRevokesTheInFlightPanelRequest() {
        val nextRequester = Any()
        panel {
            val next = checkNotNull(session.gained(nextRequester, "other", 10002, true))
            update()
            assertTrue(session.canRestore(next))
        }
        panel {
            session.configure(emptySet())
            update()
        }
        assertFalse(owner.manuallyAdjusted)
        assertTrue(recorded.isEmpty())
    }

    @Test fun manualKeyAtTheLimitCancelsPendingRestoreWithoutPersistingAnUnchangedIndex() {
        update(flags = AudioManager.FLAG_SHOW_UI, changed = false)
        update(flags = fromKey, stream = AudioManager.STREAM_RING)
        assertTrue(session.canRestore(owner))
        update(flags = fromKey, changed = false)
        assertFalse(session.canRestore(owner))
        assertTrue(recorded.isEmpty())
    }

    @Test fun keyAndShownVolumeUpdatesStillWorkWithoutAnAttributedRequest() {
        update(flags = fromKey, device = 2)
        update(flags = AudioManager.FLAG_SHOW_UI, device = 128)
        assertEquals(listOf(owner to 2, owner to 128), recorded)
    }

    private fun panel(
        pkg: String = "com.android.systemui", stream: Int = music, flags: Int = 0, action: () -> Unit,
    ) {
        val chain = Call(listOf(stream, 6, flags, pkg, null), action)
        try { input.attributed.intercept(chain) } finally { assertEquals(1, chain.calls) }
    }

    private fun update(
        stream: Int = music, flags: Int = 0, device: Int = 2, changed: Boolean = true, failure: Throwable? = null,
    ) {
        val chain = Call(listOf(stream, 50, if (changed) 60 else 50, flags, device)) {
            if (failure != null) throw failure
        }
        try { input.intercept(chain) } finally { assertEquals(1, chain.calls) }
    }

    private class Call(private val args: List<Any?>, val action: () -> Unit) : XposedInterface.Chain {
        var calls = 0
        override fun getExecutable(): Executable = error("unused")
        override fun getThisObject() = this
        override fun getArg(index: Int) = args[index]
        override fun getArgs(): List<Any?> = error("no argument copies")
        override fun proceed(): Any? { calls++; action(); return null }
        override fun proceed(args: Array<Any?>): Any? = error("no rewrites")
        override fun proceedWith(receiver: Any): Any? = error("unused")
        override fun proceedWith(receiver: Any, args: Array<Any>): Any? = error("unused")
    }
}
