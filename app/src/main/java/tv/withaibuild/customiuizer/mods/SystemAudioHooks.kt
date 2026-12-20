package tv.withaibuild.customiuizer.mods

import android.annotation.SuppressLint
import android.app.WallpaperManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.PlaybackState
import android.os.VibrationAttributes
import java.lang.reflect.Method
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModuleInterface.PackageReadyParam
import io.github.libxposed.api.XposedModuleInterface.SystemServerStartingParam
import tv.withaibuild.customiuizer.MainModule
import tv.withaibuild.customiuizer.mods.utils.HookerClassHelper.BeforeHookCallback
import tv.withaibuild.customiuizer.mods.utils.HookerClassHelper.MethodHook
import java.lang.ref.WeakReference
import java.util.concurrent.ConcurrentHashMap
import tv.withaibuild.customiuizer.mods.utils.FeatureInstallResult
import tv.withaibuild.customiuizer.mods.utils.PreparedHookBatch
import tv.withaibuild.customiuizer.mods.utils.ModuleHelper
import tv.withaibuild.customiuizer.mods.utils.XposedHelpers
import tv.withaibuild.customiuizer.utils.AudioVisualizer
import java.util.ArrayList
import java.util.Calendar
import java.util.Stack
import tv.withaibuild.customiuizer.utils.HookUtils
import tv.withaibuild.customiuizer.mods.utils.FatalErrors

/**
 * Audio, media and haptics hooks.
 * The lock screen audio visualiser and its media-session plumbing, call
 * interruption, ducking, first volume press, and per-app vibration strength.
 */
object SystemAudioHooks {

    internal data class AudioHapticsSnapshot(
        val qsHapticsIgnore: Boolean = false,
        val qsHaptics: Int = 1,
        val vibrationMode: Int = 1,
        val vibrationApps: Set<String> = emptySet(),
        val ignoreCallsApps: Set<String> = emptySet(),
        val ampRinger: Float = 1f,
        val ampNotif: Float = 1f,
        val ampOther: Float = 1f,
        val periodStartMinutes: Int = 0,
        val periodEndMinutes: Int = 0,
    )

    @Volatile
    internal var audioHapticsConfig = AudioHapticsSnapshot()

    private var audioHapticsObserverRegistered = false

    private val AUDIO_HAPTICS_KEYS = setOf(
        "system_qshaptics_ignore",
        "system_qshaptics",
        "system_vibration",
        "system_vibration_apps",
        "system_ignorecalls_apps",
        "system_vibration_amp_ringer",
        "system_vibration_amp_notif",
        "system_vibration_amp_other",
        "system_vibration_amp_period_start_hour",
        "system_vibration_amp_period_start_minute",
        "system_vibration_amp_period_end_hour",
        "system_vibration_amp_period_end_minute",
    )

    internal fun refreshAudioHapticsSnapshot() {
        val prefs = MainModule.mPrefs
        audioHapticsConfig = AudioHapticsSnapshot(
            qsHapticsIgnore = prefs.getBoolean("system_qshaptics_ignore"),
            qsHaptics = prefs.getStringAsInt("system_qshaptics", 1),
            vibrationMode = prefs.getStringAsInt("system_vibration", 1),
            vibrationApps = HashSet(prefs.getStringSet("system_vibration_apps")),
            ignoreCallsApps = HashSet(prefs.getStringSet("system_ignorecalls_apps")),
            ampRinger = prefs.getInt("system_vibration_amp_ringer", 100) / 100f,
            ampNotif = prefs.getInt("system_vibration_amp_notif", 100) / 100f,
            ampOther = prefs.getInt("system_vibration_amp_other", 100) / 100f,
            periodStartMinutes = prefs.getInt("system_vibration_amp_period_start_hour", 0) * 60 +
                prefs.getInt("system_vibration_amp_period_start_minute", 0),
            periodEndMinutes = prefs.getInt("system_vibration_amp_period_end_hour", 0) * 60 +
                prefs.getInt("system_vibration_amp_period_end_minute", 0),
        )
    }

    @JvmStatic
    internal fun installAudioHapticsSnapshot() {
        refreshAudioHapticsSnapshot()
        if (audioHapticsObserverRegistered) return
        audioHapticsObserverRegistered = true
        ModuleHelper.observePreferenceChange(object : ModuleHelper.PreferenceObserver {
            override fun onChange(key: String?) = ModuleHelper.guarded {
                if (key == null || key in AUDIO_HAPTICS_KEYS) refreshAudioHapticsSnapshot()
            }
        })
    }

    @JvmStatic
    fun QSHapticHook(lpparam: PackageReadyParam) {
        installAudioHapticsSnapshot()
        ModuleHelper.findAndHookMethod("com.android.systemui.qs.tileimpl.QSTileImpl", lpparam.classLoader, "click", View::class.java, object : MethodHook() {
            override fun intercept(chain: XposedInterface.Chain): Any? {
                var result: Any?
                var throwable: Throwable? = null
                try {
                    result = chain.proceed()
                } catch (t: Throwable) {
                    throwable = t
                    result = null
                }
                try {
                    val thisObject = chain.thisObject

                    val mState = XposedHelpers.callMethod(thisObject, "getState")
                    val state = XposedHelpers.getIntField(mState, "state")
                    if (state != 0) {
                        val mContext = XposedHelpers.getObjectField(thisObject, "mContext") as Context
                        val ignoreSystem = audioHapticsConfig.qsHapticsIgnore
                        val opt = audioHapticsConfig.qsHaptics
                        if (opt == 2)
                            HookUtils.performLightVibration(mContext, ignoreSystem)
                        else if (opt == 3)
                            HookUtils.performStrongVibration(mContext, ignoreSystem)
                    }

                } catch (t: Throwable) {
                    XposedHelpers.log(t)
                }
                return XposedHelpers.throwOrReturn(throwable, result)
            }
        })
    }

    private fun checkVibration(pkgName: String): Boolean {
        val cfg = audioHapticsConfig
        val isSelected = pkgName in cfg.vibrationApps
        return (cfg.vibrationMode == 2 && !isSelected) || (cfg.vibrationMode == 3 && isSelected)
    }

    @JvmStatic
    fun SelectiveVibrationHook(lpparam: SystemServerStartingParam) {
        installAudioHapticsSnapshot()
        ModuleHelper.findAndHookMethod("com.android.server.vibrator.VibratorManagerService", lpparam.classLoader,
            "vibrate", Int::class.javaPrimitiveType, Int::class.javaPrimitiveType, String::class.java,
            "android.os.CombinedVibration", "android.os.VibrationAttributes", String::class.java,
            "android.os.IBinder", object : MethodHook() {
            override fun intercept(chain: XposedInterface.Chain): Any? {
                return interceptSelectiveVibration(chain)
            }
        })
    }

    internal fun interceptSelectiveVibration(chain: XposedInterface.Chain): Any? {
        val blocked = ModuleHelper.guarded(false) {
            // A14: uid, deviceId, opPkg, effect, attributes, reason, token.
            // Do not replace the native device, vibration attributes or original exception.
            val packageName = chain.getArg(2) as? String ?: return@guarded false
            checkVibration(packageName)
        }
        return if (blocked) null else chain.proceed()
    }

    @JvmStatic
    fun NoDuckingHook(lpparam: SystemServerStartingParam) {
        val requesterClass = XposedHelpers.findClass("com.android.server.audio.FocusRequester", lpparam.classLoader)
        ModuleHelper.findAndHookMethod(
            requesterClass, "frameworkHandleFocusLoss", Int::class.javaPrimitiveType!!,
            requesterClass, Boolean::class.javaPrimitiveType!!,
            object : MethodHook() {
                override fun intercept(chain: XposedInterface.Chain): Any? = interceptDucking(chain)
            }
        )
    }

    internal fun interceptDucking(chain: XposedInterface.Chain): Any? {
        // handleFocusLoss must still update loss/notified state and inform the focus policy.
        val handled = ModuleHelper.guarded(false) {
            chain.getArg(0) == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK &&
                chain.getArg(1) != null
        }
        return if (handled) true else chain.proceed()
    }

    private const val AUDIO_VISUALIZER_TAG = "customiuizer_audio_visualizer"

    @JvmStatic
    fun AudioVisualizerHook(lpparam: PackageReadyParam) {
        VisualizerHost().install(lpparam.classLoader, lpparam.packageName)
    }

    private class VisualizerHost {
        private val screenHooks = ConcurrentHashMap<Class<*>, PreparedHookBatch>()
        private var screenOn = false
        private var dozing = false
        private var keyguard = false
        private var expanded = false
        private var owner: AudioVisualizer? = null
        private var media: WeakReference<Any>? = null

        private fun updateVisibility() {
            owner?.updateViewState(screenOn && !dozing, keyguard, expanded)
        }

        private fun currentArt(context: Context): Bitmap? {
            val metadata = media?.get()?.let { XposedHelpers.getObjectField(it, "mMediaMetadata") as? MediaMetadata }
            return metadata?.getBitmap(MediaMetadata.METADATA_KEY_ART)
                ?: metadata?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
                ?: metadata?.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)
                ?: run {
                    @SuppressLint("MissingPermission")
                    val wallpaper = WallpaperManager.getInstance(context).drawable
                    (wallpaper as? BitmapDrawable)?.bitmap
                }
        }

        private fun screenHook(on: Boolean) = object : MethodHook() {
            override fun intercept(chain: XposedInterface.Chain): Any? {
                val result = chain.proceed()
                screenOn = on
                ModuleHelper.guarded { updateVisibility() }
                return result
            }
        }

        // SystemUI can restart while the screen is already on and media is playing.
        private fun readInitialState(host: Any) {
            val manager = XposedHelpers.getObjectField(host, "mMediaManager")
            if (manager != null) media = WeakReference(manager)
            val lockscreen = XposedHelpers.getObjectField(host, "mKeyguardStateController")
            if (lockscreen != null) keyguard = XposedHelpers.getBooleanField(lockscreen, "mShowing")
            dozing = XposedHelpers.getBooleanField(host, "mDozing")
            val lifecycle = XposedHelpers.getObjectField(host, "mScreenLifecycle")
            screenOn = XposedHelpers.getIntField(lifecycle, "mScreenState") == 2
            updateVisibility()
        }

        fun install(loader: ClassLoader, packageName: String) {
            val panelClass = "com.android.systemui.shade.MiuiNotificationPanelViewController"
            val surfaces = "com.android.systemui.statusbar.phone.CentralSurfacesImpl"
            ModuleHelper.findAndHookMethod(panelClass, loader, "onViewAttachedToWindow", View::class.java, object : MethodHook() {
                override fun intercept(chain: XposedInterface.Chain): Any? {
                    val result = chain.proceed()
                    var created: AudioVisualizer? = null
                    try {
                        val panel = XposedHelpers.getObjectField(chain.thisObject, "panelView") as? FrameLayout ?: return result
                        expanded = XposedHelpers.getBooleanField(chain.thisObject, "mPanelExpanded")
                        val existing = panel.findViewWithTag<AudioVisualizer>(AUDIO_VISUALIZER_TAG)
                        if (existing != null) {
                            if (!existing.isDisposed) {
                                owner = existing
                                updateVisibility()
                                return result
                            }
                            val parent = existing.parent as? ViewGroup
                            if (parent?.parent === panel) panel.removeView(parent) else parent?.removeView(existing)
                        }
                        val context = panel.context
                        val frame = FrameLayout(context)
                        frame.layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                        val view = AudioVisualizer(context, { currentArt(context) }) {
                            val manager = media?.get() ?: return@AudioVisualizer false
                            val controller = XposedHelpers.getObjectField(manager, "mMediaController") as? MediaController
                            controller?.playbackState?.state == PlaybackState.STATE_PLAYING
                        }
                        created = view
                        view.tag = AUDIO_VISUALIZER_TAG
                        view.onDisposed = { if (owner === it) owner = null }
                        frame.addView(view, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.BOTTOM))
                        val background = panel.findViewById<View>(HookUtils.getResId(context.resources, "keyguard_background_layer", "id", packageName))
                        val index = if (background == null) 1 else (panel.indexOfChild(background) + 1).coerceAtLeast(1)
                        panel.addView(frame, index.coerceAtMost(panel.childCount))
                        if (owner !== view) owner?.dispose()
                        owner = view
                        updateVisibility()
                    } catch (t: Throwable) {
                        created?.dispose()
                        XposedHelpers.log(t)
                    }
                    return result
                }
            })

            ModuleHelper.findAndHookMethod(surfaces, loader, "start", object : MethodHook() {
                override fun intercept(chain: XposedInterface.Chain): Any? {
                    val result = chain.proceed()
                    ModuleHelper.guarded {
                        val host = chain.thisObject ?: return@guarded
                        val observer = XposedHelpers.getObjectField(host, "mScreenObserver").javaClass
                        val batch = screenHooks.getOrPut(observer) { PreparedHookBatch() }
                        if (!batch.isActive) {
                            val hooks = listOf(
                                checkNotNull(XposedHelpers.findMethodExactIfExists(observer, "onScreenTurnedOff")) to screenHook(false),
                                checkNotNull(XposedHelpers.findMethodExactIfExists(observer, "onScreenTurnedOn")) to screenHook(true),
                            )
                            if (batch.install(hooks) == FeatureInstallResult.FAILED_TRANSIENT) screenHooks.remove(observer, batch)
                        }
                        if (batch.isActive) readInitialState(host)
                    }
                    return result
                }
            })
            ModuleHelper.findAndHookMethod(surfaces, loader, "updateDozingState", object : MethodHook() {
                override fun intercept(chain: XposedInterface.Chain): Any? {
                    val result = chain.proceed()
                    ModuleHelper.guarded {
                        dozing = XposedHelpers.getBooleanField(chain.thisObject, "mDozing")
                        updateVisibility()
                    }
                    return result
                }
            })
            ModuleHelper.findAndHookMethod("com.android.systemui.statusbar.policy.KeyguardStateControllerImpl", loader,
                "notifyKeyguardState", Boolean::class.javaPrimitiveType!!, Boolean::class.javaPrimitiveType!!, object : MethodHook() {
                    override fun intercept(chain: XposedInterface.Chain): Any? {
                        val result = chain.proceed()
                        ModuleHelper.guarded {
                            val showing = chain.getArg(0) as Boolean
                            if (keyguard != showing) {
                                keyguard = showing
                                expanded = false
                                updateVisibility()
                            }
                        }
                        return result
                    }
                })
            ModuleHelper.findAndHookMethod(panelClass, loader, "updatePanelExpanded", object : MethodHook() {
                override fun intercept(chain: XposedInterface.Chain): Any? {
                    val result = chain.proceed()
                    ModuleHelper.guarded {
                        val current = XposedHelpers.getBooleanField(chain.thisObject, "mPanelExpanded")
                        if (expanded != current) {
                            expanded = current
                            updateVisibility()
                        }
                    }
                    return result
                }
            })
            ModuleHelper.findAndHookMethod("com.android.systemui.statusbar.NotificationMediaManager", loader,
                "updateMediaMetaData", Boolean::class.javaPrimitiveType!!, Boolean::class.javaPrimitiveType!!, object : MethodHook() {
                    override fun before(callback: BeforeHookCallback) {
                        val manager = callback.getThisObject() ?: return
                        if (media?.get() !== manager) media = WeakReference(manager)
                        if (screenOn && !dozing) owner?.onMediaChanged()
                    }
                })
        }
    }

    private const val PHONE_FOCUS_CLIENT = "AudioFocus_For_Phone_Ring_And_Calls"

    /** Field handles belong to this installation's ClassLoader; no service/owner is retained. */
    internal class CallAudioFocusAccess(serviceClass: Class<*>, controlClass: Class<*>, requesterClass: Class<*>) {
        private val controlField = XposedHelpers.findField(serviceClass, "mMediaFocusControl")
        private val stackField = XposedHelpers.findField(controlClass, "mFocusStack")
        private val policyField = XposedHelpers.findField(controlClass, "mFocusPolicy")
        private val multiFocusField = XposedHelpers.findField(controlClass, "mMultiAudioFocusEnabled")
        private val callActiveField = XposedHelpers.findField(controlClass, "mRingOrCallActive")
        private val packageField = XposedHelpers.findField(requesterClass, "mPackageName")
        private val clientField = XposedHelpers.findField(requesterClass, "mClientId")
        private val lossField = XposedHelpers.findField(requesterClass, "mFocusLossReceived")
        private val focusLockField = XposedHelpers.findField(controlClass, "mAudioFocusLock")

        fun shouldIgnoreCall(service: Any?, selectedApps: Set<String>): Boolean {
            if (service == null || selectedApps.isEmpty()) return false
            val control = controlField.get(service) ?: return false
            val focusLock = focusLockField.get(null) ?: return false
            synchronized(focusLock) {
                // A single stack owner cannot describe an external policy or multiple owners.
                if (policyField.get(control) != null || multiFocusField.getBoolean(control) ||
                    callActiveField.getBoolean(control)
                ) return false
                val stack = stackField.get(control) as? Stack<*> ?: return false
                val owner = if (stack.empty()) null else stack.peek()
                if (owner == null || lossField.getInt(owner) != 0 ||
                    clientField.get(owner) == PHONE_FOCUS_CLIENT
                ) return false
                val packageName = packageField.get(owner) as? String ?: return false
                return packageName in selectedApps
            }
        }
    }

    internal fun interceptCallAudioFocus(chain: XposedInterface.Chain, access: CallAudioFocusAccess): Any? {
        val ignored = ModuleHelper.guarded(false) {
            chain.getArg(4) == PHONE_FOCUS_CLIENT &&
                access.shouldIgnoreCall(chain.thisObject, audioHapticsConfig.ignoreCallsApps)
        }
        return if (ignored) AudioManager.AUDIOFOCUS_REQUEST_GRANTED else chain.proceed()
    }

    internal fun filterCallStateEvents(callingPackage: String?, events: Set<Int>): Set<Int> {
        // A14 TelephonyRegistry uses callback event IDs, not PhoneStateListener bit masks.
        // Both fuxi ROMs dispatch call state as 6 (modern) and 36 (legacy).
        if (callingPackage !in audioHapticsConfig.ignoreCallsApps ||
            (6 !in events && 36 !in events)
        ) return events
        return HashSet(events).apply {
            remove(6)
            remove(36)
        }
    }

    @JvmStatic
    fun NoCallInterruptionHook(lpparam: SystemServerStartingParam) {
        installAudioHapticsSnapshot()
        // Audio-focus adaptation and telephony registration are independent failure domains.
        ModuleHelper.guarded {
            val serviceClass = XposedHelpers.findClass("com.android.server.audio.AudioService", lpparam.classLoader)
            val access = CallAudioFocusAccess(
                serviceClass,
                XposedHelpers.findClass("com.android.server.audio.MediaFocusControl", lpparam.classLoader),
                XposedHelpers.findClass("com.android.server.audio.FocusRequester", lpparam.classLoader),
            )
            ModuleHelper.findAndHookMethod(
                serviceClass, "requestAudioFocus", "android.media.AudioAttributes", Int::class.javaPrimitiveType!!,
                "android.os.IBinder", "android.media.IAudioFocusDispatcher", String::class.java,
                String::class.java, String::class.java, Int::class.javaPrimitiveType!!,
                "android.media.audiopolicy.IAudioPolicyCallback", Int::class.javaPrimitiveType!!,
                object : MethodHook() {
                    override fun intercept(chain: XposedInterface.Chain): Any? = interceptCallAudioFocus(chain, access)
                }
            )
        }

        ModuleHelper.findAndHookMethod(
            "com.android.server.TelephonyRegistry", lpparam.classLoader, "listen",
            Boolean::class.javaPrimitiveType!!, Boolean::class.javaPrimitiveType!!,
            String::class.java, String::class.java, "com.android.internal.telephony.IPhoneStateListener",
            Set::class.java, Boolean::class.javaPrimitiveType!!, Int::class.javaPrimitiveType!!,
            object : MethodHook() {
                override fun intercept(chain: XposedInterface.Chain): Any? {
                    val args = XposedHelpers.getArgsArray(chain)
                    try {
                        @Suppress("UNCHECKED_CAST")
                        val events = args[5] as Set<Int>
                        args[5] = filterCallStateEvents(args[2] as? String, events)
                    } catch (t: Throwable) {
                        XposedHelpers.log(t)
                    }
                    // Filter only this registration. Never mutate shared records or the caller's Set.
                    return chain.proceed(args)
                }
            }
        )
    }

    @JvmStatic
    fun FirstVolumePressHook(lpparam: SystemServerStartingParam) {
        ModuleHelper.findAndHookMethod("com.android.server.audio.AudioService\$VolumeController", lpparam.classLoader, "suppressAdjustment", Int::class.javaPrimitiveType!!, Int::class.javaPrimitiveType!!, Boolean::class.javaPrimitiveType!!, object : MethodHook() {
            override fun intercept(chain: XposedInterface.Chain): Any? = interceptFirstVolumePress(chain)
        })
    }

    internal fun interceptFirstVolumePress(chain: XposedInterface.Chain): Any? {
        // Preserve native long-press bookkeeping and propagate its exceptions exactly once.
        val result = chain.proceed()
        return ModuleHelper.guarded(result) {
            if (chain.getArg(0) != AudioManager.STREAM_MUSIC || chain.getArg(2) != false ||
                XposedHelpers.getObjectField(chain.thisObject, "mController") == null
            ) result else false
        }
    }

    @JvmStatic
    fun MuffledVibrationHook(lpparam: SystemServerStartingParam) {
        val effect = XposedHelpers.findClass("android.os.VibrationEffect", lpparam.classLoader)
        val scale = effect.getMethod("scale", Float::class.javaPrimitiveType)
        installAudioHapticsSnapshot()
        ModuleHelper.findAndHookMethod("com.android.server.vibrator.VibrationScaler", lpparam.classLoader,
            "scale", effect, Int::class.javaPrimitiveType, object : MethodHook() {
                override fun intercept(chain: XposedInterface.Chain): Any? = interceptVibrationScale(chain, scale)
            })
    }

    internal fun interceptVibrationScale(chain: XposedInterface.Chain, scale: Method): Any? {
        // Preserve native strength, amplitude resolution, permission checks and exceptions first.
        val nativeEffect = chain.proceed() ?: return null
        return ModuleHelper.guarded(nativeEffect) {
            val cfg = audioHapticsConfig
            val ratio = when (chain.getArg(1) as? Int) {
                VibrationAttributes.USAGE_RINGTONE -> cfg.ampRinger
                VibrationAttributes.USAGE_NOTIFICATION -> cfg.ampNotif
                null -> return@guarded nativeEffect
                else -> cfg.ampOther
            }.coerceIn(0.01f, 1f)
            if (ratio == 1f) return@guarded nativeEffect
            val start = cfg.periodStartMinutes.coerceIn(0, 1439)
            val end = cfg.periodEndMinutes.coerceIn(0, 1439)
            // Equal endpoints mean all day and need no clock allocation.
            if (start != end) {
                val now = Calendar.getInstance()
                val minutes = now.get(Calendar.HOUR_OF_DAY) * 60 + now.get(Calendar.MINUTE)
                if (!vibrationPeriodContains(start, end, minutes)) return@guarded nativeEffect
            }
            // Native scale preserves duration, frequency, repeat index and unsupported prebaked effects.
            scale.invoke(nativeEffect, ratio) ?: nativeEffect
        }
    }

    internal fun vibrationPeriodContains(start: Int, end: Int, minute: Int): Boolean = when {
        start == end -> true
        start < end -> minute >= start && minute < end
        else -> minute >= start || minute < end
    }

}
