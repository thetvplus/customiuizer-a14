package tv.withaibuild.customiuizer.mods.island

import tv.withaibuild.customiuizer.mods.SystemUIStrongToastHooks
import tv.withaibuild.customiuizer.R

import android.animation.ValueAnimator
import android.app.ActivityManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.ComponentCallbacks
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.media.MediaMetadata
import android.media.AudioManager
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.service.notification.StatusBarNotification
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.os.UserHandle
import android.view.Gravity
import android.view.View
import android.view.Surface
import android.view.WindowManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import tv.withaibuild.customiuizer.mods.utils.FatalErrors
import tv.withaibuild.customiuizer.mods.GlobalActions
import tv.withaibuild.customiuizer.mods.utils.CleanupActions
import tv.withaibuild.customiuizer.mods.utils.ModuleHelper
import tv.withaibuild.customiuizer.mods.utils.ScreenStateController
import tv.withaibuild.customiuizer.mods.utils.XposedHelpers
import tv.withaibuild.customiuizer.utils.PrefMap
import java.lang.ref.WeakReference

internal data class IslandMediaContent(
    val token: MediaSession.Token, val packageName: String, val title: String, val artist: String?,
    val icon: Drawable?, val playing: Boolean, val actions: Long,
    val playbackState: Int,
    val user: UserHandle? = null,
    val uid: Int? = null,
    val awaitingPlayback: Boolean = false,
    val artwork: Boolean = true,
) {
    val loading: Boolean get() = awaitingPlayback || IslandMediaPolicy.loading(playbackState)
}

internal object IslandMediaPolicy {
    fun active(state: Int): Boolean = state == PlaybackState.STATE_PLAYING || state == PlaybackState.STATE_PAUSED ||
        state == PlaybackState.STATE_BUFFERING || state == PlaybackState.STATE_CONNECTING ||
        state == PlaybackState.STATE_FAST_FORWARDING || state == PlaybackState.STATE_REWINDING ||
        state == PlaybackState.STATE_SKIPPING_TO_NEXT || state == PlaybackState.STATE_SKIPPING_TO_PREVIOUS ||
        state == PlaybackState.STATE_SKIPPING_TO_QUEUE_ITEM
    fun playing(state: Int) = state == PlaybackState.STATE_PLAYING
    fun loading(state: Int) = state == PlaybackState.STATE_BUFFERING || state == PlaybackState.STATE_CONNECTING ||
        state == PlaybackState.STATE_SKIPPING_TO_NEXT || state == PlaybackState.STATE_SKIPPING_TO_PREVIOUS ||
        state == PlaybackState.STATE_SKIPPING_TO_QUEUE_ITEM
    fun pauseResume(previous: Int?, current: Int): Boolean = previous != null && previous != current &&
        active(previous) && active(current) &&
        ((previous == PlaybackState.STATE_PAUSED) != (current == PlaybackState.STATE_PAUSED))
    fun canSkip(request: Long, actions: Long): Boolean =
        (request == PlaybackState.ACTION_SKIP_TO_NEXT || request == PlaybackState.ACTION_SKIP_TO_PREVIOUS) &&
            actions and request != 0L
}

/** Owned by one attached default-display status bar. All presentation state stays on Main. */
internal class IslandActivityController(
    private val context: Context,
    private val prefs: PrefMap,
    private var options: IslandOptions,
    private val access: IslandNativePort,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    dismissal: IslandActivityState.MediaDismissal = IslandActivityState.MediaDismissal(),
    markerLoader: ClassLoader? = null,
    private val spectrumBackend: IslandAudioSpectrum.Backend? = null,
    private val freeform: IslandFreeformPort? = null,
    private val pipStateReader: (() -> IslandPipSnapshot?)? = null,
    geometryHost: View? = null,
    trackApplicationOverlays: Boolean = false,
    pipCandidate: IslandPipCandidatePort? = null,
    liveDismissal: IslandLiveRegistry.Dismissal = IslandLiveRegistry.Dismissal(),
) : ScreenStateController.ScreenStateListener {
    private val handler = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + ModuleHelper.coroutineFailureHandler)
    private val state = IslandActivityState<IslandToastContent, IslandMediaContent>(dismissal)
    private var volumeLease: IslandActivityState.Lease? = null
    private val volumeSpeaker by lazy(LazyThreadSafetyMode.NONE) {
        context.getDrawable(android.R.drawable.ic_lock_silent_mode_off)?.mutate()?.apply { setTint(android.graphics.Color.WHITE) }
    }
    private val volumeMuted by lazy(LazyThreadSafetyMode.NONE) {
        context.getDrawable(android.R.drawable.ic_lock_silent_mode)?.mutate()?.apply { setTint(android.graphics.Color.WHITE) }
    }
    private val live = IslandLiveRegistry(liveDismissal, state::nextOrder)
    private var liveSources: IslandLiveSources? = null
    private var liveContent: IslandToastContent? = null
    private var liveSourceOptions: Pair<Set<IslandLiveKind>, Set<String>>? = null
    private val privacyAccess = if (IslandLiveKind.PRIVACY in options.liveKinds && markerLoader != null)
        ModuleHelper.guarded<IslandPrivacyAccess?>(null) { IslandPrivacyAccess(markerLoader) } else null
    private val forms = IslandFormState()
    private val motionCoordinator = IslandMotionCoordinator()
    private var lastArrivalIdentity: Any? = null
    private var lastArrivalAt = -1L
    private val idleIdentity = Any()
    private val shell = IslandActivityView(context)
    private val touchWindow = IslandTouchWindow(shell)
    private var displayedMedia: MediaSession.Token? = null
    private val presentation = IslandWindowPresentation(touchWindow, target = { shell },
        eligible = { !disposed && attached && (state.allowed || lastContent === idleIdentity && idleShadeAllowed()) &&
            (lastContent != null || exiting) },
        shown = { event ->
            if (event === lowBatteryLease) batteryWarningMarker?.visible(true)
            (lastContent as? IslandMediaContent)?.takeIf { it.token == event && it.playing && !exiting }
                ?.let { displayedMedia = it.token }
        }, hidden = { spectrum?.pauseKeepingFrame(); recorderWave?.pauseKeepingFrame(); batteryWarningMarker?.visible(false) }, frameAllowed = ::frameAllowed,
        rejected = ::queueFrameRecheck, presented = {
            shell.refreshWaveformVisibility()
            // Sampling also depends on preferences and source ownership. A
            // visibility-only cache misses an off/on change between two frames.
            updateSpectrum()
        })
    private val window = context.getSystemService(WindowManager::class.java)
    private var attached = false
    private var exiting = false
    private var exitGeneration = 0L
    private var disposed = false
    private var applicationOverlays: IslandApplicationOverlaySignal.Subscriber? = null
    private var safetyOwner: Any? = null
    private var safetyListener: Any? = null
    private var nativeManager = WeakReference<Any>(null)
    private var selected: MediaController? = null
    // Capacity one native-selected independent player, no artwork or extra callback retained.
    private var backgroundPlayer: MediaController? = null
    private var destroyedToken: MediaSession.Token? = null
    private var sessionJob: Job? = null
    private var sessionEpoch = 0L
    private var readJob: Job? = null
    private var actionJob: Job? = null
    private val launchFlight = IslandLaunchFlight()
    private var chatLease: IslandActivityState.Lease? = null
    private var chatKey: String? = null
    private var chatNotification: StatusBarNotification? = null
    private var chatOpen: (() -> Boolean)? = null
    private var chatHidden: (() -> Boolean)? = null
    private var foregroundUser: UserHandle? = ModuleHelper.guarded(null) {
        val id = XposedHelpers.callStaticMethod(ActivityManager::class.java, "getCurrentUser") as Int
        // UserHandle.getIdentifier/constructors are hidden in the SDK; cache the public UID
        // conversion once per foreground-user change (A14 PER_USER_RANGE = 100000).
        if (id < 0) null else UserHandle.getUserHandleForUid(Math.multiplyExact(id, 100000))
    }
    private val contextUser: UserHandle? = ModuleHelper.guarded(null) {
        val id = XposedHelpers.callMethod(context, "getUserId") as Int
        if (id < 0) null else UserHandle.getUserHandleForUid(Math.multiplyExact(id, 100000))
    }
    private val diagnostics = IslandDiagnostics()
    private var spectrum: IslandAudioSpectrum? = null
    private var recorderWave: IslandRecorderMeter.Consumer? = null
    private val snapshotMutex = Mutex()
    private val sessionMutex = Mutex()
    private val actionMutex = Mutex()
    private val geometryMutex = Mutex()
    private var geometryJob: Job? = null
    private var geometryGeneration = 0L
    private data class Screen(val width: Int, val height: Int, val holeWidth: Int, val holeTop: Int,
        val holeCenter: Float, val safeLeft: Int, val safeRight: Int, val holeLeft: Int, val holeRight: Int,
        val holeBottom: Int, val holePhysicalTop: Int, val statusBarHeight: Int = 0,
        val leftCorner: Int = 0, val rightCorner: Int = 0)
    private var screen: Screen? = null
    @Volatile private var actionEpoch = 0L
    private var readGeneration = 0L
    private var media: IslandMediaContent? = null
    private data class RecentMedia(val token: MediaSession.Token, val packageName: String, val user: UserHandle, val uid: Int)
    // One identity, no retained Controller, metadata, artwork, callback or history.
    private var recentMedia: RecentMedia? = null
    private var foregroundPackage: String? = null
    private var previousForegroundPackage: String? = null
    private var confirmedHomePackage: String? = null
    private var returnProgress: IslandReturnProgress? = null
    private var foregroundChangedAt = 0L
    private var foregroundBaseline = false
    private data class AppIcon(val token: MediaSession.Token, val epoch: Long,
        val label: String, val drawable: Drawable?)
    private val iconCacheLock = Any()
    @Volatile private var iconEpoch = 0L
    @Volatile private var appIcon: AppIcon? = null
    private class Artwork(val source: WeakReference<Bitmap>, val generation: Int, val epoch: Long, val drawable: BitmapDrawable)
    @Volatile private var artwork: Artwork? = null
    private var pauseDeadline: Long? = null
    // Missing native card: keep a verified playing session, or one finite pause grace.
    // Repeated card/metadata snapshots cannot renew a paused gap.
    private var nativeCardGapDeadline: Long? = null
    // One deadline for this session's loading episode; metadata churn cannot renew it.
    private var loadingDeadline: Long? = null
    // Only an admitted local track command starts this grace; callbacks cannot renew it.
    private var mediaSwitchDeadline = 0L
    private var observedPlaybackState: Int? = null
    private var mediaRevealAt: Long? = null
    private var pipSnapshot = IslandPipSnapshot(0, 0)
    private val pipHomeGate = pipCandidate?.let { IslandPipHomeGate(scope, ioDispatcher, it, ::pipHomeGateChanged) }
    // Installation-time option: changing the switch requires the same SystemUI restart as
    // installing its native event hooks. Other preference refreshes cannot change this snapshot.
    private val hideInFloatingWindow = options.hideInFloatingWindow
    private var freeformKnown = !hideInFloatingWindow || freeform == null
    private var freeformPresent = false
    private var freeformPackages: Set<String>? = null
    private val freeformMutex = Mutex()
    private var freeformJob: Job? = null
    private var freeformGeneration = 0L
    private data class MediaReturn(val token: MediaSession.Token, val expiresAt: Long)
    private var mediaReturn: MediaReturn? = null
    private data class LiveReturn(val key: IslandLiveKey, val packageName: String, val expiresAt: Long)
    private var liveReturn: LiveReturn? = null
    private var mediaReturnInvalidatedAt = -1L
    private var musicReturnPublisher: IslandMusicReturnSignal.Publisher? = null
    private var shadeBlocked = false
    private var shadeBaseline = false
    private var shadePlaybackState: Int? = null
    private var shadePlaybackAt = 0L
    private var shadePlaybackReactivated = false
    private var lastWidth = 0
    private var lastHeight = 0
    private var lastTop = 0
    private var lastLeft = 0
    private var lastContent: Any? = null
    private var systemActivities: IslandSystemActivities? = null
    private var batterySignals: IslandBatterySignals? = null
    private var batteryWarningMarker: IslandBatteryWarningMarker? = null
    private var lowBatteryLease: IslandActivityState.Lease? = null
    private var powerSave = false
    private val actionMarkers = markerLoader?.let { IslandSystemActionMarkers.native(it, WeakReference(this)) }
    private val systemFeedbackSlot = IslandSystemFeedback()
    private data class SystemPresentation(val lease: IslandActivityState.Lease, val activity: IslandSystemActivity,
        val sourceActivity: IslandLiveKey? = null)
    private var systemPresentation: SystemPresentation? = null
    private val systemFeedback = Runnable { ModuleHelper.guarded { presentSystemFeedback() } }
    private var userReceiverRegistered = false
    private var configurationRegistered = false
    private val geometryView = WeakReference(geometryHost)
    private val hasGeometryHost = geometryHost != null
    private var nativeReturnRotationSupported = !hasGeometryHost || ModuleHelper.guarded(false) {
        geometryHost?.display?.rotation == Surface.ROTATION_0
    }
    private var compactObserver: android.view.ViewTreeObserver? = null
    private var lastCompactClearance = -1
    private val compactLayout = android.view.ViewTreeObserver.OnGlobalLayoutListener {
        val bounds = screen
        if (!disposed && options.enabled && options.automaticWidth && state.allowed && bounds != null) {
            val center = if (bounds.holeWidth > 0) (bounds.holeLeft + bounds.holeRight) * .5f else bounds.width * .5f
            val clearance = DynamicIslandStatusBarFade.compactClearance(bounds.width, dp(IslandSizing.SHORT_DP), center)
            if (clearance != lastCompactClearance) { lastCompactClearance = clearance; render() }
        }
    }
    private val geometryLayout = View.OnLayoutChangeListener { _, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
        // StatusBar's actual window can rotate without a resource Configuration callback.
        // Only size changes do work; ordinary layout/animation frames do not query native state.
        if (right - left != oldRight - oldLeft || bottom - top != oldBottom - oldTop) onMain { refreshWindowGeometry() }
    }
    private val params = WindowManager.LayoutParams(1, 1, 2017,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
        PixelFormat.TRANSLUCENT).apply {
        gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
        layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        setFitInsetsTypes(0)
        setTitle("CustoMIUIzer Dynamic Island")
        windowAnimations = 0
        XposedHelpers.setIntField(this, "privateFlags", XposedHelpers.getIntField(this, "privateFlags") or
            XposedHelpers.getStaticIntField(WindowManager.LayoutParams::class.java, "PRIVATE_FLAG_NO_MOVE_ANIMATION"))
        // A translated root still gets cropped by its Surface. Keep bounded rendering outsets
        // for drag and collapse, without enlarging the logical window or its touchable frame.
        (XposedHelpers.getObjectField(this, "surfaceInsets") as Rect).set(dp(16), dp(16), dp(16), dp(16))
        XposedHelpers.setBooleanField(this, "hasManualSurfaceInsets", true)
        XposedHelpers.setBooleanField(this, "preservePreviousSurfaceInsets", false)
        access.trust(this)
    }
    private var renderQueued = false
    private val renderLatest = Runnable {
        renderQueued = false
        ModuleHelper.guarded { if (!disposed) render() }
    }
    private fun requestRender() {
        if (disposed || renderQueued) return
        renderQueued = true
        handler.post(renderLatest)
    }

    private val expiry = Runnable { ModuleHelper.guarded { render() } }
    private val nativeRefresh = Runnable { ModuleHelper.guarded {
        if (!disposed) nativeManager.get()?.let { refreshFromNative(it) }
    } }
    private val preferenceObserver = object : ModuleHelper.PreferenceObserver {
        override fun onChange(key: String?) {
            if (key != null && key != "system_strong_toast_mode" &&
                key != "system_strong_toast_island_offset" && key != "system_toast_capsule" &&
                !key.startsWith("system_island_")) return
            onMain {
                val previousOptions = options
                options = IslandOptions.read(prefs).copy(hideInFloatingWindow = hideInFloatingWindow)
                if (previousOptions.returnEffect != options.returnEffect) {
                    liveReturn = null
                    shell.cancelNativeArrival()
                }
                if (previousOptions.returnEffect != options.returnEffect || previousOptions.mediaReturn != options.mediaReturn ||
                    previousOptions.mediaApps != options.mediaApps) {
                    cancelMediaReturn()
                }
                if (previousOptions.musicActions != options.musicActions || previousOptions.mediaSwipe != options.mediaSwipe ||
                    previousOptions.media != options.media ||
                    previousOptions.mediaApps != options.mediaApps || previousOptions.enabled != options.enabled ||
                    previousOptions.excludedApps != options.excludedApps || key == null ||
                    key.startsWith("system_island_music_") == true || key.startsWith("system_island_idle_") == true) invalidateActions()
                if (!options.media) recentMedia = null
                if (previousOptions.position != options.position || previousOptions.horizontalOffset != options.horizontalOffset ||
                    previousOptions.height != options.height || previousOptions.shortWidth != options.shortWidth ||
                    previousOptions.longWidth != options.longWidth || previousOptions.automaticWidth != options.automaticWidth)
                    presentation.cancel()
                if (!options.enabled) dispose()
                else {
                    if (previousOptions.charging != options.charging || previousOptions.lowBattery != options.lowBattery)
                        configureBatterySignals()
                    if (previousOptions.liveKinds != options.liveKinds || previousOptions.excludedApps != options.excludedApps) configureLiveSources()
                    if (!options.toast && state.toast(SystemClock.uptimeMillis())?.let {
                            !it.status && it.notificationKey == null } == true) state.clearToast()
                    if (!options.media) { clearMedia(); state.allowMediaAgain() }
                    if (chatNotification?.let { !notificationSourceAllowed(it) } == true) clearChat()
                    if (previousOptions.feedback != options.feedback) {
                        clearSystemActivity()
                        systemActivities?.dispose()
                        systemActivities = createSystemActivities()
                        actionMarkers?.update(options.feedback)
                    }
                    nativeManager.get()?.let { updateFromNative(it) }
                    render()
                }
            }
        }
    }
    private val configuration = object : ComponentCallbacks {
        override fun onConfigurationChanged(newConfig: Configuration) = ModuleHelper.guarded {
            onMain {
                systemActivities?.configurationChanged(newConfig)
                liveContent = null // Rebuild localized labels and the current source's icon.
                refreshWindowGeometry()
            }
        }
        override fun onLowMemory() = Unit
    }
    private val userReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context, intent: Intent) = ModuleHelper.guarded {
            // System-protected user-switch broadcasts only; discard the old user's feedback and session.
            if (intent.action == USER_SWITCHED) {
                pipHomeGate?.cancel()
                val userId = intent.getIntExtra("android.intent.extra.user_handle", -1)
                foregroundUser = if (userId < 0) null else UserHandle.getUserHandleForUid(Math.multiplyExact(userId, 100000))
                freeformKnown = !hideInFloatingWindow || freeform == null
                freeformPresent = false
                freeformPackages = null
                refreshFloatingWindows()
                destroyedToken = selected?.sessionToken
                    ?: nativeManager.get()?.let { access.controller(it)?.sessionToken }
                readGeneration++
                readJob?.cancel()
                actionJob?.cancel()
                recentMedia = null
                state.clear()
                live.clear(); liveContent = null; liveReturn = null; lastArrivalIdentity = null
                liveSources?.close(); liveSources = null; liveSourceOptions = null
                configureLiveSources()
                foregroundPackage = null
                clearSystemActivity()
                systemActivities?.resetForUserSwitch()
                clearChat()
                clearMedia()
                hide()
            }
        }
    }

    init {
        touchWindow.onUnavailable = { handler.post { ModuleHelper.guarded { if (!disposed) render() } } }
        shell.onDismiss = {
            when (forms.dismissal()) {
                IslandFormState.Dismissal.IDLE -> forms.dismissIdle()
                IslandFormState.Dismissal.SOURCE -> {
                    if ((lastContent as? IslandMediaContent)?.token == backgroundPlayer?.sessionToken) backgroundPlayer = null
                    (lastContent as? IslandToastContent)?.liveActivity?.let { live.dismiss(it.key) }
                    state.dismiss()
                }
            }
            forms.collapse()
            render()
        }
        shell.onInteraction = { active ->
            val scheduled = forms.expansionDeadline != null
            forms.interact(active, SystemClock.uptimeMillis())
            // Reuse the one expiry callback; never render reentrantly inside a window/input mutation.
            if (!disposed && (scheduled || forms.expansionDeadline != null)) {
                handler.removeCallbacks(expiry); handler.post(expiry)
            }
        }
        shell.onOpen = {
            if (lastContent === idleIdentity) executeIdleAction("tap", options.idleActions.tap) else openPlayer()
        }
        shell.onGesture = { gesture ->
            if (lastContent === idleIdentity) executeIdleAction(gesture.suffix, options.idleActions.gestures.resolve(gesture, true))
            else executeGesture(gesture)
        }
        state.allowed = false
        try {
            ModuleHelper.observePreferenceChange(preferenceObserver, this)
            ScreenStateController.addListener(context, this)
            context.registerReceiver(userReceiver, IntentFilter(USER_SWITCHED), Context.RECEIVER_NOT_EXPORTED)
            userReceiverRegistered = true
            context.registerComponentCallbacks(configuration)
            configurationRegistered = true
            geometryView.get()?.let { host ->
                host.addOnLayoutChangeListener(geometryLayout)
                host.viewTreeObserver.takeIf { it.isAlive }?.let { observer ->
                    compactObserver = observer
                    observer.addOnGlobalLayoutListener(compactLayout)
                }
            }
            refreshGeometry()
            if (options.enabled) systemActivities = createSystemActivities()
            if (options.enabled) configureBatterySignals()
            if (options.enabled) configureLiveSources()
            actionMarkers?.update(options.feedback)
            if (hideInFloatingWindow && trackApplicationOverlays) ModuleHelper.guarded {
                applicationOverlays = IslandApplicationOverlaySignal.Subscriber(context, handler,
                    send = { message -> scope.launch(ioDispatcher) {
                        ModuleHelper.guarded { ModuleHelper.sendBroadcastWithIdentity(context, message) }
                    } }, changed = { onMain {
                        val wasPresented = lastContent != null
                        mediaReturnInvalidatedAt = SystemClock.uptimeMillis()
                        if (mediaSourceExcluded()) { cancelMediaReturn() }
                        if (backgroundPlayer != null) nativeManager.get()?.let { updateFromNative(it) }
                        else if (!wasPresented && media?.packageName != foregroundPackage) {
                            mediaRevealAt = SystemClock.uptimeMillis() + IslandMotion.MEDIA_DELAY
                            nativeManager.get()?.let { updateFromNative(it) }
                        }
                        render()
                    } })
            }
        } catch (error: Throwable) {
            FatalErrors.unwrapAndRethrowIfFatal(error)
            dispose()
            throw error
        }
    }

    fun refreshLivePrivacy() = onMain { liveSources?.refresh() }

    private fun configureLiveSources() {
        val kinds = options.liveKinds
        val configuration = Pair(kinds, options.excludedApps)
        if (configuration == liveSourceOptions) return
        liveSourceOptions = configuration
        liveSources?.close(); liveSources = null
        live.clear(preserveDismissal = true); liveContent = null; liveReturn = null; state.setActivity(null, null)
        if (kinds.isEmpty() || foregroundUser != contextUser) return
        liveSources = IslandLiveSources(context, handler, scope, ioDispatcher, context.applicationInfo.uid / 100000,
            kinds, privacyAccess, options.excludedApps) { kind, value ->
            if (!disposed) {
                live.update(kind, value)
                if (value != null && live.urgent(value)) render() else requestRender()
            }
        }
    }

    private fun selectLive() {
        val user = if (foregroundUser == contextUser) context.applicationInfo.uid / 100000 else -1
        val value = live.select(options.liveKinds, options.excludedApps, user,
            privacyIsSecondary = state.uncoveredMedia()?.packageName?.let { it != foregroundPackage } == true,
            elapsed = SystemClock.elapsedRealtime(), foregroundPackage = returnSourcePackage())
        if (liveContent?.liveActivity != value) {
            liveContent = value?.let(::liveToast)
        }
        state.setActivity(value?.key, liveContent, value?.let { live.order(it.key) }, value?.let(live::urgent) == true)
        shell.privacy = if (state.allowed && IslandLiveKind.PRIVACY in options.liveKinds) live.privacy(user) else 0
    }

    private fun liveForPackage(packageName: String?) = live.forPackage(packageName, options.liveKinds, options.excludedApps,
        if (foregroundUser == contextUser) context.applicationInfo.uid / 100000 else -1, SystemClock.elapsedRealtime())

    private fun liveToast(it: IslandLiveActivity): IslandToastContent {
        val res = ModuleHelper.getModuleRes(context)
        val source = res.getString(it.kind.label)
        val text = when {
            it.clock != null -> IslandLiveLabels.time(it.clock.millis(SystemClock.elapsedRealtime()))
            it.kind == IslandLiveKind.CALL && it.alert -> res.getString(R.string.system_island_live_ringing)
            it.alert && it.kind == IslandLiveKind.TIMER -> res.getString(R.string.system_island_live_finished)
            it.kind == IslandLiveKind.PRIVACY -> res.getString(if (it.privacy == IslandPrivacyAccess.CAMERA)
                R.string.system_island_live_camera else if (it.privacy == IslandPrivacyAccess.MICROPHONE)
                R.string.system_island_live_microphone else R.string.system_island_live_privacy)
            else -> source
        }
        val detail = if (it.clock?.pausedMillis != null) "$source · ${res.getString(R.string.system_island_paused)}" else source
        val previous = liveContent?.takeIf { old -> old.liveActivity?.key == it.key && old.packageName == it.packageName }
        val icon = if (previous != null) previous.icon else ModuleHelper.guarded<Drawable?>(null) {
            context.packageManager.getApplicationIcon(it.packageName)
        }
        return IslandToastContent(text, it.packageName, icon, launch = it.open, detail = detail, liveActivity = it)
    }

    private fun notificationSourceAllowed(sbn: StatusBarNotification): Boolean {
        return options.acceptsNotification(sbn.packageName,
            sbn.notification.category, sbn.notification.channelId,
            sbn.notification.extras.getString(android.app.Notification.EXTRA_TEMPLATE))
    }

    fun connectSafety(owner: Any) = onMain {
        if (safetyOwner === owner) return@onMain
        disconnectSafety()
        safetyOwner = owner
        safetyListener = access.listen(owner) { onMain { refreshSafety() } }
        refreshSafety()
    }

    private fun refreshSafety() {
        val allowed = presentationAllowed()
        val shade = !disposed && options.enabled && ScreenStateController.isScreenOn() &&
            safetyOwner?.let { ModuleHelper.guarded(false) { access.isShadeBlocked(it) } } == true
        if (state.allowed == allowed && shadeBlocked == shade) return
        val wasShade = shadeBlocked
        if (!allowed && shade) pauseSystemFeedback()
        shadeBlocked = shade
        state.allowed = allowed
        presentation.refresh()
        if (!state.allowed) {
            pipHomeGate?.cancel()
            clearChat()
            if (!shade) { clearMedia(); clearSystemActivity() }
            else {
                actionEpoch++; actionJob?.cancel()
                readGeneration++; readJob?.cancel(); handler.removeCallbacks(nativeRefresh)
            }
        } else {
            if (wasShade) shadeBaseline = true
            nativeManager.get()?.let { updateFromNative(it) }
            scheduleSystemFeedback()
        }
        render()
    }

    private fun presentationAllowed(): Boolean = !disposed && options.enabled && ScreenStateController.isScreenOn() &&
        safetyOwner?.let { ModuleHelper.guarded(false) { access.isAllowed(it) } } == true

    private fun idleShadeAllowed(): Boolean = !disposed && options.enabled && options.idle && !forms.idleSuppressed &&
        shadeBlocked && ScreenStateController.isScreenOn() &&
        safetyOwner?.let { ModuleHelper.guarded(false) { access.isShadeBlocked(it) } } == true

    private fun refreshWindowGeometry() {
        if (hasGeometryHost) nativeReturnRotationSupported = ModuleHelper.guarded(false) {
            geometryView.get()?.display?.rotation == Surface.ROTATION_0
        }
        readGeneration++
        // The old App/Home intent and native target belong to the old geometry.
        // A real foreground edge will prepare a new one; rotation itself must not wait for a commit.
        if (foregroundPackage == IslandMusicReturnSignal.LAUNCHER) previousForegroundPackage = null
        mediaReturnInvalidatedAt = SystemClock.uptimeMillis()
        liveReturn = null
        cancelMediaReturn()
        invalidateIcon()
        media = null
        state.setMedia(null, null)
        hide()
        shell.refreshConfiguration()
        touchWindow.refreshConfiguration()
        screen = null
        refreshSafety()
        refreshGeometry()
        nativeManager.get()?.let { updateFromNative(it) }
        render()
    }

    override fun onScreenStateChanged(isOn: Boolean) = onMain {
        val restoreIdle = isOn && forms.idleSuppressed
        if (isOn) forms.wake()
        refreshSafety()
        if (restoreIdle && state.allowed) render()
    }

    internal fun pipChanged(snapshot: IslandPipSnapshot) = onMain {
        if (applyPipSnapshot(snapshot)) render()
    }

    private fun applyPipSnapshot(snapshot: IslandPipSnapshot): Boolean {
        if (snapshot.generation <= pipSnapshot.generation) return false
        val wasHidden = mediaSourceExcluded()
        val wasBlocked = media?.let(pipSnapshot::blocks) == true
        pipSnapshot = snapshot
        pipHomeGate?.nativeChanged(snapshot, renderNow = false)
        val blocked = media?.let(snapshot::blocks) == true
        if (blocked || wasBlocked || wasHidden || mediaSourceExcluded())
            mediaReturnInvalidatedAt = SystemClock.uptimeMillis()
        if (blocked) {
            cancelMediaReturn()
        }
        if (mediaSourceExcluded()) {
            mediaRevealAt = null
        } else if (wasHidden && media?.packageName != foregroundPackage) {
            mediaRevealAt = SystemClock.uptimeMillis() + IslandMotion.MEDIA_DELAY
            nativeManager.get()?.let { updateFromNative(it) }
        }
        if (backgroundPlayer != null) nativeManager.get()?.let { updateFromNative(it) }
        return true
    }

    private fun mediaSourceExcluded(current: IslandMediaContent? = media,
        pip: IslandPipSnapshot = pipSnapshot): Boolean = current?.let { !options.acceptsMedia(it.packageName) } == true || IslandFloatingPolicy.blocksMedia(hideInFloatingWindow,
        current, foregroundUser,
        freeformKnown, freeformPresent, freeformPackages, pip,
        applicationOverlays?.owns(current?.uid) == true)

    private fun sourceExcluded(packageName: String, user: UserHandle?, uid: Int?) = !options.acceptsMedia(packageName) || IslandFloatingPolicy.excludes(
        hideInFloatingWindow, packageName, user, foregroundUser, freeformKnown, freeformPresent, freeformPackages,
        pipSnapshot, applicationOverlays?.owns(uid) == true)

    private fun pipHomeBlocked(current: IslandMediaContent? = media): Boolean {
        val gate = pipHomeGate ?: return false
        if (gate.source == null) return false
        return gate.matches(current)
    }

    /** Read only the already-published Shell snapshot; no native query or frame work queue. */
    private fun frameAllowed(): Boolean {
        if (disposed || !options.enabled) return false
        if (nativeAlertYield) return false
        // Safety/panel removal is owned by refreshSafety/render. This additional
        // fence must not stall their existing exit animation on an old Surface buffer.
        if (exiting || !state.allowed) return true
        val pip = pipStateReader?.invoke()?.takeIf { it.generation >= pipSnapshot.generation } ?: pipSnapshot
        val current = lastContent as? IslandMediaContent
        return !mediaSourceExcluded(current, pip) && !pipHomeBlocked(current)
    }

    private var frameRecheckQueued = false
    private val frameRecheck = Runnable {
        frameRecheckQueued = false
        ModuleHelper.guarded { if (!disposed) render() }
    }
    private fun queueFrameRecheck() {
        if (!disposed && !frameRecheckQueued) {
            frameRecheckQueued = true
            handler.post(frameRecheck)
        }
    }

    private fun pipHomeGateChanged(update: IslandPipHomeGate.Update) {
        if (disposed) return
        val sameMedia = media?.let { it.packageName == update.source.packageName && it.user == update.source.user } == true
        if (update.confirmed && (pipHomeBlocked() || sameMedia)) {
            mediaReturnInvalidatedAt = SystemClock.uptimeMillis()
            cancelMediaReturn()
        }
        if (update.refreshMedia && options.media && state.allowed && foregroundPackage == IslandMusicReturnSignal.LAUNCHER &&
            (media == null || sameMedia)) nativeManager.get()?.let {
            // PiP can briefly replace native media selection; read once after it settles.
            foregroundBaseline = true
            updateFromNative(it)
        }
        if (update.renderNow) render()
    }

    internal fun refreshFloatingWindows() = onMain {
        val reader = freeform ?: return@onMain
        if (!hideInFloatingWindow) return@onMain
        val user = foregroundUser ?: run { freeformKnown = true; render(); return@onMain }
        val generation = ++freeformGeneration
        freeformJob?.cancel()
        freeformJob = scope.launch {
            freeformMutex.withLock {
                val snapshot = withContext(ioDispatcher) {
                    try { reader.snapshot(user) }
                    catch (error: Throwable) {
                        FatalErrors.unwrapAndRethrowIfFatal(error)
                        if (error is CancellationException) throw error
                        diagnostics.report("floating-window-state-unavailable")
                        IslandFreeformPort.Snapshot(null)
                    }
                }
                if (disposed || generation != freeformGeneration || user != foregroundUser) return@withLock
                val wasHidden = mediaSourceExcluded()
                freeformKnown = snapshot.present != null
                snapshot.present?.let { freeformPresent = it }
                freeformPackages = snapshot.packages
                if (wasHidden || mediaSourceExcluded()) mediaReturnInvalidatedAt = SystemClock.uptimeMillis()
                if (wasHidden && !mediaSourceExcluded() && media?.packageName != foregroundPackage) {
                    mediaRevealAt = SystemClock.uptimeMillis() + IslandMotion.MEDIA_DELAY
                    nativeManager.get()?.let { updateFromNative(it) }
                }
                if (backgroundPlayer != null) nativeManager.get()?.let { updateFromNative(it) }
                render()
            }
        }
    }

    fun foregroundChanged(packageName: String?) = onMain {
        if (foregroundPackage == packageName) return@onMain
        launchFlight.foreground(packageName, foregroundUser)
        val previous = foregroundPackage
        // A visible, still-current activity is handing this same island to an
        // already verified playing session. Keep that presentation while its
        // normal asynchronous native refresh revalidates it; hidden/shade/user
        // baselines and new sessions still require their existing admission.
        val activitySwitch = !disposed && state.allowed && attached && !exiting &&
            !foregroundBaseline && !shadeBaseline && presentation.phase == IslandWindowPresentation.Phase.VISIBLE &&
            (lastContent as? IslandToastContent)?.liveActivity?.let {
                it.packageName == packageName && liveForPackage(packageName)?.key == it.key
            } == true && media?.let {
                it.playing && it.packageName == previous && selected?.sessionToken == it.token &&
                    state.uncoveredMedia()?.token == it.token && !mediaSourceExcluded(it)
            } == true
        // Feedback seen in the recording UI hands back to that same recording on
        // departure. This is a presentation handoff, not suppression of ringer events.
        liveForPackage(previous)?.takeIf { it.kind == IslandLiveKind.RECORDER }?.let { recording ->
            systemFeedbackSlot.discardSource(recording.key)
            systemPresentation?.takeIf { it.sourceActivity == recording.key }?.let {
                state.release(it.lease); systemPresentation = null
            }
            if (state.toast(SystemClock.uptimeMillis())?.let {
                    it.packageName == recording.packageName && it.notificationKey == null && it.liveActivity == null } == true)
                state.clearToast()
        }
        pipHomeGate?.cancel()
        previousForegroundPackage = previous
        foregroundPackage = packageName
        // Consume foreground-owned notifications at the edge, even if App -> Home
        // is coalesced before any presentation commit can run.
        if (state.toast(SystemClock.uptimeMillis())?.let {
                it.notificationKey != null && it.packageName == packageName } == true) {
            clearChat(); state.clearToast()
        }
        if (packageName != IslandMusicReturnSignal.LAUNCHER || confirmedHomePackage != previous) confirmedHomePackage = null
        foregroundChangedAt = SystemClock.uptimeMillis()
        liveReturn = liveReturn?.takeIf {
            it.packageName == previous && packageName != previous && foregroundChangedAt < it.expiresAt
        }
        val committed = mediaReturn?.takeIf { pending ->
            packageName != null && previous == media?.packageName && packageName != previous &&
                pending.token == media?.token && SystemClock.uptimeMillis() < pending.expiresAt
        }
        if (committed == null) cancelMediaReturn() else shell.cancelNativeArrival()
        invalidateActions()
        // A snapshot can already be on its way back to Main before the first media
        // value exists. Direct App/Home launches must invalidate that result too.
        val pendingRead = readJob?.isActive == true
        val sourceChanged = media?.let { packageName == it.packageName || previous == it.packageName } == true
        if (!disposed && options.enabled && state.allowed && packageName == IslandMusicReturnSignal.LAUNCHER &&
            previous != null && previous != IslandMusicReturnSignal.LAUNCHER &&
            (hideInFloatingWindow || options.media && (media == null || media?.packageName == previous)))
            foregroundUser?.let { pipHomeGate?.begin(previous, it) }
        media?.let {
            if (packageName == it.packageName) {
                displayedMedia = null
                mediaRevealAt = null
                if (it.playbackState == PlaybackState.STATE_PAUSED) {
                    pauseDeadline = null
                    state.setMedia(it.token, null)
                }
            }
            else if (previous == it.packageName && it.playbackState != PlaybackState.STATE_PAUSED)
            {
                val now = SystemClock.uptimeMillis()
                val returning = committed != null && nativeReturnAvailable() && state.allowed && options.returnsMedia(it.packageName) && it.playing &&
                    !reducedMotion() && ValueAnimator.areAnimatorsEnabled()
                if (returning) mediaReturn = MediaReturn(it.token, now + IslandMotion.RETURN_TIMEOUT)
                mediaRevealAt = if (returning || activitySwitch) null else now + IslandMotion.MEDIA_DELAY
            }
        }
        if (pendingRead || sourceChanged) {
            val manager = nativeManager.get()
            if (manager == null) clearMedia()
            else if (options.media && state.allowed) {
                if (!activitySwitch) foregroundBaseline = true
                updateFromNative(manager)
            }
        }
        requestRender()
        // Media and native activities renew their five-second packet on this actual
        // foreground edge, before a rapid opening/closing gesture. No timer or stale
        // lifetime extension; packages already include opt-in and exclusion rules.
        if (packageName in options.returnPackages() || previous in options.returnPackages())
            musicReturnPublisher?.publish(force = true)
    }

    private fun nativeReturnAvailable(): Boolean = options.returnEffectEnabled && nativeReturnRotationSupported &&
        screen?.let { it.width < it.height } == true

    private fun awaitingHome(packageName: String?) = nativeReturnAvailable() && packageName != null && foregroundPackage == IslandMusicReturnSignal.LAUNCHER &&
        previousForegroundPackage == packageName && packageName in options.returnPackages() && confirmedHomePackage != packageName &&
        !reducedMotion() && ValueAnimator.areAnimatorsEnabled() &&
        SystemClock.uptimeMillis() < foregroundChangedAt + IslandMotion.RETURN_TIMEOUT

    private fun returnSourcePackage() = previousForegroundPackage?.takeIf(::awaitingHome) ?: foregroundPackage

    internal fun nativeMusicReturn(frame: IslandMusicReturnSignal.Frame, committedAt: Long = SystemClock.uptimeMillis(),
        progress: IslandReturnProgress? = null) {
        // Publisher transfers the mapping on Main. Reject and release late/foreign-thread
        // deliveries here; the generic onMain helper can discard a disposed callback.
        ModuleHelper.guarded {
            var accepted = false
            try {
                if (disposed || Looper.myLooper() != Looper.getMainLooper() || !nativeReturnAvailable()) return@guarded
                // A missing native commit must not suppress the ordinary island indefinitely.
                // Once its bounded wait falls back, a late mapping cannot restart the handoff.
                if (foregroundPackage == IslandMusicReturnSignal.LAUNCHER && previousForegroundPackage == frame.packageName &&
                    confirmedHomePackage != frame.packageName &&
                    SystemClock.uptimeMillis() >= foregroundChangedAt + IslandMotion.RETURN_TIMEOUT) return@guarded
                pipStateReader?.invoke()?.let(::applyPipSnapshot)
                val activity = liveForPackage(frame.packageName)
                if (activity != null && options.returnsLive(activity.kind, activity.packageName) && frame.packageName == activity.packageName &&
                    frame.user == foregroundUser && frame.user == UserHandle.getUserHandleForUid(activity.uid) && frame.valid() &&
                    !disposed && state.allowed && !reducedMotion() &&
                    ValueAnimator.areAnimatorsEnabled() &&
                    (foregroundPackage == activity.packageName || foregroundPackage == IslandMusicReturnSignal.LAUNCHER) &&
                    committedAt > mediaReturnInvalidatedAt &&
                    (foregroundPackage == activity.packageName && committedAt >= foregroundChangedAt ||
                        foregroundPackage == IslandMusicReturnSignal.LAUNCHER && previousForegroundPackage == activity.packageName)) {
                    if (alreadyAdmitted(activity.key, committedAt)) return@guarded
                    live.activate(activity.key)
                    confirmedHomePackage = activity.packageName
                    returnProgress?.close(); returnProgress = progress; accepted = true
                    liveReturn = LiveReturn(activity.key, activity.packageName, SystemClock.uptimeMillis() + IslandMotion.RETURN_TIMEOUT)
                    render()
                    return@guarded
                }
                val current = media ?: return@guarded
                if (pipSnapshot.blocks(current) || mediaSourceExcluded() ||
                    pipHomeGate?.let { it.confirmed && it.matches(current) } == true || committedAt <= mediaReturnInvalidatedAt) return@guarded
                if (disposed || !state.allowed || !options.returnsMedia(current.packageName) || reducedMotion() || !frame.valid() ||
                    !ValueAnimator.areAnimatorsEnabled() || !current.playing || frame.packageName != current.packageName ||
                    frame.user != foregroundUser || frame.user != current.user ||
                    foregroundPackage != current.packageName && foregroundPackage != IslandMusicReturnSignal.LAUNCHER ||
                    foregroundPackage == IslandMusicReturnSignal.LAUNCHER && foregroundChangedAt > committedAt &&
                        previousForegroundPackage != current.packageName ||
                    foregroundPackage == current.packageName && foregroundChangedAt > committedAt) return@guarded
                if (alreadyAdmitted(current.token, committedAt)) return@guarded
                state.activateMedia(current.token)
                confirmedHomePackage = current.packageName
                returnProgress?.close(); returnProgress = progress; accepted = true
                val now = SystemClock.uptimeMillis()
                if (foregroundPackage == IslandMusicReturnSignal.LAUNCHER && attached && !exiting &&
                    presentation.phase == IslandWindowPresentation.Phase.VISIBLE &&
                    (lastContent as? IslandMediaContent)?.token == current.token) {
                    // A canceled opening may never have displaced the existing island. The
                    // native window can land on that same object without hiding it for 80 ms.
                    mediaReturn = MediaReturn(current.token, now + IslandMotion.RETURN_TIMEOUT)
                    mediaRevealAt = null
                    render()
                    return@guarded
                }
                mediaReturn = MediaReturn(current.token, now + IslandMotion.RETURN_TIMEOUT)
                mediaRevealAt = null
                foregroundBaseline = true
                nativeManager.get()?.let { updateFromNative(it) }
                render()
            } finally { if (!accepted) progress?.close() }
        }
    }

    fun systemActivity(activity: IslandSystemActivity) = onMain {
        if (disposed || !options.enabled || activity.kind !in options.feedback || (!state.allowed && !shadeBlocked)) return@onMain
        val now = SystemClock.uptimeMillis()
        val source = if (activity.kind == IslandSystemKind.RINGER && activity.value == AudioManager.RINGER_MODE_SILENT)
            liveForPackage(foregroundPackage)?.takeIf { it.kind == IslandLiveKind.RECORDER }?.key else null
        systemFeedbackSlot.offer(activity, now, source)?.takeIf { state.allowed }
            ?.let { presentSystemEntry(it, now) }
        scheduleSystemFeedback()
    }

    fun independentSystemAction(kind: IslandSystemKind) = onMain {
        systemFeedbackSlot.independent(kind, SystemClock.uptimeMillis())
    }

    private fun clearSystemActivity() {
        handler.removeCallbacks(systemFeedback)
        systemFeedbackSlot.clear()
        systemPresentation?.let { state.release(it.lease) }
        systemPresentation = null
    }

    private fun pauseSystemFeedback() {
        handler.removeCallbacks(systemFeedback)
        systemPresentation?.let {
            state.release(it.lease)
        }
        systemPresentation = null
    }

    /** At most one pending feedback, with its original deadline even while the shade is open. */
    private fun scheduleSystemFeedback() {
        handler.removeCallbacks(systemFeedback)
        if (disposed || !options.enabled || !state.allowed) return
        val now = SystemClock.uptimeMillis()
        val ready = systemFeedbackSlot.readyAt(now) ?: return
        handler.postAtTime(systemFeedback, ready)
    }

    private fun presentSystemFeedback() {
        if (disposed || !options.enabled || !state.allowed) return
        val now = SystemClock.uptimeMillis()
        val ready = systemFeedbackSlot.readyAt(now) ?: return
        if (ready > now) {
            scheduleSystemFeedback()
            return
        }
        val entry = systemFeedbackSlot.poll(now) ?: return
        presentSystemEntry(entry, now)
    }

    private fun presentSystemEntry(entry: IslandSystemFeedback.Entry, now: Long) {
        if (state.toast(now)?.notificationKey != null) return
        val content = entry.activity.content(context)
        val animation = if (!reducedMotion() && ValueAnimator.areAnimatorsEnabled())
            IslandMotion.ENTER else 0L
        val remaining = entry.expiresAt - now
        if (remaining <= 0) return
        val lease = state.offer(content, now, minOf(remaining, animation + IslandSystemFeedback.DWELL))
        systemPresentation = SystemPresentation(lease, entry.activity, entry.sourceActivity)
        render()
    }

    fun showToast(content: IslandToastContent, duration: Long): IslandActivityState.Lease? {
        if (Looper.myLooper() != Looper.getMainLooper() || disposed || !options.enabled || !options.toast ||
            !state.allowed || content.packageName in options.excludedApps ||
            content.packageName == "com.android.systemui") return null
        if (state.toast(SystemClock.uptimeMillis())?.notificationKey != null) return null
        if (systemPresentation?.let { state.owns(it.lease, SystemClock.uptimeMillis()) } == true) return null
        // A late native recorder Toast keeps its normal native surface; it must not
        // take the island back after that recording has already boarded on Home.
        if (content.packageName != foregroundPackage &&
            liveForPackage(content.packageName)?.kind == IslandLiveKind.RECORDER) return null
        val text = IslandToastText.resolve(content.text, true) ?: return null
        val compact = geometry(label = text) ?: return null
        val expandFeedback = !shell.fitsToast(text, compact.width, compact.gap, compact.height)
        val geometry = if (expandFeedback) geometry(label = text, feedbackExpanded = true) ?: return null else compact
        if (!shell.fitsToast(text, geometry.width, geometry.gap, geometry.height, expandFeedback)) return null
        val value = content.copy(text = text,
            icon = content.icon ?: context.getDrawable(android.R.drawable.ic_dialog_info))
        val lease = state.offer(value, SystemClock.uptimeMillis(), duration)
        forms.select(lease, source = IslandFormState.Source.FEEDBACK)
        if (expandFeedback) forms.expand(SystemClock.uptimeMillis())
        // Only suppress the native Toast window after insertion of this shell actually succeeded.
        if (!render()) { state.release(lease); render(); return null }
        return lease
    }

    fun ownsVolume(lease: IslandActivityState.Lease): Boolean = !disposed && state.allowed &&
        screen?.let { it.width < it.height } == true && volumeLease === lease && state.owns(lease, SystemClock.uptimeMillis())

    fun showVolume(text: String, stream: Int, lease: IslandActivityState.Lease? = null): IslandActivityState.Lease? {
        if (Looper.myLooper() != Looper.getMainLooper() || disposed || !options.enabled ||
            !state.allowed || screen?.let { it.width < it.height } != true || stream < 0 || stream == 10) return null
        val now = SystemClock.uptimeMillis()
        // Brief volume feedback never displaces music, live activities, alerts or another Toast.
        if (state.hasPersistentActivity() || nativeAlertYield) return null
        if (lease != null && (lease !== volumeLease || !state.owns(lease, now))) return null
        if (lease == null && state.toast(now) != null) return null
        val value = IslandToastContent(text, "com.android.systemui", if (text == "0%") volumeMuted else volumeSpeaker)
        val current = lease ?: state.offer(value, now, 2400L).also {
            volumeLease = it
            forms.select(it, source = IslandFormState.Source.FEEDBACK)
        }
        if (lease != null) state.update(lease, value, now + 2400L)
        if (!render()) { state.release(current); volumeLease = null; render(); return null }
        // Rendering may admit a newer native live activity from its coalesced snapshot.
        // Only suppress the volume hint if this exact feedback still owns the drawn slot.
        return current.takeIf { volumeLease === it && state.owns(it, SystemClock.uptimeMillis()) }
    }

    fun releaseToast(lease: IslandActivityState.Lease) = onMain {
        state.release(lease)
        if (volumeLease === lease) volumeLease = null
        render()
    }

    fun notificationPosted(sbn: StatusBarNotification) = onMain {
        // Posting never approves new content or renews its lifetime. Revoke the
        // old action immediately, but let the already accepted pixels retain
        // their original deadline while the native asynchronous bind runs.
        // Clearing/rendering here starts an exit before every same-key update.
        if (chatKey == sbn.key && chatNotification !== sbn) {
            refreshSafety()
            chatOpen = null
            invalidateActions()
        }
    }

    /** Synchronous transaction on the final native heads-up bind; false always retains native UI. */
    fun takeNotification(bound: IslandNotificationAccess.Bound): Boolean {
        val sbn = bound.notification
        if (Looper.myLooper() != Looper.getMainLooper() || disposed || !notificationSourceAllowed(sbn)) return false
        // The native keyguard can lead the status-bar callback. Read it at the
        // takeover boundary, before any notification lease or native mutation.
        refreshSafety()
        if (!state.allowed || !notificationSourceAllowed(sbn) || sbn.packageName == foregroundPackage ||
            sbn.user != foregroundUser || sbn.notification.contentIntent == null) {
            diagnostics.report("notification-source-or-safety"); return false
        }
        val now = SystemClock.uptimeMillis()
        if (chatNotification === sbn) {
            val current = chatLease?.let { attached && !exiting && state.owns(it, now) } == true
            if (current) {
                chatOpen = bound.open // A new native Row may keep the same Sbn and lease.
                chatHidden = bound.hidden
            }
            return current
        }
        val rank = bound.ranking
        val prepared = IslandChatNotifications.prepare(context, sbn, rank.importance,
            rank.matchesInterruptionFilter(), rank.suppressedVisualEffects,
            nativeIcon = bound.icon)
            ?: run { diagnostics.report("notification-native-content"); return false }
        clearChat()
        clearSystemActivity()
        chatKey = sbn.key; chatNotification = sbn; chatOpen = bound.open; chatHidden = bound.hidden
        chatLease = state.offer(prepared, now, 4000)
        if (!render()) { clearChat(); return false }
        if (chatNotification !== sbn || chatOpen !== bound.open ||
            chatLease?.let { state.owns(it, SystemClock.uptimeMillis()) } != true) {
            // Window insertion can re-enter a native privacy update. Reconcile any
            // presentation prepared by the old call before retaining its native alert.
            render()
            return false
        }
        if (!presentationAllowed()) { refreshSafety(); return false }
        ModuleHelper.guarded { shell.sendAccessibilityEvent(android.view.accessibility.AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED) }
        return true
    }

    fun notificationRemoved(key: String) = onMain {
        if (chatKey == key) { clearChat(); render() }
    }

    /** Native sensitivity render passes are events, not a frame/polling subscription. */
    fun notificationPrivacyChanged() = onMain {
        if (chatNotification != null && ModuleHelper.guarded(true) { chatHidden?.invoke() == true }) {
            clearChat(); render()
        }
    }

    fun cancelNotificationTakeover(bound: IslandNotificationAccess.Bound) = onMain {
        // A failed old bind must not clear a newer update with the same key.
        if (chatNotification === bound.notification && chatOpen === bound.open) { clearChat(); render() }
    }

    private fun clearChat() {
        chatLease?.let { state.release(it) }; chatLease = null
        chatKey = null
        chatNotification = null
        chatOpen = null
        chatHidden = null
    }

    fun updateFromNative(owner: Any) = onMain {
        nativeManager = WeakReference(owner)
        if (!options.media || !state.allowed) return@onMain
        readGeneration++
        readJob?.cancel()
        handler.removeCallbacks(nativeRefresh)
        handler.post(nativeRefresh)
    }

    private fun refreshFromNative(owner: Any) {
        if (!options.media || !state.allowed) return
        val nativeSelection = access.controller(owner)
        // A ringing alarm can remove the native media card without ending the music
        // session. Retain our exact OS session through a bounded pause as well, so
        // the existing callback can observe playback returning after the alarm.
        val now = SystemClock.uptimeMillis()
        val retainLoading = media?.loading == true && loadingDeadline?.let { it > now } == true
        val gapDeadline = nativeCardGapDeadline
        val nativePlayer = nativeSelection ?: selected
        if (nativePlayer == null || nativePlayer.sessionToken == destroyedToken) {
            clearMedia()
            requestRender()
            return
        }
        val previous = media
        if (selected != null && selected?.packageName != nativePlayer.packageName && previous?.playing == true &&
            previous.user == foregroundUser && !state.isMediaDismissed(previous.token) &&
            !sourceExcluded(previous.packageName, previous.user, previous.uid)) backgroundPlayer = selected
        val nativeUid = media?.takeIf { it.token == nativePlayer.sessionToken }?.uid ?: IslandMediaIdentity.uid(nativePlayer)
        val nativeUser = nativeUid?.let { UserHandle.getUserHandleForUid(it) }
        val independent = backgroundPlayer?.takeIf { candidate ->
            if (!sourceExcluded(nativePlayer.packageName, nativeUser, nativeUid) || candidate.packageName == nativePlayer.packageName ||
                candidate.packageName in options.excludedApps || state.isMediaDismissed(candidate.sessionToken)) false
            else {
                val uid = media?.takeIf { it.token == candidate.sessionToken }?.uid ?: IslandMediaIdentity.uid(candidate)
                val user = uid?.let { UserHandle.getUserHandleForUid(it) }
                user == foregroundUser && !sourceExcluded(candidate.packageName, user, uid)
            }
        }
        val proposed = independent ?: nativePlayer
        val controller = selected?.takeIf { it.sessionToken == proposed.sessionToken } ?: proposed
        if (selected !== controller) {
            clearMedia(keepBackground = true)
            selected = controller
        }
        nativeCardGapDeadline = if (nativeSelection != null || independent != null) null
            else nativeCardGapDeadline ?: Long.MAX_VALUE
        val metadata = if (independent == null && nativeSelection != null) access.metadata(owner) else null
        val readUser = foregroundUser
        val readOptions = options
        val currentIconEpoch = iconEpoch
        val retained = media?.takeIf { it.token == controller.sessionToken }
        val retainTrackSwitch = retained != null && mediaSwitchDeadline > now
        val generation = ++readGeneration
        readJob?.cancel()
        readJob = scope.launch {
            val prepared = withContext(ioDispatcher) {
                snapshotMutex.withLock {
                    ensureActive()
                    // Native-card loss is an event, not permission to run synchronous Binder
                    // queries on Main. Keep the exact selected candidate and existing loading /
                    // paused-gap policy; a newer native selection cancels this same read job.
                    val valid = nativeSelection != null || retainLoading || retainTrackSwitch || ModuleHelper.guarded(false) {
                        val playback = nativePlayer.playbackState?.state
                        (playback == PlaybackState.STATE_PLAYING || playback == PlaybackState.STATE_PAUSED &&
                            gapDeadline?.let { it > now } != false) &&
                            context.getSystemService(android.media.session.MediaSessionManager::class.java)
                                ?.getActiveSessions(null)?.any { it.sessionToken == nativePlayer.sessionToken &&
                                    it.packageName == nativePlayer.packageName } == true
                    }
                    ensureActive()
                    if (!valid) return@withLock null
                    val playback = controller.playbackState?.state
                    if (independent != null && !retainTrackSwitch && playback != PlaybackState.STATE_PLAYING &&
                        !(retained != null && playback != null && IslandMediaPolicy.loading(playback))) null
                    else prepare(controller, if (independent != null || nativeSelection == null) controller.metadata else metadata,
                        readOptions, currentIconEpoch, retained, retainTrackSwitch)
                }
            }
            if (disposed || !state.allowed || generation != readGeneration || readUser != foregroundUser ||
                nativeManager.get() !== owner ||
                selected?.sessionToken != controller.sessionToken) return@launch
            val now = SystemClock.uptimeMillis()
            foregroundBaseline = false
            if (prepared == null) {
                clearMedia()
            } else {
                if (nativeCardGapDeadline != null) {
                    if (prepared.playbackState == PlaybackState.STATE_PAUSED) {
                        if (nativeCardGapDeadline == Long.MAX_VALUE)
                            nativeCardGapDeadline = now + IslandMotion.NATIVE_CARD_GAP_LIFETIME
                    } else if (prepared.playing || prepared.loading) nativeCardGapDeadline = Long.MAX_VALUE
                }
                if (sessionJob == null) watchSession(controller)
                if (prepared.playing && prepared.user == foregroundUser && prepared.uid != null && prepared.user != null &&
                    !sourceExcluded(prepared.packageName, prepared.user, prepared.uid))
                    recentMedia = RecentMedia(prepared.token, prepared.packageName, prepared.user, prepared.uid)
                val playbackBeforeRead = observedPlaybackState
                observedPlaybackState = prepared.playbackState
                if (mediaRevealAt?.let { now >= it } == true) mediaRevealAt = null
                if (prepared.loading) {
                    cancelMediaReturn()
                    pauseDeadline = null
                    if (retainTrackSwitch) loadingDeadline = mediaSwitchDeadline
                    else if (loadingDeadline == null) loadingDeadline = if (retained != null &&
                        displayedMedia == prepared.token) Long.MAX_VALUE else 0L
                    // Explicit buffering has a live owner and needs no polling or
                    // timeout. A following ambiguous PAUSED signal gets bounded grace.
                    if (!IslandMediaPolicy.loading(prepared.playbackState) && loadingDeadline == Long.MAX_VALUE)
                        loadingDeadline = now + IslandMotion.LOADING_LIFETIME
                    media = prepared
                    state.setMedia(prepared.token, prepared.takeIf { loadingDeadline?.let { now < it } == true })
                    if (shadeBaseline) { shadeBaseline = false; clearShadePlayback() }
                    requestRender()
                    return@launch
                }
                loadingDeadline = null
                val paused = prepared.playbackState == PlaybackState.STATE_PAUSED
                if (!prepared.playing || mediaReturn?.token?.let { it != prepared.token } == true) {
                    cancelMediaReturn()
                }
                // Repeated native snapshots are not new activity. A real pause/resume edge
                // of the selected session may re-open an explicitly dismissed island.
                val previous = media?.takeIf { it.token == prepared.token }?.playbackState
                val fromShade = shadeBaseline
                shadeBaseline = false
                if (!fromShade && IslandMediaPolicy.pauseResume(previous, prepared.playbackState)) state.allowMediaAgain()
                // Only a real callback while dragging can start a new pause lifetime. A
                // changed snapshot after a hidden period is insufficient to invent activity.
                if (fromShade && paused && (previous != PlaybackState.STATE_PAUSED ||
                        shadePlaybackReactivated && shadePlaybackState == PlaybackState.STATE_PAUSED)) {
                    val remaining = if (displayedMedia == prepared.token && shadePlaybackReactivated && shadePlaybackState == PlaybackState.STATE_PAUSED)
                        shadePlaybackAt + IslandMotion.PAUSE_LIFETIME - now else 0L
                    if (remaining <= 0L) {
                        media = prepared; pauseDeadline = null; mediaRevealAt = null
                        state.setMedia(prepared.token, null); clearShadePlayback(); requestRender(); return@launch
                    }
                    pauseDeadline = shadePlaybackAt + IslandMotion.PAUSE_LIFETIME -
                        if (!reducedMotion() && ValueAnimator.areAnimatorsEnabled()) IslandMotion.EXIT else 0L
                }
                // Privacy/owner rebinding clears the observed media, so an old paused
                // background snapshot still cannot start a new pause grace period.
                if (paused && media == null) {
                    media = prepared
                    state.setMedia(prepared.token, null)
                    pauseDeadline = null
                    requestRender()
                    return@launch
                }
                // Pause grace belongs to music already on screen. A retained PLAYING
                // snapshot inside the player, a pending entrance or an unrelated Toast
                // is not visible music and must not create a new paused island on Home.
                val visibleMedia = presentation.phase == IslandWindowPresentation.Phase.VISIBLE &&
                    displayedMedia == prepared.token && attached && !exiting && prepared.packageName != foregroundPackage &&
                    (lastContent as? IslandMediaContent)?.token == prepared.token
                if (paused && !fromShade && previous != PlaybackState.STATE_PAUSED && !visibleMedia) {
                    mediaRevealAt = null; pauseDeadline = null; media = prepared
                    state.setMedia(prepared.token, null); requestRender(); return@launch
                }
                if (!paused) {
                    if (previous == PlaybackState.STATE_PAUSED && !visibleMedia) displayedMedia = null
                    pauseDeadline = null
                    if (!attached && mediaRevealAt == null &&
                        (media == null || previous == PlaybackState.STATE_PAUSED))
                        mediaRevealAt = now + IslandMotion.MEDIA_DELAY
                } else if (previous != PlaybackState.STATE_PAUSED && !fromShade) {
                    mediaRevealAt = null
                    val exitLead = if (!reducedMotion() && ValueAnimator.areAnimatorsEnabled()) IslandMotion.EXIT else 0L
                    pauseDeadline = now + IslandMotion.PAUSE_LIFETIME - exitLead
                }
                media = prepared
                state.setMedia(prepared.token, if (paused && pauseDeadline?.let { now < it } != true) null else prepared)
                if (prepared.playing && previous == PlaybackState.STATE_PAUSED && playbackBeforeRead != PlaybackState.STATE_PLAYING)
                    state.activateMedia(prepared.token)
                if (fromShade) clearShadePlayback()
            }
            requestRender()
        }
    }

    private fun watchSession(controller: MediaController) {
        val epoch = sessionEpoch
        val callback = object : MediaController.Callback() {
            override fun onPlaybackStateChanged(state: PlaybackState?) = ModuleHelper.guarded {
                onMain {
                    if (epoch == sessionEpoch && selected?.sessionToken == controller.sessionToken &&
                        (this@IslandActivityController.state.allowed || shadeBlocked)) {
                        // Observe the edge before coalescing the IO read: a quick pause/play
                        // pair can otherwise collapse into the same final PLAYING snapshot.
                        val observingShade = shadeBlocked || shadeBaseline
                        val previous = if (observingShade) shadePlaybackState ?: observedPlaybackState
                            ?: media?.playbackState else observedPlaybackState ?: media?.playbackState
                        if (state != null && IslandMediaPolicy.pauseResume(previous, state.state)) {
                            this@IslandActivityController.state.allowMediaAgain()
                            if (state.state == PlaybackState.STATE_PLAYING)
                                this@IslandActivityController.state.activateMedia(controller.sessionToken)
                            if (state.state != PlaybackState.STATE_PAUSED &&
                                (!this@IslandActivityController.state.allowed || exiting ||
                                    presentation.phase != IslandWindowPresentation.Phase.VISIBLE ||
                                    (lastContent as? IslandMediaContent)?.token != controller.sessionToken)) displayedMedia = null
                            if (observingShade) shadePlaybackReactivated = true
                            if (state.state != PlaybackState.STATE_PAUSED && (!attached || exiting))
                                mediaRevealAt = SystemClock.uptimeMillis() + IslandMotion.MEDIA_DELAY
                        }
                        if (state != null) observedPlaybackState = state.state
                        if (observingShade && state != null) {
                            if (state.state != previous) shadePlaybackAt = SystemClock.uptimeMillis()
                            shadePlaybackState = state.state
                        }
                        if (!shadeBlocked) nativeManager.get()?.let { updateFromNative(it) }
                    }
                }
            }
            override fun onMetadataChanged(metadata: MediaMetadata?) = ModuleHelper.guarded {
                onMain {
                    if (epoch == sessionEpoch && selected?.sessionToken == controller.sessionToken && state.allowed)
                        nativeManager.get()?.let { updateFromNative(it) }
                }
            }
            override fun onSessionDestroyed() = ModuleHelper.guarded {
                onMain {
                    if (epoch != sessionEpoch || selected?.sessionToken != controller.sessionToken) return@onMain
                    destroyedToken = controller.sessionToken
                    if (recentMedia?.token == controller.sessionToken) recentMedia = null
                    state.sessionDestroyed(controller.sessionToken)
                    clearMedia()
                    render()
                }
            }
        }
        // Watch only the native-selected session. Some apps publish transport state without
        // a native metadata change; callback reads coalesce through the existing snapshot job.
        sessionJob = scope.launch(ioDispatcher) {
            sessionMutex.withLock {
                try {
                    ensureActive()
                    controller.registerCallback(callback, handler)
                    awaitCancellation()
                } finally {
                    withContext(NonCancellable + ioDispatcher) {
                        ModuleHelper.guarded { controller.unregisterCallback(callback) }
                    }
                }
            }
        }
    }

    private fun prepare(controller: MediaController, metadata: MediaMetadata?, options: IslandOptions,
        epoch: Long, retained: IslandMediaContent?, retainTrackSwitch: Boolean = false): IslandMediaContent? = try {
        val playback = controller.playbackState
        val pkg = controller.packageName
        if (!options.acceptsMedia(pkg)) null
        else if (retainTrackSwitch && retained != null && playback?.state != PlaybackState.STATE_PLAYING)
            retained.copy(playing = false, actions = playback?.actions ?: retained.actions,
                playbackState = playback?.state ?: PlaybackState.STATE_NONE, awaitingPlayback = true)
        else if (playback == null || !IslandMediaPolicy.active(playback.state)) null
        else if (retained != null && metadata?.getText(MediaMetadata.METADATA_KEY_TITLE).isNullOrBlank() &&
            retained.title != appIcon?.label)
            retained.copy(playing = false, actions = playback.actions, playbackState = playback.state, awaitingPlayback = true)
        else if (retained != null && (IslandMediaPolicy.loading(playback.state) ||
                retained.loading && playback.state == PlaybackState.STATE_PAUSED))
            retained.copy(playing = false, actions = playback.actions, playbackState = playback.state,
                awaitingPlayback = true)
        else {
            // Capacity one, owned by this selected session. Configuration, selection, privacy and
            // disposal invalidate it; cancellation cannot publish an icon after invalidation.
            val cached = appIcon?.takeIf { it.token == controller.sessionToken && it.epoch == epoch }
            val icon = cached ?: run {
                val app = context.packageManager.getApplicationInfo(pkg, 0)
                AppIcon(controller.sessionToken, epoch,
                    context.packageManager.getApplicationLabel(app).toString().take(160),
                    context.packageManager.getApplicationIcon(app))
                    .also { candidate ->
                        synchronized(iconCacheLock) {
                            if (iconEpoch == epoch) appIcon = candidate
                        }
                    }
            }
            val title = metadata?.getText(MediaMetadata.METADATA_KEY_TITLE)?.toString()?.take(160)
                ?.takeUnless { it.isBlank() } ?: icon.label
            val uid = IslandMediaIdentity.uid(controller)
            val cover = prepareArtwork(metadata, epoch)
            IslandMediaContent(controller.sessionToken, pkg, title,
                metadata?.getText(MediaMetadata.METADATA_KEY_ARTIST)?.toString()?.take(160),
                cover ?: icon.drawable,
                IslandMediaPolicy.playing(playback.state), playback.actions, playback.state,
                uid?.let { UserHandle.getUserHandleForUid(it) }, uid, artwork = cover != null)
        }
    } catch (error: Throwable) {
        FatalErrors.unwrapAndRethrowIfFatal(error)
        if (error is CancellationException) throw error
        XposedHelpers.log("Dynamic Island media snapshot", error)
        null
    }

    private fun invalidateIcon() {
        synchronized(iconCacheLock) {
            iconEpoch++
            appIcon = null
            artwork = null
        }
    }

    private fun prepareArtwork(metadata: MediaMetadata?, epoch: Long): Drawable? {
        val source = metadata?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
            ?: metadata?.getBitmap(MediaMetadata.METADATA_KEY_ART)
            ?: metadata?.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON) ?: return null
        if (source.isRecycled || source.width <= 0 || source.height <= 0) return null
        val generation = source.generationId
        val previous = artwork?.takeIf { it.epoch == epoch && !it.drawable.bitmap.isRecycled }
        if (previous != null && previous.source.get() === source && previous.generation == generation) return previous.drawable
        val scale = minOf(1f, 128f / source.width, 128f / source.height)
        val bitmap = if (scale == 1f) source else Bitmap.createScaledBitmap(source,
            (source.width * scale).toInt().coerceAtLeast(1), (source.height * scale).toInt().coerceAtLeast(1), true)
        // Compare mirrored callbacks on the worker before copying any small mutable
        // cover. A player may overwrite its buffer while the old frame is still visible.
        val same = previous?.drawable?.takeIf {
            it.bitmap.width == bitmap.width && it.bitmap.height == bitmap.height && it.bitmap.sameAs(bitmap)
        }
        val pixels = if (same == null && bitmap === source && source.isMutable) {
            source.copy(source.config ?: Bitmap.Config.ARGB_8888, false) ?: return null
        } else bitmap
        val changed = source.isRecycled || source.generationId != generation
        if ((changed || same != null) && pixels !== source && pixels !== previous?.drawable?.bitmap) pixels.recycle()
        if (changed) return null
        val prepared = Artwork(WeakReference(source), generation, epoch, same ?: BitmapDrawable(context.resources, pixels))
        synchronized(iconCacheLock) { if (iconEpoch == epoch) artwork = prepared }
        return prepared.drawable
    }

    private fun cancelMediaReturn() {
        mediaReturn?.let { pending ->
            // Revoking the opt-in before entry restores the ordinary entrance deadline.
            mediaRevealAt?.let { mediaRevealAt = maxOf(it, pending.expiresAt) }
        }
        mediaReturn = null
        if (liveReturn == null) { returnProgress?.close(); returnProgress = null }
        if ((lastContent as? IslandToastContent)?.liveActivity == null && liveReturn == null) shell.cancelNativeArrival()
    }

    /** A late confirmation of the same native commit cannot replay its ordinary admission. */
    private fun alreadyAdmitted(identity: Any, committedAt: Long) = attached && !exiting &&
        lastArrivalIdentity == identity && committedAt <= lastArrivalAt

    private fun clearMedia(keepBackground: Boolean = false) {
        if (!keepBackground) backgroundPlayer = null
        spectrum?.stop()
        sessionEpoch++
        invalidateIcon()
        actionEpoch++
        readGeneration++
        readJob?.cancel(); readJob = null
        sessionJob?.cancel(); sessionJob = null
        actionJob?.cancel(); actionJob = null
        selected = null
        media = null
        displayedMedia = null
        foregroundBaseline = false
        pauseDeadline = null
        nativeCardGapDeadline = null
        loadingDeadline = null
        mediaSwitchDeadline = 0L
        observedPlaybackState = null
        mediaRevealAt = null
        cancelMediaReturn()
        shadeBaseline = false
        clearShadePlayback()
        state.setMedia(null, null)
    }

    private fun clearShadePlayback() {
        shadePlaybackState = null; shadePlaybackAt = 0; shadePlaybackReactivated = false
    }

    private data class Geometry(val width: Int, val height: Int, val top: Int, val gap: Int, val maximumWidth: Int, val left: Int)
    private fun refreshGeometry() {
        val manager = window ?: return
        val generation = ++geometryGeneration
        geometryJob?.cancel()
        geometryJob = scope.launch {
            val measured = withContext(ioDispatcher) {
                geometryMutex.withLock {
                    ensureActive()
                    val metrics = manager.currentWindowMetrics
                    val cutout = metrics.windowInsets.displayCutout
                    val hole = cutout?.boundingRectTop
                    val safe = metrics.windowInsets.getInsetsIgnoringVisibility(android.view.WindowInsets.Type.systemBars() or
                        android.view.WindowInsets.Type.displayCutout())
                    // Rounded corners are not display-cutout insets. Use their physical
                    // inner edges conservatively; this is read only on geometry changes.
                    val leftCorner = metrics.windowInsets.getRoundedCorner(android.view.RoundedCorner.POSITION_TOP_LEFT)?.radius ?: 0
                    val rightCorner = metrics.windowInsets.getRoundedCorner(android.view.RoundedCorner.POSITION_TOP_RIGHT)?.radius ?: 0
                    Screen(metrics.bounds.width(), metrics.bounds.height(), hole?.width() ?: 0,
                        if (hole != null && !hole.isEmpty) hole.bottom - minOf(hole.width(), hole.height()) else -1,
                        if (hole != null && !hole.isEmpty) hole.bottom - minOf(hole.width(), hole.height()) * .5f else -1f,
                        maxOf(safe.left, cutout?.safeInsetLeft ?: 0),
                        metrics.bounds.width() - maxOf(safe.right, cutout?.safeInsetRight ?: 0),
                        hole?.left ?: 0, hole?.right ?: 0, hole?.bottom ?: 0, hole?.top ?: 0, safe.top, leftCorner, rightCorner)
                }
            }
            if (!disposed && generation == geometryGeneration) { screen = measured; render() }
        }
    }

    private fun geometry(label: String? = null, mediaOnly: Boolean = false, idle: Boolean = false,
        returnActivity: IslandToastContent? = null, feedbackExpanded: Boolean = false): Geometry? {
        if (!touchWindow.inputRegionAvailable) return null
        val bounds = screen ?: return null
        val now = SystemClock.uptimeMillis()
        val feedback = (returnActivity ?: state.toast(now) ?: state.activity(now))?.takeIf { label == null && !mediaOnly }
        val heightDp = if (options.automaticHeight) IslandSizing.automaticHeight(
            (IslandPosition.cameraHeight(bounds.holeWidth, bounds.holeBottom - bounds.holePhysicalTop) /
                context.resources.displayMetrics.density).toInt(),
            (bounds.statusBarHeight / context.resources.displayMetrics.density).toInt()) else options.height
        shell.contentHeight(heightDp)
        val caption = label ?: feedback?.let {
            if (it.status) it.detail?.takeIf(String::isNotBlank) ?: it.text else it.text
        }
        val centered = options.position == 1
        val landscape = bounds.width >= bounds.height
        val edge = if (landscape) dp(IslandSizing.LANDSCAPE_EDGE_DP) else if (centered) dp(IslandSizing.SCREEN_EDGE_DP) else 0
        val insetMargin = if (landscape) dp(IslandSizing.LANDSCAPE_SAFE_MARGIN_DP) else 0
        val offset = dp(SystemUIStrongToastHooks.currentSnapshot()?.islandOffsetDp ?: 0)
        val anchor = if (bounds.holeTop >= 0) bounds.holeTop else dp(8)
        val placementTop = (anchor + offset).coerceAtLeast(0)
        // The body may grow at most 14% around its centre; reserve that top excursion.
        val motionTop = (placementTop - dp(heightDp) * 7 / 100).coerceAtLeast(0)
        val safeLeft = maxOf(bounds.safeLeft + insetMargin, edge, IslandPosition.cornerInset(bounds.leftCorner, motionTop))
        val safeRight = minOf(bounds.safeRight - insetMargin, bounds.width - edge,
            bounds.width - IslandPosition.cornerInset(bounds.rightCorner, motionTop))
        val safeWidth = (safeRight - safeLeft).coerceAtLeast(0)
        val contentWidth = if (landscape) minOf(safeWidth, dp(IslandSizing.LANDSCAPE_MAX_WIDTH_DP)) else safeWidth
        val gap = if (centered) maxOf(dp(40), bounds.holeWidth + dp(16)) else 0
        val center = if (bounds.holeWidth > 0) (bounds.holeLeft + bounds.holeRight) * .5f else bounds.width * .5f
        val nativeClearance = if (centered && options.automaticWidth)
            DynamicIslandStatusBarFade.measuredCompactClearance(bounds.width, center) else null
        val clearance = if (centered && options.automaticWidth) minOf(nativeClearance ?: dp(IslandSizing.SHORT_DP), contentWidth)
            else contentWidth
        val density = context.resources.displayMetrics.density
        val expanded = !idle && !mediaOnly && (feedbackExpanded || label == null &&
            (if (returnActivity != null) IslandMotionCoordinator.prefersLong(returnActivity) else forms.expanded))
        val compactMaximumWidth = IslandSizing.maximumWidth(density, bounds.width, clearance,
            shortDp = options.shortWidth, longDp = options.longWidth, manual = !options.automaticWidth,
            heightDp = heightDp, centered = centered)
        val naturalShortWidth = IslandSizing.collapsed(density, bounds.width, clearance, gap, dp(24).toFloat(),
            dp(24).toFloat(), shortDp = options.shortWidth, longDp = options.longWidth,
            manual = !options.automaticWidth, heightDp = heightDp, centered = centered).coerceAtMost((contentWidth - dp(IslandSizing.FORM_GAP_DP)).coerceAtLeast(0))
        val plainFeedback = label != null || feedback?.let {
            !it.status && it.notificationKey == null && it.liveActivity == null && it.detail.isNullOrBlank()
        } == true
        val shortWidth = if (feedback?.status == true && options.automaticWidth && !caption.isNullOrBlank())
            shell.toastWidth(caption, naturalShortWidth, IslandSizing.expandedMaximum(density,bounds.width,contentWidth,heightDp), gap, dp(heightDp), expanded = false,
                status = true, offset = if (centered) maxOf(0, -dp(options.horizontalOffset)).toFloat() else 0f)
            else if (plainFeedback && options.automaticWidth && !caption.isNullOrBlank())
            shell.toastWidth(caption, minOf(compactMaximumWidth, maxOf(dp(heightDp * 2),
                gap + dp(2 * (IslandSizing.EDGE_DP + 24)))), compactMaximumWidth, gap, dp(heightDp), expanded = false)
            else naturalShortWidth
        val maximumWidth = if (expanded && options.automaticWidth) {
            val primary = caption ?: media?.title.orEmpty()
            val detail = if (label != null) "" else feedback?.detail ?: media?.artist.orEmpty()
            val split = detail.isNotBlank() && detail != primary && feedback?.liveActivity?.clock == null
            val content = if (split) maxOf(shell.textWidth(primary) * .94f + dp(32),
                shell.textWidth(detail) * if (feedback == null) .82f else .94f)
                else maxOf(shell.textWidth(primary) * .94f, shell.textWidth(detail) * .82f)
            val maximum = IslandSizing.expanded(density, bounds.width, contentWidth, gap,
                content, heightDp, centered, shortWidth)
            if (plainFeedback && !caption.isNullOrBlank()) {
                val minimum = IslandSizing.expanded(density, bounds.width, contentWidth, gap,
                    0f, heightDp, centered, shortWidth)
                shell.toastWidth(caption, minimum, maximum, gap, dp(heightDp))
            } else maximum
        } else if (expanded) maxOf(compactMaximumWidth, shortWidth + dp(IslandSizing.FORM_GAP_DP)).coerceAtMost(contentWidth)
        else compactMaximumWidth
        val width = when {
            idle -> IslandSizing.idleWidth(density, dp(heightDp), bounds.holeWidth, shortWidth, options.idleWidth)
            expanded -> maximumWidth
            else -> shortWidth
        }
        val requiredCaption = caption?.let { text ->
            val measured = shell.textWidth(text)
            (measured + dp(64) + 1).toInt()
        } ?: dp(88)
        val minimumWidth = if (idle) minOf(width, maxOf(dp(heightDp), bounds.holeWidth + dp(16)))
            else if (centered) dp(100) + gap else minOf(width, maxOf(dp(88), if(feedback?.status==true) 0 else requiredCaption))
        val smallest = if (options.idle) IslandSizing.idleWidth(density, dp(heightDp), bounds.holeWidth, shortWidth, options.idleWidth) else shortWidth
        val cameraLimit = IslandSizing.horizontalOffsetLimit(shortWidth, smallest, gap, dp(IslandSizing.EDGE_DP + 24))
        val offsetLimit = if (nativeClearance != null) minOf(cameraLimit,
            ((nativeClearance - compactMaximumWidth) / 2).coerceAtLeast(0)) else cameraLimit
        val horizontalOffset = if (centered && bounds.holeWidth > 0) dp(options.horizontalOffset).coerceIn(-offsetLimit, offsetLimit)
            else dp(options.horizontalOffset)
        val placement = IslandPosition.layout(width, dp(heightDp), minimumWidth,
            safeLeft, safeRight, options.position, horizontalOffset,
            placementTop, gap, bounds.holeLeft, bounds.holeRight,
            bounds.holePhysicalTop, bounds.holeBottom, dp(8)) ?: return null
        val height = if (feedback?.status == true)
            shell.statusHeight(caption ?: feedback.text, placement.width, placement.gap, dp(heightDp),
                offset = if (centered && bounds.holeWidth > 0) center-placement.left-placement.width*.5f else 0f,
                shortLabel = feedback.statusShortLabel) ?: return null
            else dp(heightDp)
        val besideCamera = !centered && bounds.holeWidth > 0 && placement.top < bounds.holeBottom &&
            placement.top + height > bounds.holePhysicalTop
        val animationLeft = if (besideCamera && options.position == 2) maxOf(safeLeft, bounds.holeRight + dp(8)) else safeLeft
        val animationRight = if (besideCamera && options.position == 0) minOf(safeRight, bounds.holeLeft - dp(8)) else safeRight
        val elasticMaximum = IslandSizing.elasticMaximum(placement.width, placement.left,
            animationLeft, animationRight, density).let { if (landscape) minOf(it, contentWidth) else it }
        // Layout's compact width is a resting/content bound, not the physical
        // system-container clip used by receive/press. elasticMaximum already
        // reserves corners, the camera side, landscape and both screen edges.
        return Geometry(placement.width, height, placement.top, placement.gap, elasticMaximum, placement.left)
    }

    private fun liveReturnFrame(now: Long): IslandMusicReturnSignal.Frame? {
        if (nativeAlertYield || !nativeReturnAvailable()) return null
        val current = liveForPackage(returnSourcePackage()) ?: state.activity(now)?.liveActivity ?: return null
        if (!options.returnsLive(current.kind, current.packageName) ||
            foregroundUser != UserHandle.getUserHandleForUid(current.uid) || state.toast(now) != null) return null
        val geometry = geometry(returnActivity = liveContent?.takeIf { it.liveActivity?.key == current.key } ?: liveToast(current)) ?: return null
        return returnFrame(current.packageName, UserHandle.getUserHandleForUid(current.uid), geometry)
    }

    private fun returnFrame(packageName: String, user: UserHandle, geometry: Geometry): IslandMusicReturnSignal.Frame? {
        val bounds = screen ?: return null
        val left = geometry.left.toFloat(); val right = left + geometry.width
        val seed = maxOf(geometry.height, bounds.holeWidth).toFloat().coerceAtMost(geometry.width.toFloat())
        var contactLeft = (left + right - seed) * .5f
        var contactRight = contactLeft + seed
        val sourceOwnsVisible = (lastContent as? IslandMediaContent)?.packageName == packageName ||
            (lastContent as? IslandToastContent)?.liveActivity?.packageName == packageName
        val leavingForSource = sourceOwnsVisible && foregroundPackage == packageName
        val keepsIdle = options.idle && !forms.idleSuppressed
        if ((!leavingForSource || keepsIdle) && attached && !exiting && shell.alpha > .05f && shell.visibility == View.VISIBLE) {
            // Read the current presentation once per native request/state event.
            // The centered window's extra input margin is outside screen geometry.
            val currentLeft = shell.left - touchWindow.margin + shell.translationX + shell.pivotX * (1f - shell.scaleX)
            val currentRight = currentLeft + shell.width * shell.scaleX
            var low = maxOf(left, currentLeft); var high = minOf(right, currentRight)
            if (leavingForSource) {
                val idleWidth = this.geometry(idle = true)?.width?.toFloat() ?: seed
                val width = minOf(high - low, idleWidth)
                low = (low + high - width) * .5f; high = low + width
            }
            if (high > low) { contactLeft = low; contactRight = high }
        }
        return IslandMusicReturnSignal.Frame(packageName, user, left, geometry.top.toFloat(), right,
            (geometry.top + geometry.height).toFloat(), bounds.width, bounds.height, contactLeft, contactRight)
    }

    private fun publishMusicReturn() {
        val activity = liveForPackage(returnSourcePackage()) ?: state.activity(SystemClock.uptimeMillis())?.liveActivity
        val enabled = !disposed && !nativeAlertYield && options.enabled && nativeReturnAvailable() && options.returnPackages().isNotEmpty() &&
            !reducedMotion() && ValueAnimator.areAnimatorsEnabled() &&
            (!mediaSourceExcluded() || activity?.let { options.returnsLive(it.kind, it.packageName) } == true)
        if (!enabled) {
            val old = musicReturnPublisher
            musicReturnPublisher = null
            old?.let { ModuleHelper.guarded { it.close() } }
            return
        }
        val publisher = musicReturnPublisher ?: IslandMusicReturnSignal.Publisher(context.applicationContext,
            handler, scope, ioDispatcher, onCommit = ::nativeMusicReturn) {
            pipStateReader?.invoke()?.let(::applyPipSnapshot)
            val now = SystemClock.uptimeMillis()
            val foregroundMedia = state.uncoveredMedia()?.let {
                it.packageName == foregroundPackage || awaitingHome(it.packageName)
            } == true
            val current = state.mediaForReturn(now, foregroundMedia)
            val liveFrame = if (state.allowed && (!foregroundMedia || current == null)) liveReturnFrame(now) else null
            val bounds = screen
            if (liveFrame != null) liveFrame
            else if (!state.allowed || current?.playing != true || current.user == null || mediaSourceExcluded(current) || pipSnapshot.blocks(current) ||
                pipHomeGate?.let { it.confirmed && pipHomeBlocked(current = current) } == true ||
                current.user != foregroundUser || !options.returnsMedia(current.packageName) ||
                bounds == null) null
            else geometry(mediaOnly = true)?.let { geometry ->
                returnFrame(current.packageName, current.user, geometry)
            }
        }.also { musicReturnPublisher = it }
        publisher.publish()
    }

    private var nativeAlertYield = false

    private fun render(): Boolean {
        if (renderQueued) { handler.removeCallbacks(renderLatest); renderQueued = false }
        // A Shell-thread event may precede its queued Main delivery. Read its already-published
        // scalar snapshot at the commit boundary; this performs no native query or polling.
        pipStateReader?.invoke()?.let(::applyPipSnapshot)
        handler.removeCallbacks(expiry)
        val now = SystemClock.uptimeMillis()
        val homeReturnDeadline = (foregroundChangedAt + IslandMotion.RETURN_TIMEOUT)
            .takeIf { awaitingHome(previousForegroundPackage) }
        if (nativeCardGapDeadline?.let { it != Long.MAX_VALUE && now >= it } == true) clearMedia()
        if (pauseDeadline?.let { now >= it } == true) state.setMedia(null, null)
        if (loadingDeadline?.let { it > 0L && now >= it } == true) {
            loadingDeadline = 0L
            state.setMedia(null, null)
        }
        if (mediaRevealAt?.let { now >= it } == true) mediaRevealAt = null
        state.mediaEligible = mediaRevealAt == null && !shadeBaseline && !foregroundBaseline && media?.let {
            it.packageName != foregroundPackage && !awaitingHome(it.packageName) && !mediaSourceExcluded(it) && !pipHomeBlocked(it)
        } == true
        selectLive()
        nativeAlertYield = screen?.let { it.width > it.height } == true &&
            live.nativeClockAlert(options.liveKinds, options.excludedApps,
                if (foregroundUser == contextUser) context.applicationInfo.uid / 100000 else -1)
        if (liveReturn?.let { now >= it.expiresAt || liveForPackage(it.packageName)?.key != it.key } == true ||
            !state.allowed || !options.liveReturn || reducedMotion() || !ValueAnimator.areAnimatorsEnabled()) liveReturn = null
        // Floating ownership filters only that media source. Other selected content and
        // the idle capsule still use this same window and finite transition clock.
        if (mediaSourceExcluded()) { cancelMediaReturn(); mediaRevealAt = null }
        if (media?.let(pipSnapshot::blocks) == true) {
            // PiP owns its video window even when a parallel media island is permitted.
            cancelMediaReturn()
        }
        publishMusicReturn()
        if (mediaReturn?.let { now >= it.expiresAt } == true || !state.allowed ||
            !options.mediaReturn || reducedMotion() || !ValueAnimator.areAnimatorsEnabled()) {
            cancelMediaReturn()
        }
        if (chatLease?.let { !state.owns(it, now) } == true) clearChat()
        if (systemPresentation?.let { state.owns(it.lease, now) } != true) systemPresentation = null
        scheduleSystemFeedback()
        if (mediaRevealAt?.let { now >= it } == true) mediaRevealAt = null
        val shadeIdle = !state.allowed && idleShadeAllowed()
        if (shadeBlocked && !state.allowed && !shadeIdle) {
            val deadline = listOfNotNull(nativeCardGapDeadline?.takeIf { it > now && it < Long.MAX_VALUE },
                pauseDeadline?.takeIf { it > now }, loadingDeadline?.takeIf { it > now && it < Long.MAX_VALUE }, mediaRevealAt?.takeIf { it > now },
                mediaReturn?.expiresAt?.takeIf { it > now }, homeReturnDeadline).minOrNull()
            if (!disposed && deadline != null) handler.postAtTime(expiry, deadline)
            hide(animate = true)
            return false
        }
        // A native activity may have hidden this slot when the source became foreground.
        // Recheck at selection time so ending native preemption cannot resurrect that notice.
        if (state.toast(now)?.let { it.notificationKey != null && it.packageName == foregroundPackage } == true) {
            clearChat(); state.clearToast()
        }
        volumeLease?.let {
            if (!state.owns(it, now) || state.hasPersistentActivity() || !state.allowed || nativeAlertYield ||
                screen?.let { it.width < it.height } != true) {
                state.release(it)
                volumeLease = null
            }
        }
        val toast = (state.toast(now) ?: state.activity(now)).takeIf { state.allowed }
            ?.takeUnless { it.liveActivity != null && awaitingHome(it.packageName) }
        // A confirmed player return may be prepared while its foreground UI or
        // asynchronous native read still prevents drawing. Keep the old regular
        // activity visible without revoking that already accepted handoff.
        val preparingMedia = mediaReturn != null && media?.let { it.playing && confirmedHomePackage == it.packageName } == true &&
            toast?.liveActivity?.let { !live.urgent(it) } == true
        if (toast != null && !preparingMedia) {
            val sameActivity = toast.liveActivity?.key?.let {
                it == (lastContent as? IslandToastContent)?.liveActivity?.key
            } == true
            if (sameActivity) mediaReturn = null else cancelMediaReturn()
        }
        // Returning from a shade needs one current snapshot before the retained slot can
        // draw: it may still contain PLAYING although a real pause expired while hidden.
        val current = if (state.allowed && mediaRevealAt == null && !shadeBaseline && !foregroundBaseline) state.media(now)?.takeUnless {
            it.packageName == foregroundPackage || awaitingHome(it.packageName) || mediaSourceExcluded(it) || pipHomeBlocked(it) } else null
        val showingMedia = toast == null && current != null
        val motionSource = IslandFormState.source(toast, showingMedia)
        forms.select(if (toast != null || current != null) state.identity(now) else null,
            IslandMotionCoordinator.prefersLong(toast), motionSource)
        forms.expireExpansion(now)
        val idle = options.idle && !forms.idleSuppressed && (state.allowed || shadeIdle) && toast == null && current == null
        // Reserve the bounded widest percentage once. Digit changes need no geometry/morph.
        val geometry = if (!disposed && options.enabled && (toast != null || current != null || idle))
            geometry(label = if (volumeLease != null) "100%" else null, idle = idle) else null
        val liveExpiry = toast?.liveActivity?.clock?.takeIf { it.countdown && it.pausedMillis == null }
            ?.let { now + (it.base + 3000 - SystemClock.elapsedRealtime()).coerceAtLeast(1) }
        val nextExpiry = listOfNotNull(forms.expansionDeadline, liveExpiry, state.deadline(), nativeCardGapDeadline?.takeIf { it > now && it < Long.MAX_VALUE },
            pauseDeadline?.takeIf { it > now }, loadingDeadline?.takeIf { it > now && it < Long.MAX_VALUE },
            mediaRevealAt?.takeIf { it > now }, mediaReturn?.expiresAt?.takeIf { it > now }, homeReturnDeadline).minOrNull()
        if (!disposed && nextExpiry != null) handler.postAtTime(expiry, nextExpiry)
        if (nativeAlertYield) {
            // Presentation-only coexistence: retain media/live snapshots and the
            // native clock's service/notification. A native ringing-state fallback
            // is necessary because this ROM exposes no reliable float occupancy API.
            cancelMediaReturn(); liveReturn = null
            shell.cancelMediaReturn()
            hide()
            return false
        }
        if (geometry == null) {
            hide(animate = !disposed && state.allowed && toast == null && current == null)
            return false
        }
        val resumingExit = exiting
        if (resumingExit) exitGeneration++
        exiting = false
        shell.powerSaveMotion = reducedMotion()
        shell.waveformGain = options.waveformGain
        shell.realtimeWaveform = options.waveformMode == 2
        shell.entranceStyle = options.entranceStyle
        shell.windowTop = geometry.top
        shell.idle = idle
        shell.idleTapAction = options.idleActions.tap
        shell.expanded = forms.expanded
        if (showingMedia != (lastContent is IslandMediaContent) ||
            showingMedia && (lastContent as? IslandMediaContent)?.token != current.token ||
            !showingMedia && lastContent !== toast &&
                (toast?.liveActivity?.key == null || toast.liveActivity.key != (lastContent as? IslandToastContent)?.liveActivity?.key ||
                    toast.launch != (lastContent as? IslandToastContent)?.launch)) invalidateActions()
        val motionIdentity = if (idle) idleIdentity else state.identity(now)
        val secondary = attached && motionCoordinator.replacement(motionIdentity)
        val visualLeft = shell.pivotX * (1f - shell.scaleX) + shell.translationX
        val visualTop = shell.pivotY * (1f - shell.scaleY) + shell.translationY
        val contentChanged = shell.bind(toast?.text ?: current?.title.orEmpty(), if (showingMedia) current.artist else toast?.detail,
            toast?.icon ?: current?.icon,
            showingMedia && current.playing == true,
            showingMedia, options.waveform, if (showingMedia) current.actions else 0L, showingMedia && options.mediaSwipe,
            current?.playbackState ?: PlaybackState.STATE_NONE, toast?.avatar == true, toast?.status == true,
            expanded = forms.expanded, loading = showingMedia && current.loading == true,
            photo = if (showingMedia) current.artwork == true else toast?.avatar == true,
            clock = toast?.liveActivity?.clock,
            clockKey = toast?.liveActivity?.key,
            recording = options.waveformMode == 2 && toast?.liveActivity?.let { it.kind == IslandLiveKind.RECORDER && it.meter != null } == true,
            inPlace = volumeLease != null && lastArrivalIdentity === volumeLease)
        shell.configureGestures(if (idle) idleIdentity else if (showingMedia) selected else state.identity(now),
            if (idle) options.idleActions.gestures else options.musicActions, idle || showingMedia && options.mediaSwipe)
        val cameraOffset = screen?.takeIf { options.position == 1 && it.holeWidth > 0 }?.let {
            (it.holeLeft + it.holeRight) * .5f - geometry.left - geometry.width * .5f } ?: 0f
        shell.geometry(geometry.width, geometry.height, geometry.gap, geometry.maximumWidth, options.position, cameraOffset)
        screen?.let { bounds ->
            shell.cameraAnchor(if (options.position != 1) geometry.height * .5f else if (bounds.holeCenter >= 0f) bounds.holeCenter - geometry.top else dp(20).toFloat(),
                if (options.position != 1) 0f else if (bounds.holeWidth > 0) bounds.holeWidth.toFloat() else dp(16).toFloat(),
                if (bounds.holeWidth > 0) IslandPosition.cameraHeight(bounds.holeWidth,
                    bounds.holeBottom - bounds.holePhysicalTop).toFloat() else dp(16).toFloat())
        }
        if (resumingExit) shell.resumeEntry()
        // One stable, transparent status-band canvas. Form changes happen together in
        // one RenderNode transaction instead of racing a Surface move/resize against the
        // shell's spring. Only the capsule's bounded input region accepts touches.
        touchWindow.inputEnabled = !shadeIdle
        touchWindow.geometry(geometry.width, geometry.height, geometry.left + touchWindow.margin)
        val canvasWidth = (screen?.width ?: geometry.width) + 2 * touchWindow.margin
        val canvasHeight = maxOf(dp(IslandSizing.HEIGHT_MAX_DP), geometry.height) + 2 * touchWindow.margin
        val windowGeometryChanged = params.width != canvasWidth || params.height != canvasHeight ||
            params.y != geometry.top - touchWindow.margin || params.x != 0
        params.width = canvasWidth
        params.height = canvasHeight
        params.y = geometry.top - touchWindow.margin
        params.x = 0
        return try {
            val entering = !attached
            val returningLive = toast?.liveActivity?.key?.let { it == liveReturn?.key } == true && foregroundPackage != toast.packageName
            val returning = returningLive || showingMedia && current.playing == true &&
                options.returnsMedia(current.packageName) && mediaReturn?.token == current.token
            val arrival = motionCoordinator.arrival(motionIdentity, motionSource, entering, resumingExit, returning, forms.expanded)
            if (showingMedia) mediaReturn = null // One foreground edge can animate only once.
            if (returningLive) liveReturn = null
            if (returning) {
                shell.acceptReturnProgress(returnProgress); returnProgress = null
                if (!entering) shell.prepareReturnFromCurrent() else shell.prepareEntry(mediaReturn = true)
            } else if (arrival == IslandMotionCoordinator.Arrival.CONTENT)
                shell.prepareContentArrivalFromCurrent(receiveBreadth = secondary || resumingExit)
            if (entering) {
                // Prepare alpha/scale BEFORE the first Surface can be drawn, including re-entry
                // after a native activity or a notification-panel transition.
                if (!returning) shell.prepareEntry()
                window!!.addView(touchWindow, params); attached = true
                if (!touchWindow.inputRegionAvailable) { hide(); return false }
            }
            else if (windowGeometryChanged) window!!.updateViewLayout(touchWindow, params)
            if (arrival != IslandMotionCoordinator.Arrival.NONE || resumingExit || secondary || contentChanged || lastWidth != geometry.width ||
                lastHeight != geometry.height || lastLeft != geometry.left || lastTop != geometry.top) {
                shell.transition(lastWidth, lastHeight, geometry.width, geometry.height, entering, secondary,
                    if (entering) null else lastLeft - geometry.left + visualLeft,
                    if (entering) null else lastTop - geometry.top + visualTop,
                    ordinaryBounds = !idle && lastContent !== idleIdentity,
                    ringerShake = motionIdentity != lastArrivalIdentity && systemPresentation?.let {
                        state.owns(it.lease, now) && it.activity.kind == IslandSystemKind.RINGER &&
                            it.activity.value == AudioManager.RINGER_MODE_NORMAL
                    } == true)
            }
            lastWidth = geometry.width; lastHeight = geometry.height
            lastTop = geometry.top
            lastLeft = geometry.left
            lastContent = toast ?: current ?: idleIdentity
            motionCoordinator.commit(motionIdentity, motionSource, forms.expanded)
            if (arrival != IslandMotionCoordinator.Arrival.NONE) {
                lastArrivalIdentity = motionIdentity
                lastArrivalAt = now
            }
            updateSpectrum()
            (if (idle) idleIdentity else state.identity(now))?.let { presentation.prepare(it, geometry.width) }
            true
        } catch (error: Throwable) {
            FatalErrors.unwrapAndRethrowIfFatal(error)
            XposedHelpers.log("Dynamic Island window: retaining native feedback", error)
            hide()
            false
        }
    }

    private fun hide(animate: Boolean = false) {
        spectrum?.stop()
        recorderWave?.stop()
        invalidateActions()
        if (animate && attached && (presentation.phase == IslandWindowPresentation.Phase.VISIBLE ||
                presentation.phase == IslandWindowPresentation.Phase.EXITING)) {
            if (!exiting) {
                exiting = true
                presentation.exiting()
                val generation = ++exitGeneration
                lastContent = null
                shell.exit {
                    if (exiting && exitGeneration == generation) {
                        hide()
                        scheduleSystemFeedback()
                    }
                }
            }
            return
        }
        exitGeneration++
        exiting = false
        try {
            if (attached) window?.removeViewImmediate(touchWindow)
        } finally {
            attached = false
            lastContent = null
            presentation.cancel()
        }
    }

    private fun updateSpectrum(visible: Boolean = presentation.phase == IslandWindowPresentation.Phase.VISIBLE) {
        val canCapture = visible && !disposed && !exiting && attached && state.allowed && options.waveformMode == 2 &&
            !reducedMotion() && ValueAnimator.areAnimatorsEnabled()
        val needsWaveform = shell.waveformSampling
        val recording = (lastContent as? IslandToastContent)?.liveActivity?.takeIf { it.kind == IslandLiveKind.RECORDER }
        if (canCapture && needsWaveform && recording?.meter != null &&
            recording.clock?.pausedMillis == null && recording.packageName != foregroundPackage) {
            spectrum?.stop(); (recorderWave ?: IslandRecorderMeter.Consumer(scope, ioDispatcher, shell::spectrum).also { recorderWave = it }).start(recording.meter)
            return
        }
        if (canCapture && recording != null && !needsWaveform) recorderWave?.pauseKeepingFrame()
        else recorderWave?.stop()
        val content = lastContent as? IslandMediaContent
        val player = selected
        if (!canCapture || !needsWaveform || content?.playing != true ||
            player == null || player.sessionToken != content.token) {
            if (visible && !disposed && !exiting && attached && state.allowed && content != null &&
                player?.sessionToken == content.token &&
                (content.loading || canCapture && content.playing && !needsWaveform))
                spectrum?.pauseKeepingFrame() else spectrum?.stop()
            return
        }
        val source = spectrum ?: IslandAudioSpectrum(scope, ioDispatcher, handler,
            spectrumBackend ?: IslandAudioSpectrum.NativeBackend(context, handler), diagnostics, shell::spectrum).also { spectrum = it }
        source.start(player, foregroundUser)
    }

    private fun openPlayer() {
        val now = SystemClock.uptimeMillis()
        if (disposed || exiting || !attached || !state.allowed) return
        val toast = state.toast(now) ?: state.activity(now)
        if (toast?.notificationKey != null) {
            ModuleHelper.guarded { chatOpen?.invoke() }
            clearChat(); render()
            return
        }
        val current = state.media(now)
        val controller = selected
        if (toast == null && (current == null || controller == null || controller.sessionToken != current.token ||
                (lastContent as? IslandMediaContent)?.token != current.token ||
                presentation.phase != IslandWindowPresentation.Phase.VISIBLE || current.packageName == foregroundPackage)) return
        val target = IslandLaunchFlight.Target(toast?.packageName ?: current!!.packageName, foregroundUser,
            toast?.liveActivity?.key ?: if (toast != null) state.identity(now) ?: return else current!!.token)
        val request = launchFlight.begin(target) ?: return
        val epoch = actionEpoch
        actionJob?.cancel()
        actionJob = scope.launch(ioDispatcher) {
            actionMutex.withLock {
                ensureActive()
                val actionContext = coroutineContext
                val keyguard = context.getSystemService(android.app.KeyguardManager::class.java)
                fun valid() = actionContext.isActive && epoch == actionEpoch && !disposed && state.allowed && !exiting &&
                    keyguard?.isKeyguardLocked != true && (toast != null || selected === controller)
                if (toast != null) {
                    if (valid()) ModuleHelper.guarded {
                        when (toast.liveActivity?.kind) {
                            IslandLiveKind.CALL -> if (!IslandLiveCalls.open(context)) return@guarded
                            IslandLiveKind.PRIVACY -> context.startActivity(Intent(android.provider.Settings.ACTION_PRIVACY_SETTINGS)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                            else -> (toast.launch ?: return@guarded).send()
                        }
                        launchFlight.submitted(request)
                    }
                    return@withLock
                }
                val player = controller ?: return@withLock
                val uid = IslandMediaIdentity.uid(player)
                if (uid == null || !IslandMediaIdentity.sameUser(uid, foregroundUser)) {
                    diagnostics.report("player-user-unavailable")
                    return@withLock
                }
                val result = launchVerifiedPlayer(player, uid, ::valid, request)
                if (result != IslandPlayerLaunch.Result.STARTED && result != IslandPlayerLaunch.Result.STALE)
                    diagnostics.report("player-${result.name.lowercase()}")
            }
        }.also { job -> job.invokeOnCompletion { launchFlight.finished(request) } }
    }

    private fun launchVerifiedPlayer(player: MediaController, uid: Int, valid: () -> Boolean,
        reserved: IslandLaunchFlight.Request? = null): IslandPlayerLaunch.Result {
        val request = reserved ?: launchFlight.begin(IslandLaunchFlight.Target(player.packageName, foregroundUser,
            player.sessionToken)) ?: return IslandPlayerLaunch.Result.STALE
        fun entry(send: () -> Unit) = IslandPlayerLaunch.Entry { send(); launchFlight.submitted(request) }
        return try { IslandPlayerLaunch.open(valid,
            primary = {
                player.sessionActivity?.takeIf { it.isActivity && it.creatorUid == uid &&
                    it.creatorPackage == player.packageName }?.let { launch -> entry { launch.send() } }
            },
            fallback = {
                // This public API resolves within the Context's user. Refuse cross-user
                // fallbacks rather than opening the owner's copy of a work/secondary app.
                if (foregroundUser != contextUser ||
                    context.getSystemService(android.app.KeyguardManager::class.java)?.isKeyguardLocked == true)
                    null
                else {
                    val info = context.packageManager.getApplicationInfo(player.packageName, 0)
                    if (info.uid != uid || !info.enabled) null else {
                        val sender = context.packageManager.getLaunchIntentSenderForPackage(player.packageName)
                        entry { sender.sendIntent(context, 0, null, null, null) }
                    }
                }
            }) } finally { launchFlight.finished(request) }
    }

    private fun createSystemActivities(): IslandSystemActivities? = options.feedback.takeIf { it.isNotEmpty() }?.let {
        IslandSystemActivities(context, scope, ioDispatcher, it, ::systemActivity).also { source -> source.start() }
    }

    private fun reducedMotion() = powerSave

    private fun configureBatterySignals() {
        batterySignals?.close()
        batteryWarningMarker?.close(); batteryWarningMarker = null
        if (options.lowBattery) batteryWarningMarker = IslandBatteryWarningMarker(context.contentResolver, scope, ioDispatcher)
        batterySignals = IslandBatterySignals(context, scope, ioDispatcher, handler, options.charging, options.lowBattery,
            power = { enabled ->
                if (!disposed && powerSave != enabled) {
                    powerSave = enabled
                    if (enabled) cancelMediaReturn()
                    render()
                }
            }, event = { event ->
                if (!disposed && state.allowed && options.enabled &&
                    state.toast(SystemClock.uptimeMillis())?.notificationKey == null &&
                    (if (event.low) options.lowBattery else options.charging)) {
                    val res = ModuleHelper.getModuleRes(context)
                    val icon = context.getDrawable(if (event.low) android.R.drawable.ic_lock_idle_low_battery
                        else android.R.drawable.ic_lock_idle_charging)?.mutate()
                    val label = res.getString(if (event.low) tv.withaibuild.customiuizer.R.string.system_island_battery_low
                        else tv.withaibuild.customiuizer.R.string.system_island_battery_charging)
                    val content = IslandToastContent("${event.level}%", "com.android.systemui", icon, detail = label)
                    val lease = state.offer(content, SystemClock.uptimeMillis(), if (event.low) 2600 else 1800)
                    lowBatteryLease = lease.takeIf { event.low }
                    render()
                }
            })
    }

    private fun invalidateActions() {
        actionEpoch++
        actionJob?.cancel(); actionJob = null
        shell.cancelInputs()
    }

    private fun executeGesture(gesture: IslandMusicGesture) {
            val action = options.musicActions.resolve(gesture, options.mediaSwipe)
            val current = state.media(SystemClock.uptimeMillis()) ?: return
            if (action == 1 || disposed || exiting || !attached || !state.allowed || !options.media ||
                current.packageName == foregroundPackage || current.token != (lastContent as? IslandMediaContent)?.token ||
                presentation.phase != IslandWindowPresentation.Phase.VISIBLE) return
            if (action == IslandMusicActions.OPEN_PLAYER) { openPlayer(); return }
            val controller = selected ?: return
            if (controller.sessionToken != current.token) return
            val epoch = actionEpoch
            actionJob?.cancel()
            actionJob = scope.launch(ioDispatcher) {
                actionMutex.withLock {
                ModuleHelper.guarded {
                    val playback = controller.playbackState ?: return@guarded
                    ensureActive()
                    if (epoch != actionEpoch) return@guarded
                    if (!IslandMediaPolicy.active(playback.state)) return@guarded
                    when (action) {
                        85, 87, 88, IslandMusicActions.PLAY, IslandMusicActions.PAUSE -> {
                            val request = IslandTransportAction.resolve(action, playback.state, playback.actions) ?: return@guarded
                            val transport = controller.transportControls
                            ensureActive()
                            if (epoch != actionEpoch) return@guarded
                            onMain {
                                if (epoch == actionEpoch && selected?.sessionToken == current.token && media?.token == current.token) {
                                    if (IslandMediaPolicy.canSkip(request, playback.actions)) {
                                        mediaSwitchDeadline = SystemClock.uptimeMillis() + IslandMotion.MEDIA_SWITCH_LIFETIME
                                    } else if (mediaSwitchDeadline > 0L) {
                                        mediaSwitchDeadline = 0L
                                        loadingDeadline = null
                                        media = media?.copy(awaitingPlayback = false)
                                        nativeManager.get()?.let { updateFromNative(it) }
                                    }
                                }
                            }
                            when (request) {
                                PlaybackState.ACTION_PLAY -> transport.play()
                                PlaybackState.ACTION_PAUSE -> transport.pause()
                                PlaybackState.ACTION_SKIP_TO_NEXT -> transport.skipToNext()
                                PlaybackState.ACTION_SKIP_TO_PREVIOUS -> transport.skipToPrevious()
                            }
                        }
                        18, 19 -> {
                            val info = controller.playbackInfo
                            val fixed = info.playbackType == MediaController.PlaybackInfo.PLAYBACK_TYPE_LOCAL &&
                                context.getSystemService(AudioManager::class.java)?.isVolumeFixed != false
                            if (!IslandVolumePolicy.adjustable(info.playbackType,info.volumeControl,info.audioAttributes.usage,fixed)) return@guarded
                            ensureActive()
                            if (epoch == actionEpoch) controller.adjustVolume(
                                if (action == 18) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER, 0)
                        }
                        else -> if (epoch == actionEpoch) GlobalActions.handleResolvedAction(context, gesture.key, action)
                    }
                }
            }
        }
    }

    private fun executeIdleAction(suffix: String, action: Int) {
        if (action == 1 || !IslandMusicActions.supported(action) || disposed || exiting || !attached ||
            !state.allowed || lastContent !== idleIdentity || presentation.phase != IslandWindowPresentation.Phase.VISIBLE) return
        val recent = recentMedia
        val mediaAction = action == 85 || action in 87..88 || action in 18..19 ||
            action in IslandMusicActions.PLAY..IslandMusicActions.OPEN_PLAYER
        if (mediaAction && (!options.media || recent == null || recent.user != foregroundUser ||
                recent.packageName in options.excludedApps || sourceExcluded(recent.packageName, recent.user, recent.uid))) return
        val epoch = actionEpoch
        actionJob?.cancel()
        actionJob = scope.launch(ioDispatcher) {
            actionMutex.withLock { ModuleHelper.guarded {
                ensureActive()
                val keyguard = context.getSystemService(android.app.KeyguardManager::class.java)
                if (epoch != actionEpoch || keyguard?.isKeyguardLocked != false) return@guarded
                if (!mediaAction) {
                    GlobalActions.handleResolvedAction(context, "system_island_idle_$suffix", action)
                    return@guarded
                }
                val identity = recent ?: return@guarded
                val player = context.getSystemService(android.media.session.MediaSessionManager::class.java)
                    ?.getActiveSessions(null)?.firstOrNull { it.sessionToken == identity.token && it.packageName == identity.packageName }
                    ?: return@guarded
                if (IslandMediaIdentity.uid(player) != identity.uid || !IslandMediaIdentity.sameUser(identity.uid, identity.user)) return@guarded
                val playback = player.playbackState ?: return@guarded
                if (!IslandMediaPolicy.active(playback.state)) return@guarded
                ensureActive()
                if (epoch != actionEpoch) return@guarded
                when (action) {
                    IslandMusicActions.OPEN_PLAYER -> launchVerifiedPlayer(player, identity.uid, valid = {
                        epoch == actionEpoch && !disposed && state.allowed && !exiting &&
                            lastContent === idleIdentity && recentMedia == identity && !keyguard.isKeyguardLocked
                    })
                    18, 19 -> {
                        val info = player.playbackInfo
                        val fixed = context.getSystemService(AudioManager::class.java)?.isVolumeFixed != false
                        if (IslandVolumePolicy.adjustable(info.playbackType, info.volumeControl, info.audioAttributes.usage, fixed))
                            player.adjustVolume(if (action == 18) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER, 0)
                    }
                    else -> when (IslandTransportAction.resolve(action, playback.state, playback.actions)) {
                        PlaybackState.ACTION_PLAY -> player.transportControls.play()
                        PlaybackState.ACTION_PAUSE -> player.transportControls.pause()
                        PlaybackState.ACTION_SKIP_TO_NEXT -> player.transportControls.skipToNext()
                        PlaybackState.ACTION_SKIP_TO_PREVIOUS -> player.transportControls.skipToPrevious()
                        else -> Unit
                    }
                }
            } }
        }
    }

    fun dispose() {
        if (disposed) return
        disposed = true
        val cleanup = CleanupActions()
        val sources = liveSources; liveSources = null
        cleanup.run { sources?.close() }
        live.clear(preserveDismissal = true); liveContent = null; liveReturn = null; lastArrivalIdentity = null
        recentMedia = null
        cleanup.run { handler.removeCallbacks(renderLatest) }; renderQueued = false
        cleanup.run { launchFlight.clear() }
        val signals = batterySignals; batterySignals = null
        cleanup.run { signals?.close() }
        val warning = batteryWarningMarker; batteryWarningMarker = null
        cleanup.run { warning?.close() }
        cleanup.run { publishMusicReturn() }
        cleanup.run { handler.removeCallbacks(expiry) }
        cleanup.run { handler.removeCallbacks(nativeRefresh) }
        cleanup.run { handler.removeCallbacks(frameRecheck) }; frameRecheckQueued = false
        cleanup.run { pipHomeGate?.close() }
        freeformGeneration++
        cleanup.run { freeformJob?.cancel() }; freeformJob = null
        val overlays = applicationOverlays; applicationOverlays = null
        cleanup.run { overlays?.close() }
        cleanup.run { clearSystemActivity() }
        val activities = systemActivities; systemActivities = null
        cleanup.run { activities?.dispose() }
        cleanup.run { actionMarkers?.close() }
        geometryGeneration++
        cleanup.run { geometryJob?.cancel() }; geometryJob = null
        screen = null
        cleanup.run { compactObserver?.takeIf { it.isAlive }?.removeOnGlobalLayoutListener(compactLayout) }
        compactObserver = null
        cleanup.run { geometryView.get()?.removeOnLayoutChangeListener(geometryLayout) }
        cleanup.run { ModuleHelper.unregisterPreferenceObserver(this) }
        cleanup.run { ScreenStateController.removeListener(this) }
        if (userReceiverRegistered) {
            userReceiverRegistered = false
            cleanup.run { context.unregisterReceiver(userReceiver) }
        }
        if (configurationRegistered) {
            configurationRegistered = false
            cleanup.run { context.unregisterComponentCallbacks(configuration) }
        }
        cleanup.run { disconnectSafety() }
        cleanup.run { clearMedia() }
        cleanup.run { clearChat() }
        cleanup.run { state.clear(preserveDismissal = true) }
        cleanup.run { hide() }
        shell.onDismiss = {}; shell.onOpen = {}; shell.onGesture = {}; shell.onInteraction = {}
        cleanup.run { scope.cancel() }
        cleanup.finish()
    }

    private fun disconnectSafety() {
        val owner = safetyOwner
        val listener = safetyListener
        safetyOwner = null; safetyListener = null
        if (owner != null && listener != null) ModuleHelper.guarded { access.unlisten(owner, listener) }
    }

    private fun onMain(block: () -> Unit) {
        if (disposed) return
        if (Looper.myLooper() == Looper.getMainLooper()) ModuleHelper.guarded { block() }
        else handler.post { ModuleHelper.guarded { if (!disposed) block() } }
    }
    private fun dp(value: Int) = (value * context.resources.displayMetrics.density).toInt()

    private companion object {
        const val USER_SWITCHED = "android.intent.action.USER_SWITCHED"
    }
}
