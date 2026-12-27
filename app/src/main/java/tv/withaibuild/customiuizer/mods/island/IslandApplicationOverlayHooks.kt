package tv.withaibuild.customiuizer.mods.island

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Handler
import android.os.SystemClock
import android.view.Display
import android.view.WindowManager
import io.github.libxposed.api.XposedInterface
import tv.withaibuild.customiuizer.mods.utils.FeatureInstallResult
import tv.withaibuild.customiuizer.mods.utils.PreparedHookBatch
import tv.withaibuild.customiuizer.mods.utils.HookerClassHelper.MethodHook
import tv.withaibuild.customiuizer.mods.utils.HookerClassHelper.AfterHookCallback
import tv.withaibuild.customiuizer.mods.utils.ModuleHelper
import tv.withaibuild.customiuizer.mods.utils.XposedHelpers
import java.lang.ref.WeakReference
import java.util.concurrent.atomic.AtomicBoolean

/** Native Session inventories own the surfaces. We keep no windows, sessions or app controllers. */
internal object IslandApplicationOverlayHooks {
    @Volatile private var controller: Controller? = null

    fun install(loader: ClassLoader): FeatureInstallResult {
        val access = IslandApplicationOverlayAccess(loader)
        val handler = XposedHelpers.callStaticMethod(XposedHelpers.findClass(
            "com.android.server.IoThread", loader), "getHandler") as Handler
        val manager = XposedHelpers.findClass("android.os.ServiceManager", loader)
        fun attach(service: Any) {
            val previous = controller
            if (previous?.owns(service) == true) return
            controller = Controller(service, access, handler).also { it.start() }
            previous?.close()
        }
        val visible = object : MethodHook() {
            override fun intercept(chain: XposedInterface.Chain): Any? {
                val result = chain.proceed()
                if (chain.getArg(2) == WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY) {
                    ModuleHelper.guarded { controller?.schedule() }
                }
                return result
            }
        }
        val death = object : MethodHook() {
            override fun intercept(chain: XposedInterface.Chain): Any? {
                val session = chain.thisObject
                val hadSurfaces = ModuleHelper.guarded(false) {
                    session != null && (access.surfaces.get(session) as Collection<*>).isNotEmpty()
                }
                val result = chain.proceed()
                if (hadSurfaces) ModuleHelper.guarded { controller?.schedule() }
                return result
            }
        }
        // SystemServer calls onInitReady once the WMS has been constructed and published.
        val ready = object : MethodHook() {
            override fun after(callback: AfterHookCallback) {
                if (callback.getThrowable() != null) return
                val owner = WeakReference(callback.getThisObject() ?: return)
                handler.post { ModuleHelper.guarded { owner.get()?.let(::attach) } }
            }
        }
        val result = PreparedHookBatch().install(listOf(
            access.visibilityChanged to visible, access.killSession to death, access.ready to ready
        ))
        if (result.isActive) handler.post { ModuleHelper.guarded {
            // A late preference bootstrap may have missed onInitReady.
            if (controller == null) {
                XposedHelpers.callStaticMethod(manager, "getService", "window")?.takeIf { access.wms.isInstance(it) }?.let(::attach)
            }
        } }
        return result
    }

    /** One SS-lifetime owner, one coalesced native-IO-handler task and one scalar snapshot. */
    private class Controller(
        serviceOwner: Any, private val access: IslandApplicationOverlayAccess, private val handler: Handler
    ) : AutoCloseable {
        private val owner = WeakReference(serviceOwner)
        private val context = access.context.get(serviceOwner) as Context
        private val pending = AtomicBoolean()
        @Volatile private var closed = false
        private var snapshot = IslandApplicationOverlaySignal.Snapshot(emptySet(), false)
        private val refresh = Runnable {
            pending.set(false)
            ModuleHelper.guarded {
                if (closed) return@guarded
                val state = owner.get()?.let(access::snapshot) ?: return@guarded
                if (state != snapshot) { snapshot = state; publish() }
            }
        }
        private val request = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = ModuleHelper.guarded {
                if (closed || intent.action != IslandApplicationOverlaySignal.REQUEST || getSentFromUid() != 1000 ||
                    !ModuleHelper.isTrustedBroadcast(this, IslandApplicationOverlaySignal.SYSTEM_UI)) return@guarded
                val at = intent.getLongExtra("at", -1)
                val now = SystemClock.uptimeMillis()
                val nonce = intent.getLongExtra("nonce", -1)
                if (nonce <= 0 || at < 0 || now < at || now - at > IslandApplicationOverlaySignal.LIFETIME) return@guarded
                owner.get()?.let { snapshot = access.snapshot(it) }
                publish(nonce)
            }
        }
        fun owns(value: Any) = owner.get() === value
        fun start() {
            context.registerReceiver(request, IntentFilter(IslandApplicationOverlaySignal.REQUEST), null, handler, Context.RECEIVER_EXPORTED)
            schedule()
        }
        fun schedule() {
            if (!closed && pending.compareAndSet(false, true) && !handler.post(refresh)) pending.set(false)
        }
        private fun publish(nonce: Long = 0) = ModuleHelper.sendBroadcastWithIdentity(context,
            IslandApplicationOverlaySignal.encode(snapshot, IslandApplicationOverlaySignal.nextSequence(), nonce))
        override fun close() {
            closed = true
            handler.removeCallbacks(refresh)
            pending.set(false)
            ModuleHelper.guarded { context.unregisterReceiver(request) }
        }
    }
}

/** Bounded scan only after native overlay visibility/death events or a new subscriber request. */
internal class IslandApplicationOverlayAccess(
    val wms: Class<*>, session: Class<*>, surface: Class<*>, animator: Class<*>, window: Class<*>,
) {
    constructor(loader: ClassLoader) : this(
        XposedHelpers.findClass("com.android.server.wm.WindowManagerService", loader),
        XposedHelpers.findClass("com.android.server.wm.Session", loader),
        XposedHelpers.findClass("com.android.server.wm.WindowSurfaceController", loader),
        XposedHelpers.findClass("com.android.server.wm.WindowStateAnimator", loader),
        XposedHelpers.findClass("com.android.server.wm.WindowState", loader))

    val visibilityChanged = session.getDeclaredMethod("onWindowSurfaceVisibilityChanged", surface,
        Boolean::class.javaPrimitiveType, Int::class.javaPrimitiveType).apply { isAccessible = true }
    val killSession = session.getDeclaredMethod("killSessionLocked").apply { isAccessible = true }
    val ready = wms.getDeclaredMethod("onInitReady").apply { isAccessible = true }
    val surfaces = XposedHelpers.findField(session, "mAppOverlaySurfaces")
    val context = XposedHelpers.findField(wms, "mContext")
    private val lock = XposedHelpers.findField(wms, "mGlobalLock")
    private val sessions = XposedHelpers.findField(wms, "mSessions")
    private val uid = XposedHelpers.findField(session, "mUid")
    private val animation = XposedHelpers.findField(surface, "mAnimator")
    private val win = XposedHelpers.findField(animator, "mWin")
    private val display = window.getDeclaredMethod("getDisplayId").apply { isAccessible = true }

    private val empty = IslandApplicationOverlaySignal.Snapshot(emptySet(), uids = emptySet())

    fun snapshot(owner: Any): IslandApplicationOverlaySignal.Snapshot = synchronized(requireNotNull(lock.get(owner))) {
        var uids: MutableSet<Int>? = null
        var remaining = 4096
        for (session in sessions.get(owner) as Collection<*>) {
            if (--remaining < 0) return@synchronized IslandApplicationOverlaySignal.Snapshot(emptySet(), false)
            val ownerUid = uid.getInt(session)
            if (ownerUid < 0 || ownerUid % 100000 < 10000) continue
            val overlays = surfaces.get(session) as Collection<*>
            if (overlays.isEmpty()) continue
            for (surface in overlays) {
                if (--remaining < 0) return@synchronized IslandApplicationOverlaySignal.Snapshot(emptySet(), false)
                if (display.invoke(win.get(animation.get(surface))) != Display.DEFAULT_DISPLAY) continue
                if (uids == null) uids = linkedSetOf()
                uids.add(ownerUid)
                if (uids.size > IslandApplicationOverlaySignal.MAX_USERS)
                    return@synchronized IslandApplicationOverlaySignal.Snapshot(emptySet(), false)
                break // All surfaces in this session belong to the same UID.
            }
        }
        if (uids == null) empty else IslandApplicationOverlaySignal.Snapshot(uids.mapTo(linkedSetOf()) { it / 100000 }, uids = uids)
    }
}
