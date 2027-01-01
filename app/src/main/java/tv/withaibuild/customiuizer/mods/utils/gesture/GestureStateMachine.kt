package tv.withaibuild.customiuizer.mods.utils.gesture

import kotlin.math.abs

/**
 * Pure, Android-free state machine for status bar / control center gestures.
 *
 * The function is side-effect free: it consumes an immutable snapshot and event and returns
 * the next snapshot plus a list of commands.  No Android types, no reflection and no
 * preference access are used inside this class.
 */
object GestureStateMachine {

    private val CMD_PASS_THROUGH = listOf(GestureCommand.PassThrough)
    private val CMD_BEGIN_TRACKING = listOf(GestureCommand.BeginTracking)
    private val CMD_RESET = listOf(GestureCommand.Reset)

    /**
     * State transition for a single event.
     */
    fun process(
        snapshot: GestureSnapshot,
        event: GestureEvent,
        config: GestureConfig,
        geometry: GestureGeometry,
    ): Pair<GestureSnapshot, List<GestureCommand>> {
        return when (event.actionMasked) {
            GestureAction.DOWN -> handleDown(snapshot, event, geometry)
            GestureAction.MOVE -> handleMove(snapshot, event, config, geometry)
            GestureAction.UP -> handleUp(snapshot, event, config, geometry)
            GestureAction.CANCEL -> handleCancel(snapshot)
            GestureAction.POINTER_DOWN -> handlePointerDown(snapshot, event)
            GestureAction.POINTER_UP -> handlePointerUp(snapshot, event)
            else -> snapshot to CMD_PASS_THROUGH
        }
    }

    internal fun canStart(event: GestureEvent, statusBarHeight: Int): Boolean =
        event.entry != GestureEntry.CONTROL_CENTER_TOUCH || event.y <= statusBarHeight

    private fun handleDown(
        snapshot: GestureSnapshot,
        event: GestureEvent,
        geometry: GestureGeometry,
    ): Pair<GestureSnapshot, List<GestureCommand>> {
        if (!canStart(event, geometry.statusBarHeight)) {
            return GestureSnapshot(GestureState.IDLE) to CMD_PASS_THROUGH
        }

        val nextSession = GestureSession(
            startX = event.x,
            startY = event.y,
            startTime = event.eventTime,
            startPointerCount = event.activePointerCount,
            startBrightnessRatio = if (geometry.currentBrightness.isFinite()) geometry.currentBrightness else -1f,
            lastTouchX = snapshot.session.lastTouchX,
            lastTouchTime = if (snapshot.state == GestureState.IDLE) snapshot.session.lastTouchTime else -1L,
            currentBrightnessRatio = -1f,
        )
        return GestureSnapshot(GestureState.TRACKING, nextSession) to CMD_BEGIN_TRACKING
    }

    private fun handleMove(
        snapshot: GestureSnapshot,
        event: GestureEvent,
        config: GestureConfig,
        geometry: GestureGeometry,
    ): Pair<GestureSnapshot, List<GestureCommand>> {
        val session = snapshot.session
        if (snapshot.state == GestureState.IDLE) return snapshot to emptyList()

        if (event.y - session.startY > geometry.statusBarHeight) {
            return GestureSnapshot(GestureState.IDLE) to CMD_RESET
        }

        val delta = event.x - session.startX
        // After sliding, returning to the original X must undo the previous temporary value.
        if (delta == 0f && snapshot.state != GestureState.SLIDING_BRIGHTNESS) return snapshot to emptyList()

        val width = geometry.screenWidth.toFloat()
        val threshold = width / 10f
        val wasSliding = snapshot.state == GestureState.SLIDING_BRIGHTNESS || snapshot.state == GestureState.SLIDING_VOLUME

        val effectiveAction = if (session.startPointerCount >= 2) config.dualAction else config.singleAction

        if (!wasSliding && abs(delta) > threshold) {
            val nextState = when (effectiveAction) {
                2 -> GestureState.SLIDING_BRIGHTNESS
                3 -> GestureState.SLIDING_VOLUME
                else -> GestureState.TRACKING
            }
            if (nextState == GestureState.SLIDING_BRIGHTNESS && session.startBrightnessRatio < 0f) {
                return snapshot to emptyList()
            }
            if (nextState == snapshot.state) return snapshot to emptyList()
            val (nextSnapshot, commands) = handleMove(GestureSnapshot(nextState, session), event, config, geometry)
            return nextSnapshot to commands
        }

        return when (snapshot.state) {
            GestureState.SLIDING_BRIGHTNESS -> computeBrightness(snapshot, event, config, geometry, session)
            GestureState.SLIDING_VOLUME -> computeVolume(snapshot, event, config, geometry, session)
            else -> snapshot to emptyList()
        }
    }

    private fun computeBrightness(
        snapshot: GestureSnapshot,
        event: GestureEvent,
        config: GestureConfig,
        geometry: GestureGeometry,
        session: GestureSession,
    ): Pair<GestureSnapshot, List<GestureCommand>> {
        if (session.startBrightnessRatio < 0f) {
            return snapshot to emptyList()
        }
        val delta = event.x - session.startX
        val ratio = delta / geometry.screenWidth * config.brightnessSensitivityFactor
        var next = session.startBrightnessRatio + ratio
        next = next.coerceIn(geometry.minBacklight, geometry.maxBacklight)
        if (next == session.currentBrightnessRatio) return snapshot to emptyList()
        val nextSession = session.copy(currentBrightnessRatio = next)
        return GestureSnapshot(GestureState.SLIDING_BRIGHTNESS, nextSession) to
            listOf(GestureCommand.ApplyTemporaryBrightness(next))
    }

    private fun computeVolume(
        snapshot: GestureSnapshot,
        event: GestureEvent,
        config: GestureConfig,
        geometry: GestureGeometry,
        session: GestureSession,
    ): Pair<GestureSnapshot, List<GestureCommand>> {
        val delta = event.x - session.startX
        val threshold = geometry.screenWidth /
            (config.volumeSensitivityFactor * 20f * geometry.density)
        if (abs(delta) < threshold) return snapshot to emptyList()

        val raise = delta > 0
        val nextSession = session.copy(startX = event.x)
        return GestureSnapshot(GestureState.SLIDING_VOLUME, nextSession) to
            listOf(GestureCommand.AdjustVolume(raise))
    }

    private fun handleUp(
        snapshot: GestureSnapshot,
        event: GestureEvent,
        config: GestureConfig,
        geometry: GestureGeometry,
    ): Pair<GestureSnapshot, List<GestureCommand>> {
        if (snapshot.state == GestureState.IDLE) {
            return snapshot to emptyList()
        }

        val session = snapshot.session
        val commands = mutableListOf<GestureCommand>()

        if (snapshot.state == GestureState.SLIDING_BRIGHTNESS &&
            session.currentBrightnessRatio >= 0f && session.currentBrightnessRatio != session.startBrightnessRatio
        ) {
            commands.add(GestureCommand.CommitBrightness(session.currentBrightnessRatio))
        }

        var pendingTap = false
        if (snapshot.state == GestureState.TRACKING && abs(event.x - session.startX) < 80f) {
            val duration = event.eventTime - session.startTime
            val touchDelta = event.eventTime - session.lastTouchTime
            val touchXDelta = abs(event.x - session.lastTouchX)
            if (session.lastTouchTime >= 0L && touchDelta in 1..249 && touchXDelta < 80f) {
                val position = when {
                    event.x * 5f < geometry.screenWidth -> DoubleTapPosition.LEFT
                    event.x > geometry.screenWidth * 0.8f -> DoubleTapPosition.RIGHT
                    else -> DoubleTapPosition.CENTER
                }
                val actionId = when (position) {
                    DoubleTapPosition.LEFT -> config.doubleTapLeftAction
                    DoubleTapPosition.CENTER -> config.doubleTapAction
                    DoubleTapPosition.RIGHT -> config.doubleTapRightAction
                }
                commands.add(GestureCommand.TriggerDoubleTap(position, actionId))
            } else if (duration in 601..3999) {
                commands.add(GestureCommand.TriggerLongPress(config.longPressAction))
            } else {
                pendingTap = duration in 0..600
            }
        }

        commands.add(GestureCommand.Reset)

        val nextSession = GestureSession(
            startPointerCount = event.activePointerCount,
            lastTouchX = if (pendingTap) event.x else 0f,
            lastTouchTime = if (pendingTap) event.eventTime else -1L,
        )
        return GestureSnapshot(GestureState.IDLE, nextSession) to commands
    }

    private fun handleCancel(snapshot: GestureSnapshot): Pair<GestureSnapshot, List<GestureCommand>> {
        return snapshot.copy(state = GestureState.IDLE, session = GestureSession()) to CMD_RESET
    }

    private fun handlePointerDown(snapshot: GestureSnapshot, event: GestureEvent): Pair<GestureSnapshot, List<GestureCommand>> {
        if (snapshot.state == GestureState.IDLE) return snapshot to emptyList()
        val nextSession = snapshot.session.copy(startPointerCount = event.activePointerCount)
        return snapshot.copy(session = nextSession) to emptyList()
    }

    private fun handlePointerUp(snapshot: GestureSnapshot, event: GestureEvent): Pair<GestureSnapshot, List<GestureCommand>> {
        if (snapshot.state == GestureState.IDLE) return snapshot to emptyList()
        val nextSession = snapshot.session.copy(startPointerCount = event.activePointerCount)
        return snapshot.copy(session = nextSession) to emptyList()
    }
}
