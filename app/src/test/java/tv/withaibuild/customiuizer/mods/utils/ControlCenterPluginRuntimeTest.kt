package tv.withaibuild.customiuizer.mods.utils

import android.view.View
import android.content.pm.ApplicationInfo
import io.github.libxposed.api.XposedInterface
import org.junit.After
import org.junit.Before
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import tv.withaibuild.customiuizer.mods.utils.HookerClassHelper.BeforeHookCallback
import tv.withaibuild.customiuizer.mods.utils.HookerClassHelper.MethodHook
import tv.withaibuild.customiuizer.mods.utils.gesture.GestureAction
import tv.withaibuild.customiuizer.mods.utils.gesture.GestureConfig
import tv.withaibuild.customiuizer.mods.utils.gesture.GestureConfigPublisher
import tv.withaibuild.customiuizer.mods.utils.gesture.GestureDependencies
import tv.withaibuild.customiuizer.mods.utils.gesture.GestureDependenciesResolver
import tv.withaibuild.customiuizer.mods.utils.gesture.GestureDependenciesResult
import tv.withaibuild.customiuizer.mods.utils.gesture.GestureEffectExecutor
import tv.withaibuild.customiuizer.mods.utils.gesture.GestureEntry
import tv.withaibuild.customiuizer.mods.utils.gesture.GestureEvent
import tv.withaibuild.customiuizer.mods.utils.gesture.GestureMachine
import tv.withaibuild.customiuizer.mods.utils.gesture.GestureState
import tv.withaibuild.customiuizer.mods.utils.gesture.PhysicalGestureArbiter
import java.lang.reflect.Executable
import java.util.ArrayList

class ControlCenterPluginRuntimeTest {

    private lateinit var engine: TestableEngine

    @Before
    fun setUp() {
        engine = TestableEngine()
    }

    @After
    fun tearDown() {
        engine.clear()
    }

    @Test
    fun sameLoaderIsIdempotent() {
        val loader = testLoader

        engine.bind(loader)
        val first = engine.runtimeHolder().activeRuntime()
        val firstResult = engine.bind(loader)
        val second = engine.runtimeHolder().activeRuntime()

        assertSame(first, second)
        assertTrue(firstResult is ControlCenterBindResult.AlreadyInstalled)
    }

    @Test
    fun reentryDuringPluginInstallationKeepsOneRuntimeAndLease() {
        var nested: ControlCenterBindResult? = null
        var lease: RuntimeLease? = null
        var runtime: Any? = null
        engine.installPluginHooksAction = { loader ->
            if (engine.installPluginCalls == 1) {
                lease = engine.activeLease()
                runtime = engine.runtimeHolder().activeRuntime()
                nested = engine.bind(loader)
            }
        }

        assertTrue(engine.bind(testLoader) is ControlCenterBindResult.Installed)
        assertTrue(nested is ControlCenterBindResult.AlreadyInstalled)
        assertEquals(1, engine.installPluginCalls)
        assertEquals(1, engine.installGestureCalls)
        assertSame(lease, engine.activeLease())
        assertTrue(requireNotNull(lease).active)
        assertSame(runtime, engine.runtimeHolder().activeRuntime())
    }

    @Test
    fun clearDuringPluginInstallationCannotPublishAnInvalidLease() {
        engine.installPluginHooksAction = { engine.clear() }

        assertTrue(engine.bind(testLoader) is ControlCenterBindResult.NoRetry)
        assertNull(engine.activeLoader())
        assertNull(engine.runtimeHolder().activeRuntime())
        assertFalse(requireNotNull(engine.activeLease()).active)
        assertEquals(InstallState.IDLE, engine.installState())

        engine.installPluginHooksAction = null
        assertTrue(engine.bind(newIsolatedClassLoader()) is ControlCenterBindResult.Installed)
        assertTrue(requireNotNull(engine.activeLease()).active)
    }

    @Test
    fun retiredLoadersCannotAccumulateUnscopedPluginHooks() {
        val first = newIsolatedClassLoader()
        val replacement = newIsolatedClassLoader()
        assertTrue(engine.bind(first) is ControlCenterBindResult.Installed)
        engine.clear()
        assertTrue(engine.bind(first) is ControlCenterBindResult.NoRetry)
        assertEquals(1, engine.installPluginCalls)

        assertTrue(engine.bind(replacement) is ControlCenterBindResult.Installed)
        val lease = engine.activeLease()
        val runtime = engine.runtimeHolder().activeRuntime()
        assertTrue(engine.bind(first) is ControlCenterBindResult.NoRetry)
        assertEquals(2, engine.installPluginCalls)
        assertSame(replacement, engine.activeLoader())
        assertSame(lease, engine.activeLease())
        assertTrue(requireNotNull(lease).active)
        assertSame(runtime, engine.runtimeHolder().activeRuntime())
    }

    @Test
    fun clearDuringGestureInstallationReleasesTheLateRuntimeAndSkipsUiHooks() {
        engine.installGestureAction = { engine.clear() }
        assertTrue(engine.bind(testLoader) is ControlCenterBindResult.NoRetry)
        assertEquals(0, engine.installPluginCalls)
        assertNull(engine.activeLoader())
        assertNull(engine.runtimeHolder().activeRuntime())
        assertFalse(requireNotNull(engine.activeLease()).active)
        assertEquals(0, engine.arbiter().heldTokenCount())
    }

    @Test
    fun newLoaderClearsOldMachine() {
        val loader1 = newIsolatedClassLoader()
        val loader2 = newIsolatedClassLoader()

        engine.bind(loader1)
        val first = engine.runtimeHolder().activeRuntime()

        engine.bind(loader2)
        val second = engine.runtimeHolder().activeRuntime()

        assertNotSame(first, second)
        assertSame(loader2, second?.classLoader)
    }

    @Test
    fun newLoaderReleasesOldLoaderReference() {
        val loader1 = newIsolatedClassLoader()
        val loader2 = newIsolatedClassLoader()

        engine.bind(loader1)
        engine.bind(loader2)

        assertSame(loader2, engine.activeLoader())
    }

    @Test
    fun pluginLifecycleDoesNotCancelStatusBarGesture() {
        val statusBar = newPreparedGestureMachine(engine.arbiter())
        val event = down(1, 1000L).copy(entry = GestureEntry.STATUS_BAR_TOUCH)
        statusBar.prepare(1, Any())
        statusBar.dispatch(event, Any())
        val before = statusBar.snapshot(1)

        fun assertStatusBarStillOwnsGesture() {
            assertEquals(1, engine.arbiter().tokensForOwner(1))
            assertEquals(before, statusBar.snapshot(1))
        }

        engine.bind(newIsolatedClassLoader())
        assertStatusBarStillOwnsGesture()
        engine.bind(newIsolatedClassLoader())
        assertStatusBarStillOwnsGesture()
        engine.installPluginHooksFailure = IllegalStateException("partial replacement")
        assertTrue(engine.bind(newIsolatedClassLoader()) is ControlCenterBindResult.Failed)
        assertStatusBarStillOwnsGesture()
        engine.clear()
        assertStatusBarStillOwnsGesture()

        statusBar.dispatch(event.copy(actionMasked = GestureAction.UP, eventTime = 1100L), Any())
        assertEquals(GestureState.IDLE, statusBar.snapshot(1).state)
        assertEquals(0, engine.arbiter().heldTokenCount())
    }

    @Test
    fun explicitClearNullsAllReferences() {
        val loader = testLoader

        engine.bind(loader)
        engine.clear()

        assertNull(engine.activeLoader())
        assertNull(engine.runtimeHolder().activeRuntime())
        assertEquals(0, engine.arbiter().heldTokenCount())
        assertFalse(engine.activeLease()!!.active)
    }

    @Test
    fun createPluginHookInstalledOnlyOnce() {
        var hookCount = 0
        engine.installCreatePluginHookCapture = { _, _ ->
            if (++hookCount == 1) engine.hookIfNeeded(testLoader)
        }

        engine.hookIfNeeded(testLoader)
        engine.hookIfNeeded(testLoader)

        assertEquals(1, hookCount)
    }

    @Test(expected = OutOfMemoryError::class)
    fun fatalInstallFailureDoesNotPublishHalfState() {
        val loader = testLoader
        engine.installPluginHooksFailure = OutOfMemoryError("fatal install")

        try {
            engine.bind(loader)
        } finally {
            assertNull(engine.activeLoader())
            assertNull(engine.runtimeHolder().activeRuntime())
        }
    }

    @Test
    fun wrappedFatalPluginFailureDoesNotPublishHalfState() {
        val fatal = InternalError("injected")
        engine.installPluginHooksFailure = java.lang.reflect.InvocationTargetException(fatal)
        assertSame(fatal, org.junit.Assert.assertThrows(InternalError::class.java) { engine.bind(testLoader) })
        assertNull(engine.activeLoader())
        assertNull(engine.runtimeHolder().activeRuntime())
    }

    @Test
    fun wrappedFatalCreatePluginFailurePropagates() {
        val fatal = ThreadDeath()
        engine.installCreatePluginHookFailure = java.util.concurrent.ExecutionException(fatal)
        assertSame(fatal, org.junit.Assert.assertThrows(ThreadDeath::class.java) { engine.hookIfNeeded(testLoader) })
    }

    @Test
    fun ordinaryPartialFailureIsNotSilent() {
        val loader = testLoader
        val failure = RuntimeException("partial install")
        engine.installPluginHooksFailure = failure

        val result = engine.bind(loader)

        assertTrue(result is ControlCenterBindResult.Failed)
        assertEquals(failure, (result as ControlCenterBindResult.Failed).reason)
        assertEquals(InstallState.FAILED_PARTIAL, engine.installState())
        assertSame(failure, engine.lastFailure())
    }

    @Test
    fun sameLoaderDoesNotRetryAfterFailedPartial() {
        val loader = testLoader
        engine.installPluginHooksFailure = RuntimeException("partial install")

        val first = engine.bind(loader)
        assertTrue(first is ControlCenterBindResult.Failed)

        val second = engine.bind(loader)
        assertTrue(second is ControlCenterBindResult.NoRetry)

        assertEquals(1, engine.installPluginCalls)
    }

    @Test
    fun newLoaderCanStartNewTransaction() {
        val loader1 = newIsolatedClassLoader()
        val loader2 = newIsolatedClassLoader()

        engine.installPluginHooksFailure = RuntimeException("partial install")

        val first = engine.bind(loader1)
        assertTrue(first is ControlCenterBindResult.Failed)

        engine.installPluginHooksFailure = null
        val second = engine.bind(loader2)

        assertTrue(second is ControlCenterBindResult.Installed)
        assertSame(loader2, engine.activeLoader())
        assertEquals(InstallState.INSTALLED, engine.installState())
    }

    @Test
    fun createPluginCallbackRecoversWithANewLoaderAfterPartialFailure() {
        var installed: MethodHook? = null
        engine.installCreatePluginHookCapture = { _, hook -> installed = hook }
        engine.hookIfNeeded(testLoader)
        val loader1 = newIsolatedClassLoader()
        val loader2 = newIsolatedClassLoader()
        engine.installPluginHooksFailure = IllegalStateException("partial install")
        val hook = requireNotNull(installed)
        hook.beforeHook(fakeBeforeHookCallback(thisObject = PluginFactory(loader1)))
        assertEquals(InstallState.FAILED_PARTIAL, engine.installState())

        engine.installPluginHooksFailure = null
        hook.beforeHook(fakeBeforeHookCallback(thisObject = PluginFactory(loader1)))
        assertEquals("partially installed hooks must not be installed twice", 1, engine.installPluginCalls)
        hook.beforeHook(fakeBeforeHookCallback(thisObject = PluginFactory(loader2)))
        assertSame(loader2, engine.activeLoader())
        assertEquals(InstallState.INSTALLED, engine.installState())
        assertEquals(2, engine.installPluginCalls)
    }

    @Test
    fun clearInvalidatesLeaseAndCallbackNoOps() {
        var pluginHookCalls = 0
        var capturedHook: MethodHook? = null
        engine.installPluginHooksAction = { pluginHookCalls++ }
        engine.installCreatePluginHookCapture = { _, hook ->
            capturedHook = hook
        }

        engine.hookIfNeeded(testLoader)
        engine.bind(testLoader)
        assertEquals(1, pluginHookCalls)

        engine.clear()

        val hook = capturedHook ?: error("createPlugin hook was not installed")
        val callback = fakeBeforeHookCallback(thisObject = Any(), args = arrayOf(Any(), true))
        hook.beforeHook(callback)

        // The stale hook must not trigger a new bind after clear().
        assertEquals(1, pluginHookCalls)
        assertNull(engine.activeLoader())
    }

    @Test
    fun installHooksSuccessButInstallPluginHooksFailsDoesNotRepeatInstall() {
        val loader = testLoader
        val failure = IllegalStateException("unsupported volume styling member")
        var prepared: Any? = null
        engine.installPluginHooksAction = { prepared = engine.runtimeHolder().activeRuntime() }
        engine.installPluginHooksFailure = failure

        val result = engine.bind(loader)

        assertTrue(result is ControlCenterBindResult.Failed)
        assertSame(failure, (result as ControlCenterBindResult.Failed).reason)
        assertNotNull(prepared)
        assertSame(prepared, engine.runtimeHolder().activeRuntime())
        val lease = requireNotNull(engine.activeLease())
        assertTrue(lease.active)
        assertTrue(engine.bind(loader) is ControlCenterBindResult.NoRetry)
        assertSame(lease, engine.activeLease())
        assertSame(prepared, engine.runtimeHolder().activeRuntime())
        assertEquals(1, engine.installGestureCalls)
        assertEquals(1, engine.installPluginCalls)
        assertEquals(InstallState.FAILED_PARTIAL, engine.installState())
    }

    @Test
    fun missingGestureCapabilityKeepsIndependentUiAndDoesNotPublishRuntime() {
        val failure = NoSuchMethodException("unsupported gesture ABI")
        engine.installGestureFailure = failure

        val result = engine.bind(testLoader) as ControlCenterBindResult.Failed

        assertSame(failure, result.reason)
        assertEquals(1, engine.installPluginCalls)
        assertNull(engine.runtimeHolder().activeRuntime())
        assertFalse(requireNotNull(engine.activeLease()).active)
        assertEquals(InstallState.FAILED_PARTIAL, engine.installState())
        assertTrue(engine.bind(testLoader) is ControlCenterBindResult.NoRetry)
        assertEquals(1, engine.installGestureCalls)
        assertEquals(1, engine.installPluginCalls)

        engine.installGestureFailure = null
        val replacement = newIsolatedClassLoader()
        assertTrue(engine.bind(replacement) is ControlCenterBindResult.Installed)
        assertSame(replacement, engine.runtimeHolder().activeRuntime()!!.classLoader)
        assertTrue(requireNotNull(engine.activeLease()).active)
    }

    @Test
    fun failuresInBothIndependentInstallersKeepTheFirstCauseAndBothEvidence() {
        val gestureFailure = IllegalStateException("gesture installation")
        val uiFailure = IllegalArgumentException("UI installation")
        engine.installGestureFailure = gestureFailure
        engine.installPluginHooksFailure = uiFailure

        val result = engine.bind(testLoader) as ControlCenterBindResult.Failed

        assertSame(gestureFailure, result.reason)
        assertEquals(listOf(uiFailure), result.reason.suppressed.toList())
        assertNull(engine.runtimeHolder().activeRuntime())
        assertEquals(1, engine.installPluginCalls)
    }

    @Test
    fun fatalGestureFailureSkipsUiAndReleasesTheLease() {
        val fatal = OutOfMemoryError("gesture installation")
        engine.installGestureFailure = java.lang.reflect.InvocationTargetException(fatal)

        assertSame(fatal, org.junit.Assert.assertThrows(OutOfMemoryError::class.java) { engine.bind(testLoader) })
        assertEquals(0, engine.installPluginCalls)
        assertNull(engine.runtimeHolder().activeRuntime())
        assertNull(engine.activeLoader())
        assertFalse(requireNotNull(engine.activeLease()).active)
    }

    @Test
    fun hookIfNeededOrdinaryFailureSetsFailedPartial() {
        val failure = RuntimeException("hook install failed")
        engine.installCreatePluginHookFailure = failure

        engine.hookIfNeeded(testLoader)

        assertEquals(InstallState.FAILED_PARTIAL, engine.installState())
        assertSame(failure, engine.lastFailure())
    }

    @Test(expected = OutOfMemoryError::class)
    fun hookIfNeededFatalFailureRethrows() {
        engine.installCreatePluginHookFailure = OutOfMemoryError("fatal")
        engine.hookIfNeeded(testLoader)
    }

    @Test
    fun handleMotionEventGuardsArgsAndTypes() {
        val machine = newGestureMachine()
        val lease = RuntimeLease()
        val hooks = engine.createControlCenterGestureHooks(
            machine,
            lease,
        ) { error("State must not be read for invalid arguments") }

        // No args.
        hooks.handleMotionEvent.beforeHook(fakeBeforeHookCallback(args = arrayOf()))
        // Missing second arg.
        hooks.handleMotionEvent.beforeHook(fakeBeforeHookCallback(args = arrayOf(Any())))
        // First arg wrong type, second arg boolean true.
        hooks.handleMotionEvent.beforeHook(fakeBeforeHookCallback(args = arrayOf(Any(), true)))
        // Second arg boolean true must short-circuit.
        hooks.handleMotionEvent.beforeHook(fakeBeforeHookCallback(args = arrayOf(Any(), true)))
        // Second arg wrong type (not Boolean) should not crash and continue until event cast fails.
        hooks.handleMotionEvent.beforeHook(fakeBeforeHookCallback(args = arrayOf(Any(), "not a boolean")))

        // None of the invalid cases should reach the machine.
        assertTrue(lease.active)
    }

    @Test
    fun onAttachedAndDestroyCallbacksCheckLease() {
        val machine = newGestureMachine()
        val activeLease = RuntimeLease()
        val inactiveLease = RuntimeLease().apply { invalidate() }

        val activeHooks = engine.createControlCenterGestureHooks(
            machine,
            activeLease,
        ) { error("No motion event") }
        val inactiveHooks = engine.createControlCenterGestureHooks(
            machine,
            inactiveLease,
        ) { error("No motion event") }

        // With an inactive lease, callbacks must be no-ops.
        inactiveHooks.onAttachedToWindow.beforeHook(fakeBeforeHookCallback(thisObject = Any()))
        inactiveHooks.destroy.beforeHook(fakeBeforeHookCallback(thisObject = Any()))

        // Active lease + non-View thisObject returns early.
        activeHooks.onAttachedToWindow.beforeHook(fakeBeforeHookCallback(thisObject = Any()))
        activeHooks.destroy.beforeHook(fakeBeforeHookCallback(thisObject = Any()))

        assertTrue(activeLease.active)
    }

    @Test
    fun destroyClearsOnlyItsOwnerAndReleasesItsGestureToken() {
        val arbiter = PhysicalGestureArbiter()
        val machine = newPreparedGestureMachine(arbiter)
        val hooks = engine.createControlCenterGestureHooks(machine, RuntimeLease()) { error("No motion event") }
        val view = View(null)
        val otherView = View(null)
        val owner = System.identityHashCode(view)
        val otherOwner = System.identityHashCode(otherView)
        hooks.onAttachedToWindow.beforeHook(fakeBeforeHookCallback(thisObject = view))
        hooks.onAttachedToWindow.beforeHook(fakeBeforeHookCallback(thisObject = otherView))
        machine.dispatch(down(owner, 1000L), view)
        machine.dispatch(down(otherOwner, 1001L), otherView)
        assertEquals(2, arbiter.heldTokenCount())
        val otherState = machine.snapshot(otherOwner)
        val otherConfig = machine.resolvedConfig(otherOwner)

        hooks.destroy.beforeHook(fakeBeforeHookCallback(thisObject = view))
        hooks.destroy.beforeHook(fakeBeforeHookCallback(thisObject = view))

        assertEquals(GestureState.IDLE, machine.snapshot(owner).state)
        assertNull(machine.resolvedConfig(owner))
        assertEquals(0, arbiter.tokensForOwner(owner))
        assertEquals(1, arbiter.tokensForOwner(otherOwner))
        assertEquals(otherState, machine.snapshot(otherOwner))
        assertSame(otherConfig, machine.resolvedConfig(otherOwner))
    }

    @Test
    fun staleDestroyCallbackCannotClearReplacementOwnerState() {
        val arbiter = PhysicalGestureArbiter()
        val machine = newPreparedGestureMachine(arbiter)
        val oldLease = RuntimeLease()
        val oldHooks = engine.createControlCenterGestureHooks(machine, oldLease) { error("No motion event") }
        val replacementHooks = engine.createControlCenterGestureHooks(machine, RuntimeLease()) { error("No motion event") }
        val view = View(null)
        val owner = System.identityHashCode(view)
        oldLease.invalidate()
        replacementHooks.onAttachedToWindow.beforeHook(fakeBeforeHookCallback(thisObject = view))
        machine.dispatch(down(owner, 1000L), view)
        val replacementState = machine.snapshot(owner)
        val replacementConfig = machine.resolvedConfig(owner)

        oldHooks.destroy.beforeHook(fakeBeforeHookCallback(thisObject = view))

        assertEquals(replacementState, machine.snapshot(owner))
        assertSame(replacementConfig, machine.resolvedConfig(owner))
        assertEquals(1, arbiter.tokensForOwner(owner))
        replacementHooks.destroy.beforeHook(fakeBeforeHookCallback(thisObject = view))
        assertNull(machine.resolvedConfig(owner))
        assertEquals(0, arbiter.heldTokenCount())
    }

    @Test
    fun repeatedOwnerReplacementReleasesPreparedDependenciesAndTokens() {
        val arbiter = PhysicalGestureArbiter()
        var preparations = 0
        val machine = newPreparedGestureMachine(arbiter) { preparations++ }
        val hooks = engine.createControlCenterGestureHooks(machine, RuntimeLease()) { error("No motion event") }
        val view = View(null)
        val owner = System.identityHashCode(view)

        repeat(400) { index ->
            hooks.onAttachedToWindow.beforeHook(fakeBeforeHookCallback(thisObject = view))
            machine.dispatch(down(owner, index.toLong()), view)
            assertEquals(1, arbiter.heldTokenCount())

            hooks.destroy.beforeHook(fakeBeforeHookCallback(thisObject = view))

            assertNull(machine.resolvedConfig(owner))
            assertEquals(GestureState.IDLE, machine.snapshot(owner).state)
            assertEquals(0, arbiter.heldTokenCount())
        }

        // Every replacement must resolve new dependencies rather than reuse the destroyed owner's cache.
        assertEquals(400, preparations)
    }

    private val testLoader: ClassLoader
        get() = this::class.java.classLoader!!

    private fun newIsolatedClassLoader(): ClassLoader {
        return java.net.URLClassLoader(arrayOf(), testLoader)
    }

    private fun newGestureMachine(): GestureMachine = GestureMachine(
        classLoaderIdentity = "test",
        configResolver = { GestureConfig() },
        depsResolver = object : GestureDependenciesResolver {
            override fun prepare(ownerId: Int, classLoaderIdentity: String, context: Any): GestureDependenciesResult {
                return GestureDependenciesResult.NotReady
            }
        },
        effectExecutor = GestureEffectExecutor { _, _, _, _ -> },
        arbiter = PhysicalGestureArbiter(),
    )

    private fun newPreparedGestureMachine(
        arbiter: PhysicalGestureArbiter,
        onPrepare: () -> Unit = {},
    ): GestureMachine = GestureMachine(
        classLoaderIdentity = "test",
        configResolver = { GestureConfig(singleAction = 2) },
        depsResolver = object : GestureDependenciesResolver {
            override fun prepare(ownerId: Int, classLoaderIdentity: String, context: Any): GestureDependenciesResult {
                onPrepare()
                return GestureDependenciesResult.Ready(
                    GestureDependencies(
                        ownerId = ownerId,
                        classLoaderIdentity = classLoaderIdentity,
                        displayManager = Any(),
                        displayId = 0,
                        minimumBacklight = 0f,
                        maximumBacklight = 1f,
                        audioManager = null,
                        statusBarHeight = 80,
                        screenWidth = 1080,
                        density = 1f,
                    ),
                )
            }
        },
        effectExecutor = GestureEffectExecutor { _, _, _, _ -> },
        arbiter = arbiter,
    )

    private fun down(ownerId: Int, downTime: Long): GestureEvent = GestureEvent(
        entry = GestureEntry.CONTROL_CENTER_TOUCH,
        actionMasked = GestureAction.DOWN,
        downTime = downTime,
        eventTime = downTime,
        x = 100f,
        y = 10f,
        pointerCount = 1,
        ownerId = ownerId,
    )

    private fun fakeBeforeHookCallback(
        thisObject: Any? = null,
        args: Array<Any?> = arrayOf(),
    ): BeforeHookCallback {
        val chain = object : XposedInterface.Chain {
            override fun getExecutable(): Executable = error("not used in test")
            override fun getThisObject(): Any? = thisObject
            override fun getArgs(): List<Any?> = ArrayList(args.toList())
            override fun getArg(index: Int): Any? = args[index]
            override fun proceed(): Any? = error("not used in test")
            override fun proceed(p0: Array<Any>): Any? = error("not used in test")
            override fun proceedWith(p0: Any): Any? = error("not used in test")
            override fun proceedWith(p0: Any, p1: Array<Any>): Any? = error("not used in test")
        }
        return BeforeHookCallback(chain)
    }

    private class PluginFactory(loader: ClassLoader) {
        @JvmField val mAppInfo = ApplicationInfo().apply { packageName = "miui.systemui.plugin" }
        @JvmField val mClassLoaderFactory = LoaderFactory(loader)
    }

    private class LoaderFactory(private val loader: ClassLoader) {
        fun get(): ClassLoader = loader
    }

    private open class TestableEngine : ControlCenterPluginRuntimeEngine() {
        var installPluginCalls = 0
        var installPluginHooksAction: ((ClassLoader) -> Unit)? = null
        var installPluginHooksFailure: Throwable? = null

        var installCreatePluginCalls = 0
        var installCreatePluginHookCapture: ((ClassLoader, MethodHook) -> Unit)? = null
        var installCreatePluginHookFailure: Throwable? = null

        var installGestureCalls = 0
        var installGestureFailure: Throwable? = null
        var installGestureAction: (() -> Unit)? = null

        override fun onInstallPluginHooks(classLoader: ClassLoader) {
            installPluginCalls++
            installPluginHooksAction?.invoke(classLoader)
            installPluginHooksFailure?.let { throw it }
        }

        override fun onInstallCreatePluginHook(classLoader: ClassLoader, hook: MethodHook) {
            installCreatePluginCalls++
            installCreatePluginHookCapture?.invoke(classLoader, hook)
            installCreatePluginHookFailure?.let { throw it }
        }

        override fun onInstallGestureHooks(classLoader: ClassLoader, machine: GestureMachine) {
            installGestureCalls++
            installGestureAction?.invoke()
            installGestureFailure?.let { throw it }
        }
    }
}
