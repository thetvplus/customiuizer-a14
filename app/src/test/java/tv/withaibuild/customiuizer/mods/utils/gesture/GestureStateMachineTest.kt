package tv.withaibuild.customiuizer.mods.utils.gesture

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GestureStateMachineTest {

    private val geometry = GestureGeometry(
        screenWidth = 1080,
        density = 3.0f,
        statusBarHeight = 80,
        minBacklight = 0.0f,
        maxBacklight = 1.0f,
        currentBrightness = 0.5f,
    )

    private val config = GestureConfig(
        singleAction = 2,
        brightnessSensitivityFactor = 0.618f,
        volumeSensitivityFactor = 1.0f,
    )

    private val volumeConfig = GestureConfig(
        singleAction = 3,
        brightnessSensitivityFactor = 0.618f,
        volumeSensitivityFactor = 1.0f,
    )

    private fun event(
        action: Int,
        x: Float = 0f,
        y: Float = 0f,
        eventTime: Long = 0L,
        downTime: Long = 0L,
        pointerCount: Int = 1,
        entry: GestureEntry = GestureEntry.STATUS_BAR_TOUCH,
        ownerId: Int = 1,
    ) = GestureEvent(
        entry = entry,
        actionMasked = action,
        downTime = downTime,
        eventTime = eventTime,
        x = x,
        y = y,
        pointerCount = pointerCount,
        ownerId = ownerId,
    )

    @Test
    fun downMoveUp_brightnessCycle() {
        val down = event(GestureAction.DOWN, x = 100f, y = 10f, eventTime = 0L)
        val (s1, c1) = GestureStateMachine.process(GestureSnapshot(), down, config, geometry)
        assertEquals(GestureState.TRACKING, s1.state)
        assertEquals(GestureCommand.BeginTracking, c1.single())

        val move = event(GestureAction.MOVE, x = 300f, y = 10f, eventTime = 50L)
        val (s2, c2) = GestureStateMachine.process(s1, move, config, geometry)
        assertEquals(GestureState.SLIDING_BRIGHTNESS, s2.state)
        assertEquals(1, c2.size)
        val ratio = (c2[0] as GestureCommand.ApplyTemporaryBrightness).ratio
        val expected = 0.5f + (200f / 1080f) * 0.618f
        assertEquals(expected, ratio, 0.0001f)

        val up = event(GestureAction.UP, x = 300f, y = 10f, eventTime = 100L)
        val (_, c3) = GestureStateMachine.process(s2, up, config, geometry)
        val commit = c3.find { it is GestureCommand.CommitBrightness } as? GestureCommand.CommitBrightness
        assertTrue("expected CommitBrightness", commit != null)
        assertEquals(ratio, commit!!.ratio, 0.0001f)
        assertTrue(c3.any { it is GestureCommand.Reset })
    }

    @Test
    fun brightnessSlideBackToOriginRestoresDownValueAndSkipsIdenticalMoves() {
        val down = event(GestureAction.DOWN, x = 300f)
        val (tracking, _) = GestureStateMachine.process(GestureSnapshot(), down, config, geometry)
        val (sliding, _) = GestureStateMachine.process(tracking,
            event(GestureAction.MOVE, x = 550f, eventTime = 50L), config, geometry)
        val (returned, temporary) = GestureStateMachine.process(sliding,
            event(GestureAction.MOVE, x = 300f, eventTime = 80L), config, geometry)
        assertEquals(GestureCommand.ApplyTemporaryBrightness(0.5f), temporary.single())
        val (same, repeated) = GestureStateMachine.process(returned,
            event(GestureAction.MOVE, x = 300f, eventTime = 90L), config, geometry)
        assertTrue(repeated.isEmpty())
        val (_, commands) = GestureStateMachine.process(same,
            event(GestureAction.UP, x = 300f, eventTime = 100L), config, geometry)
        assertEquals(0.5f, same.session.currentBrightnessRatio, 0f)
        assertEquals(listOf(GestureCommand.Reset), commands)
    }

    @Test
    fun repeatedMovesAtBrightnessLimitDoNotReapplyIt() {
        val (tracking, _) = GestureStateMachine.process(GestureSnapshot(), event(GestureAction.DOWN), config, geometry)
        val (sliding, first) = GestureStateMachine.process(tracking,
            event(GestureAction.MOVE, x = 950f, eventTime = 10L), config, geometry)
        assertEquals(GestureCommand.ApplyTemporaryBrightness(1f), first.single())
        val (_, further) = GestureStateMachine.process(sliding,
            event(GestureAction.MOVE, x = 1000f, eventTime = 20L), config, geometry)
        assertTrue(further.isEmpty())
    }

    @Test
    fun nonFiniteBrightnessCannotStartOrCommitASlide() {
        for (initial in listOf(Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY)) {
            val (tracking, _) = GestureStateMachine.process(GestureSnapshot(), event(GestureAction.DOWN),
                config, geometry.copy(currentBrightness = initial))
            val (moved, temporary) = GestureStateMachine.process(tracking,
                event(GestureAction.MOVE, x = 300f, eventTime = 10L), config, geometry)
            assertEquals(GestureState.TRACKING, moved.state)
            assertTrue(temporary.isEmpty())
            val (_, commands) = GestureStateMachine.process(moved,
                event(GestureAction.UP, x = 300f, eventTime = 20L), config, geometry)
            assertEquals(listOf(GestureCommand.Reset), commands)
        }
    }

    @Test
    fun downCancel_resetsToIdle() {
        val down = event(GestureAction.DOWN, x = 100f, y = 10f, eventTime = 0L)
        val (s1, _) = GestureStateMachine.process(GestureSnapshot(), down, config, geometry)
        val cancel = event(GestureAction.CANCEL, x = 100f, y = 10f, eventTime = 50L)
        val (s2, c) = GestureStateMachine.process(s1, cancel, config, geometry)
        assertEquals(GestureState.IDLE, s2.state)
        assertEquals(GestureCommand.Reset, c.single())

        // Cancellation during an active slide must never commit temporary brightness.
        val (sliding, temporary) = GestureStateMachine.process(s1,
            event(GestureAction.MOVE, x = 300f, y = 10f, eventTime = 40L), config, geometry)
        assertTrue(temporary.any { it is GestureCommand.ApplyTemporaryBrightness })
        val (cancelled, commands) = GestureStateMachine.process(sliding,
            event(GestureAction.CANCEL, x = 300f, y = 10f, eventTime = 50L), config, geometry)
        assertEquals(GestureState.IDLE, cancelled.state)
        assertEquals(-1f, cancelled.session.currentBrightnessRatio, 0f)
        assertEquals(listOf(GestureCommand.Reset), commands)

        // A held gesture cancelled by its owner must not trigger the long-press action.
        val (_, heldCommands) = GestureStateMachine.process(s1,
            event(GestureAction.CANCEL, x = 100f, y = 10f, eventTime = 2000L), config, geometry)
        assertEquals(listOf(GestureCommand.Reset), heldCommands)
    }

    @Test
    fun moveBelowThreshold_doesNothing() {
        val down = event(GestureAction.DOWN, x = 100f, y = 10f, eventTime = 0L)
        val (s1, _) = GestureStateMachine.process(GestureSnapshot(), down, config, geometry)
        val move = event(GestureAction.MOVE, x = 120f, y = 10f, eventTime = 50L)
        val (s2, c) = GestureStateMachine.process(s1, move, config, geometry)
        assertEquals(GestureState.TRACKING, s2.state)
        assertTrue(c.isEmpty())
    }

    @Test
    fun volumeSlide_emitsAdjustVolume() {
        val down = event(GestureAction.DOWN, x = 100f, y = 10f, eventTime = 0L)
        val (s1, _) = GestureStateMachine.process(GestureSnapshot(), down, volumeConfig, geometry)
        val move = event(GestureAction.MOVE, x = 300f, y = 10f, eventTime = 50L)
        val (s2, c) = GestureStateMachine.process(s1, move, volumeConfig, geometry)
        assertEquals(GestureState.SLIDING_VOLUME, s2.state)
        val adjust = c.single() as GestureCommand.AdjustVolume
        assertTrue(adjust.raise)
    }

    @Test
    fun pointerDownAndUp_updatesActivePointerCount() {
        val down = event(GestureAction.DOWN, x = 100f, y = 10f, eventTime = 0L, pointerCount = 1)
        val (s1, _) = GestureStateMachine.process(GestureSnapshot(), down, config, geometry)
        assertEquals(1, s1.session.startPointerCount)

        val ptrDown = event(GestureAction.POINTER_DOWN, x = 100f, y = 10f, eventTime = 50L, pointerCount = 2)
        val (s2, _) = GestureStateMachine.process(s1, ptrDown, config, geometry)
        assertEquals(2, s2.session.startPointerCount)

        // Android reports pointerCount=2 for POINTER_UP while the active count after is 1.
        val ptrUp = event(GestureAction.POINTER_UP, x = 100f, y = 10f, eventTime = 60L, pointerCount = 2)
        val (s3, _) = GestureStateMachine.process(s2, ptrUp, config, geometry)
        assertEquals(1, s3.session.startPointerCount)

        // Final UP: raw pointerCount is 1, active count after release is 0.
        val up = event(GestureAction.UP, x = 100f, y = 10f, eventTime = 70L, pointerCount = 1)
        val (s4, _) = GestureStateMachine.process(s3, up, config, geometry)
        assertEquals(0, s4.session.startPointerCount)
    }

    @Test
    fun doubleTap_triggersForTwoQuickUps() {
        // First down/up sets lastTouch state.
        val down1 = event(GestureAction.DOWN, x = 300f, y = 10f, eventTime = 0L)
        val (s1, _) = GestureStateMachine.process(GestureSnapshot(), down1, config, geometry)
        val up1 = event(GestureAction.UP, x = 300f, y = 10f, eventTime = 100L)
        val (s2, _) = GestureStateMachine.process(s1, up1, config, geometry)

        val down2 = event(GestureAction.DOWN, x = 300f, y = 10f, eventTime = 200L)
        val (s3, _) = GestureStateMachine.process(s2, down2, config, geometry)
        val up2 = event(GestureAction.UP, x = 300f, y = 10f, eventTime = 300L)
        val (_, c) = GestureStateMachine.process(s3, up2, config, geometry)
        assertTrue(c.any { it is GestureCommand.TriggerDoubleTap })
    }

    @Test
    fun firstLeftEdgeTapHasNoPredecessorEvenNearBoot() {
        val (s, _) = GestureStateMachine.process(GestureSnapshot(), event(GestureAction.DOWN, x = 20f), config, geometry)
        val (_, commands) = GestureStateMachine.process(s,
            event(GestureAction.UP, x = 20f, eventTime = 50L), config, geometry)
        assertEquals(listOf(GestureCommand.Reset), commands)
    }

    @Test
    fun tapTimingAcceptsUptimeZeroAndPreservesTheExclusiveTimeout() {
        val (first, _) = GestureStateMachine.process(GestureSnapshot(),
            event(GestureAction.DOWN, x = 10f), config, geometry)
        val (idle, commands) = GestureStateMachine.process(first,
            event(GestureAction.UP, x = 10f), config, geometry)
        assertEquals(listOf(GestureCommand.Reset), commands)
        val (second, _) = GestureStateMachine.process(idle,
            event(GestureAction.DOWN, x = 10f, eventTime = 200L), config, geometry)
        for (time in listOf(249L, 250L)) {
            val (_, result) = GestureStateMachine.process(second,
                event(GestureAction.UP, x = 10f, eventTime = time), config, geometry)
            assertEquals(time == 249L, result.any { it is GestureCommand.TriggerDoubleTap })
        }
    }

    @Test
    fun fourQuickTapsConsumeTwoDisjointPairs() {
        var snapshot = GestureSnapshot()
        for (i in 1..4) {
            val time = 1000L + i * 60L
            val (tracking, _) = GestureStateMachine.process(snapshot,
                event(GestureAction.DOWN, x = 300f, eventTime = time), config, geometry)
            val (idle, commands) = GestureStateMachine.process(tracking,
                event(GestureAction.UP, x = 300f, eventTime = time + 30L), config, geometry)
            assertEquals("tap $i", i % 2 == 0, commands.any { it is GestureCommand.TriggerDoubleTap })
            snapshot = idle
        }
    }

    @Test
    fun interruptedOrNonTapGesturesBreakTheTapSequence() {
        fun touch(action: Int, time: Long, x: Float = 300f) = event(action, x = x, eventTime = time)
        val (tracking, _) = GestureStateMachine.process(GestureSnapshot(), touch(GestureAction.DOWN, 1000L), config, geometry)
        val (firstTap, _) = GestureStateMachine.process(tracking, touch(GestureAction.UP, 1020L), config, geometry)
        fun checkInterruption(label: String, vararg events: GestureEvent) {
            var snapshot = firstTap
            for (e in events) {
                val (next, commands) = GestureStateMachine.process(snapshot, e, config, geometry)
                assertTrue(label, commands.none { it is GestureCommand.TriggerDoubleTap })
                snapshot = next
            }
            val time = events.last().eventTime + 30L
            val (down, _) = GestureStateMachine.process(snapshot, touch(GestureAction.DOWN, time), config, geometry)
            val (_, commands) = GestureStateMachine.process(down, touch(GestureAction.UP, time + 20L), config, geometry)
            assertEquals(label, listOf(GestureCommand.Reset), commands)
        }
        val down = touch(GestureAction.DOWN, 1050L)
        checkInterruption("missing up", down)
        checkInterruption("cancel", down, touch(GestureAction.CANCEL, 1070L))
        checkInterruption("hold", down, touch(GestureAction.UP, 1800L))
        checkInterruption("timeout", down, touch(GestureAction.UP, 5050L))
        checkInterruption("drag", down.copy(x = 220f), touch(GestureAction.UP, 1070L))
        checkInterruption("slide", down, touch(GestureAction.MOVE, 1060L, 500f), touch(GestureAction.UP, 1070L, 500f))
    }

    @Test
    fun longPress_triggersForSlowHold() {
        val down = event(GestureAction.DOWN, x = 300f, y = 10f, eventTime = 0L)
        val (s1, _) = GestureStateMachine.process(GestureSnapshot(), down, config, geometry)
        val up = event(GestureAction.UP, x = 300f, y = 10f, eventTime = 2000L)
        val (_, c) = GestureStateMachine.process(s1, up, config, geometry)
        assertTrue(c.any { it is GestureCommand.TriggerLongPress })
    }

    @Test
    fun newDownResetsOldGesture() {
        val down1 = event(GestureAction.DOWN, x = 100f, y = 10f, eventTime = 0L)
        val (s1, _) = GestureStateMachine.process(GestureSnapshot(), down1, config, geometry)
        val down2 = event(GestureAction.DOWN, x = 500f, y = 10f, eventTime = 50L)
        val (s2, c) = GestureStateMachine.process(s1, down2, config, geometry)
        assertEquals(GestureState.TRACKING, s2.state)
        assertEquals(500f, s2.session.startX)
        assertEquals(GestureCommand.BeginTracking, c.single())
    }

    @Test
    fun controlCenterBelowStatusBar_doesNotTrack() {
        val down = event(
            GestureAction.DOWN,
            x = 100f,
            y = 200f,
            eventTime = 0L,
            entry = GestureEntry.CONTROL_CENTER_TOUCH,
        )
        val (s, c) = GestureStateMachine.process(GestureSnapshot(), down, config, geometry)
        assertEquals(GestureState.IDLE, s.state)
        assertEquals(GestureCommand.PassThrough, c.single())
    }

    private fun List<GestureCommand>.single(): GestureCommand {
        assertEquals(1, size)
        return first()
    }
}
