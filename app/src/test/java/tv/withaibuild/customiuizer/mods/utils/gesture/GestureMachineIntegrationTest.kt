package tv.withaibuild.customiuizer.mods.utils.gesture

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DisplayManagerStub(var currentBrightness: Float = 0.5f) {
    val temporaryCalls = mutableListOf<Pair<Int, Float>>()
    val commitCalls = mutableListOf<Pair<Int, Float>>()

    fun getBrightness(displayId: Int): Float = currentBrightness
    fun setTemporaryBrightness(displayId: Int, value: Float) { temporaryCalls.add(displayId to value) }
    fun setBrightness(displayId: Int, value: Float) { commitCalls.add(displayId to value) }
}

class GestureMachineIntegrationTest {

    private val dummyContext = Any()

    private val config = GestureConfig(
        singleAction = 2,
        brightnessSensitivityFactor = 0.618f,
        volumeSensitivityFactor = 1.0f,
    )

    private fun machineWith(
        stub: DisplayManagerStub,
        executor: StatusBarGestureEffectExecutor = StatusBarGestureEffectExecutor(),
        displayId: Int = 0,
    ): Pair<GestureMachine, DisplayManagerStub> {
        val deps = GestureDependencies(
            ownerId = 1,
            classLoaderIdentity = "integration",
            displayManager = stub,
            displayId = displayId,
            minimumBacklight = 0.0f,
            maximumBacklight = 1.0f,
            audioManager = null,
            statusBarHeight = 80,
            screenWidth = 1080,
            density = 3.0f,
            getBrightnessMethod = DisplayManagerStub::class.java.getMethod("getBrightness", Int::class.java),
            setTemporaryBrightnessMethod = DisplayManagerStub::class.java.getMethod(
                "setTemporaryBrightness",
                Int::class.java,
                Float::class.javaPrimitiveType,
            ),
            setBrightnessMethod = DisplayManagerStub::class.java.getMethod(
                "setBrightness",
                Int::class.java,
                Float::class.javaPrimitiveType,
            ),
        )

        val m = GestureMachine(
            classLoaderIdentity = "integration",
            configResolver = { config },
            depsResolver = object : GestureDependenciesResolver {
                override fun prepare(
                    ownerId: Int,
                    classLoaderIdentity: String,
                    context: Any,
                ): GestureDependenciesResult = GestureDependenciesResult.Ready(deps.copy(ownerId = ownerId))
            },
            effectExecutor = executor,
        )
        return m to stub
    }

    private fun event(
        action: Int,
        x: Float,
        eventTime: Long,
        downTime: Long = 0L,
    ) = GestureEvent(
        entry = GestureEntry.STATUS_BAR_TOUCH,
        actionMasked = action,
        downTime = downTime,
        eventTime = eventTime,
        x = x,
        y = 10f,
        pointerCount = 1,
        ownerId = 1,
    )

    @Test
    fun returningToStartReleasesThePreviewWithoutOverwritingTheSetting() {
        val (m, stub) = machineWith(DisplayManagerStub())
        m.prepare(1, dummyContext)
        m.dispatch(event(GestureAction.DOWN, 100f, 0L), dummyContext)
        m.dispatch(event(GestureAction.MOVE, 300f, 50L), dummyContext)
        m.dispatch(event(GestureAction.MOVE, 100f, 60L), dummyContext)
        m.dispatch(event(GestureAction.UP, 100f, 100L), dummyContext)

        assertEquals(3, stub.temporaryCalls.size)
        assertEquals(0.5f, stub.temporaryCalls[1].second, 0f)
        assertTrue(stub.temporaryCalls.last().second.isNaN())
        assertTrue(stub.commitCalls.isEmpty())
    }

    @Test
    fun cappedSlideClearsTheOverrideAndAnOrdinaryTapLeavesNoDisplayWrites() {
        val (m, stub) = machineWith(DisplayManagerStub(1f))
        m.prepare(1, dummyContext)
        m.dispatch(event(GestureAction.DOWN, 100f, 0L), dummyContext)
        m.dispatch(event(GestureAction.MOVE, 300f, 50L), dummyContext)
        m.dispatch(event(GestureAction.MOVE, 500f, 60L), dummyContext)
        m.dispatch(event(GestureAction.UP, 500f, 100L), dummyContext)
        m.dispatch(event(GestureAction.DOWN, 100f, 200L, 200L), dummyContext)
        m.dispatch(event(GestureAction.UP, 100f, 230L, 200L), dummyContext)
        assertEquals(2, stub.temporaryCalls.size)
        assertEquals(1f, stub.temporaryCalls.first().second, 0f)
        assertTrue(stub.temporaryCalls.last().second.isNaN())
        assertTrue(stub.commitCalls.isEmpty())
    }

    @Test
    fun abandonedSlideReleasesExactlyOneTemporaryOverride() {
        fun checkRelease(interrupt: (GestureMachine) -> Unit) {
            val (m, stub) = machineWith(DisplayManagerStub())
            m.prepare(1, dummyContext)
            m.dispatch(event(GestureAction.DOWN, 100f, 0L), dummyContext)
            m.dispatch(event(GestureAction.MOVE, 300f, 50L), dummyContext)
            interrupt(m)
            assertEquals(2, stub.temporaryCalls.size)
            assertTrue(stub.temporaryCalls.last().second.isNaN())
            m.clear()
            assertEquals(2, stub.temporaryCalls.size)
            assertTrue(stub.commitCalls.isEmpty())
        }
        checkRelease { it.dispatch(event(GestureAction.CANCEL, 300f, 60L), dummyContext) }
        checkRelease { it.dispatch(event(GestureAction.MOVE, 300f, 60L).copy(y = 120f), dummyContext) }
        checkRelease { it.dispatch(event(GestureAction.DOWN, 300f, 60L, 60L), dummyContext) }
        checkRelease { it.clear(1) }
        checkRelease { it.clear() }
    }

    @Test
    fun clearingAnOldOwnerCannotResetANewerPreviewOrAnotherDisplay() {
        val executor = StatusBarGestureEffectExecutor()
        val stub = DisplayManagerStub()
        fun slide(owner: Int, display: Int): GestureMachine {
            val (m, _) = machineWith(stub, executor, display)
            m.prepare(owner, dummyContext)
            m.dispatch(event(GestureAction.DOWN, 100f, 0L).copy(ownerId = owner), dummyContext)
            m.dispatch(event(GestureAction.MOVE, 300f, 50L).copy(ownerId = owner), dummyContext)
            return m
        }
        val old = slide(1, 0)
        val current = slide(2, 0)
        val other = slide(3, 1)
        old.clear()
        assertTrue(stub.temporaryCalls.none { it.second.isNaN() })
        other.clear()
        current.clear()
        assertEquals(listOf(1, 0), stub.temporaryCalls.filter { it.second.isNaN() }.map { it.first })
        assertTrue(stub.commitCalls.isEmpty())
    }

    @Test
    fun lateReleaseCannotCommitAfterAnotherOwnerFinishesOnTheSameDisplay() {
        for (terminal in listOf(GestureAction.UP, GestureAction.CANCEL)) {
            val executor = StatusBarGestureEffectExecutor()
            val stub = DisplayManagerStub()
            val old = machineWith(stub, executor).first
            val newer = machineWith(stub, executor).first
            old.prepare(1, dummyContext)
            old.dispatch(event(GestureAction.DOWN, 100f, 0L), dummyContext)
            old.dispatch(event(GestureAction.MOVE, 300f, 10L), dummyContext)
            newer.prepare(2, dummyContext)
            fun second(action: Int, x: Float, time: Long) =
                newer.dispatch(event(action, x, time, 20L).copy(ownerId = 2, entry = GestureEntry.CONTROL_CENTER_TOUCH), dummyContext)
            second(GestureAction.DOWN, 100f, 20L)
            second(GestureAction.MOVE, 500f, 30L)
            val latest = stub.temporaryCalls.last()
            second(terminal, 500f, 40L)
            old.dispatch(event(GestureAction.UP, 300f, 50L), dummyContext)
            assertEquals(if (terminal == GestureAction.UP) listOf(latest) else emptyList(), stub.commitCalls)
            old.dispatch(event(GestureAction.DOWN, 100f, 60L, 60L), dummyContext)
            old.dispatch(event(GestureAction.MOVE, 400f, 70L, 60L), dummyContext)
            old.dispatch(event(GestureAction.UP, 400f, 80L, 60L), dummyContext)
            assertEquals(stub.temporaryCalls.last(), stub.commitCalls.last())
        }
    }

    @Test
    fun duplicateBrightnessValueIsSkipped() {
        val stub = DisplayManagerStub(0.5f)
        val (m, _) = machineWith(stub)

        m.prepare(1, dummyContext)
        m.dispatch(event(GestureAction.DOWN, x = 100f, eventTime = 0L), dummyContext)
        m.dispatch(event(GestureAction.MOVE, x = 300f, eventTime = 50L), dummyContext)
        m.dispatch(event(GestureAction.MOVE, x = 300f, eventTime = 60L), dummyContext)
        m.dispatch(event(GestureAction.UP, x = 300f, eventTime = 100L), dummyContext)

        assertEquals(1, stub.temporaryCalls.size)
        assertEquals(1, stub.commitCalls.size)
    }

    @Test
    fun realExecutorCommitsLatestBrightness() {
        val stub = DisplayManagerStub(0.5f)
        val (m, _) = machineWith(stub)

        m.prepare(1, dummyContext)
        m.dispatch(event(GestureAction.DOWN, x = 100f, eventTime = 0L), dummyContext)
        m.dispatch(event(GestureAction.MOVE, x = 300f, eventTime = 50L), dummyContext)
        m.dispatch(event(GestureAction.MOVE, x = 500f, eventTime = 60L), dummyContext)
        m.dispatch(event(GestureAction.UP, x = 500f, eventTime = 100L), dummyContext)

        val lastTemp = stub.temporaryCalls.last().second
        val commit = stub.commitCalls.single().second
        assertEquals(lastTemp, commit, 0.0001f)
    }
}
