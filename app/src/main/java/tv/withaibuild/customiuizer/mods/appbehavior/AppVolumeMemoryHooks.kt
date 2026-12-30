package tv.withaibuild.customiuizer.mods.appbehavior

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.os.Binder
import android.os.Handler
import android.os.Process
import android.provider.Settings
import io.github.libxposed.api.XposedInterface
import tv.withaibuild.customiuizer.MainModule
import tv.withaibuild.customiuizer.mods.utils.ContextResolver
import tv.withaibuild.customiuizer.mods.utils.HookerClassHelper.AfterHookCallback
import tv.withaibuild.customiuizer.mods.utils.HookerClassHelper.MethodHook
import tv.withaibuild.customiuizer.mods.utils.ModuleHelper
import tv.withaibuild.customiuizer.mods.utils.XposedHelpers
import java.lang.ref.WeakReference

/** Media focus defines the use scene. Foreground navigation never changes music volume. */
internal object AppVolumeMemoryHooks {
    private const val STORE = "customiuizer_a14_app_volume_v1"
    private val session = VolumeFocusSession()

    fun install(loader: ClassLoader) {
        val focus = Class.forName("com.android.server.audio.FocusRequester", false, loader)
        val service = Class.forName("com.android.server.audio.AudioService", false, loader)
        val pkg = AppWindowBehaviorHooks.field(focus, "mPackageName")
        val uid = AppWindowBehaviorHooks.field(focus, "mCallingUid")
        val attrs = AppWindowBehaviorHooks.field(focus, "mAttributes")
        val gain = AppWindowBehaviorHooks.field(focus, "mFocusGainRequest")
        val fromKey = AppWindowBehaviorHooks.field(AudioManager::class.java, "FLAG_FROM_KEY").getInt(null)
        val handler = XposedHelpers.callStaticMethod(XposedHelpers.findClass("com.android.internal.os.BackgroundThread", loader), "getHandler") as Handler
        val runtime = VolumeRuntime(loader, service, handler)
        val handles = ArrayList<tv.withaibuild.customiuizer.mods.utils.HookerClassHelper.CustomMethodUnhooker>()
        fun hook(name: String, types: Array<Class<*>>, callback: MethodHook) {
            handles.add(checkNotNull(ModuleHelper.hookMethod(AppWindowBehaviorHooks.method(focus, name, *types), callback)))
        }
        val gained = object : MethodHook() {
            override fun after(callback: AfterHookCallback) = ModuleHelper.guarded {
                if (callback.getThrowable() != null || callback.getArg(0) != AudioManager.AUDIOFOCUS_GAIN) return@guarded
                if (session.selected.isEmpty()) return@guarded
                val value = callback.getThisObject() ?: return@guarded
                val packageName = pkg.get(value) as String
                val callingUid = uid.getInt(value)
                val usage = (attrs.get(value) as AudioAttributes).usage
                val accepted = callingUid / 100000 == 0 && gain.getInt(value) == AudioManager.AUDIOFOCUS_GAIN &&
                    (usage == AudioAttributes.USAGE_MEDIA || usage == AudioAttributes.USAGE_GAME)
                val next = session.gained(value, packageName, callingUid, accepted) ?: return@guarded
                handler.post { ModuleHelper.guarded {
                    runtime.restore(next)
                } }
            }
        }
        try {
            hook("handleFocusGainFromRequest", arrayOf(Int::class.javaPrimitiveType!!), gained)
            hook("handleFocusGain", arrayOf(Int::class.javaPrimitiveType!!), gained)
            val lost = object : MethodHook() {
                override fun after(callback: AfterHookCallback) = ModuleHelper.guarded {
                    if (callback.getThrowable() == null) session.released(callback.getThisObject())
                }
            }
            hook("handleFocusLoss", arrayOf(Int::class.javaPrimitiveType!!, focus, Boolean::class.javaPrimitiveType!!), lost)
            hook("release", emptyArray(), lost)
            val input = VolumeInput(session, fromKey) { owner, route ->
                handler.post { ModuleHelper.guarded { runtime.remember(owner, route) } }
            }
            val int = Int::class.javaPrimitiveType!!
            val update = AppWindowBehaviorHooks.method(service, "sendVolumeUpdate", int, int, int, int, int)
            handles.add(checkNotNull(ModuleHelper.hookMethod(update, input)))
            for (name in listOf("setStreamVolumeWithAttribution", "adjustStreamVolumeWithAttribution")) {
                ModuleHelper.guarded {
                    val request = AppWindowBehaviorHooks.method(service, name, int, int, int, String::class.java, String::class.java)
                    handles.add(checkNotNull(ModuleHelper.hookMethod(request, input.attributed)))
                }
            }
        } catch (error: Throwable) {
            handles.asReversed().forEach { ModuleHelper.guarded { it.unhook() } }
            throw error
        }
        session.configure(AppBehaviorPolicy.volumeApps(MainModule.mPrefs))
        ModuleHelper.observePreferenceChange(object : ModuleHelper.PreferenceObserver {
            override fun onChange(key: String?) {
                if (key != null && key != AppBehaviorPolicy.PREFIX + "volume" && key != AppBehaviorPolicy.PREFIX + "volume_apps") return
                // Revoke the owner here, before an already queued restore can run.
                session.configure(AppBehaviorPolicy.volumeApps(MainModule.mPrefs))
            }
        })
    }

    private class VolumeRuntime(loader: ClassLoader, private val service: Class<*>, private val handler: Handler) {
        private val getService = XposedHelpers.findMethodExact("android.os.ServiceManager", loader, "getService", String::class.java)
        private val deviceForStream = AppWindowBehaviorHooks.method(service, "getDeviceForStream", Int::class.javaPrimitiveType!!)
        private val currentUser = AppWindowBehaviorHooks.method(android.app.ActivityManager::class.java, "getCurrentUser")
        private val playback = Class.forName("android.media.AudioPlaybackConfiguration", false, loader)
        private val active = AppWindowBehaviorHooks.method(playback, "isActive")
        private val clientUid = AppWindowBehaviorHooks.method(playback, "getClientUid")
        private var context: Context? = null
        private var manager: AudioManager? = null
        private var audio: Any? = null
        private var loaded = false
        private val memory = VolumeMemory()
        private val persist = Runnable { ModuleHelper.guarded { identity {
            val ctx = context ?: return@identity
            check(Settings.Secure.putString(ctx.contentResolver, STORE, memory.encode()))
        } } }

        private fun ready(target: VolumeFocusSession.Owner): Boolean {
            if (session.owner !== target || target.requester.get() == null || currentUser.invoke(null) != 0) return false
            val ctx = context ?: ContextResolver.findContext(null)?.also { context = it } ?: return false
            val am = manager ?: ctx.getSystemService(AudioManager::class.java)?.also { manager = it } ?: return false
            if (audio == null) audio = getService.invoke(null, "audio")?.takeIf(service::isInstance)
            if (audio == null || am.mode != AudioManager.MODE_NORMAL || am.isVolumeFixed) return false
            if (!loaded) {
                memory.decode(Settings.Secure.getString(ctx.contentResolver, STORE).orEmpty())
                loaded = true
            }
            return true
        }

        private fun otherMedia(target: VolumeFocusSession.Owner): Boolean = manager!!.activePlaybackConfigurations.any {
            active.invoke(it) == true && clientUid.invoke(it) != target.uid &&
                (it.audioAttributes.usage == AudioAttributes.USAGE_MEDIA || it.audioAttributes.usage == AudioAttributes.USAGE_GAME)
        }

        fun restore(target: VolumeFocusSession.Owner, retryRoute: Int = 0): Unit = identity {
            if (!session.canRestore(target) || !ready(target)) return@identity
            val route = deviceForStream.invoke(audio, AudioManager.STREAM_MUSIC) as Int
            if (route == 0 || (retryRoute != 0 && route != retryRoute)) return@identity
            val saved = memory.get(target.pkg, route) ?: return@identity
            // Native multi-audio focus may allow several media owners. Leave their shared stream alone.
            if (otherMedia(target)) {
                // A focus handoff may finish late. A different output keeps its native volume.
                if (retryRoute == 0) handler.postDelayed({ ModuleHelper.guarded { restore(target, route) } }, 250L)
                return@identity
            }
            val am = manager ?: return@identity
            val actual = am.getStreamVolume(AudioManager.STREAM_MUSIC)
            val level = saved.coerceIn(am.getStreamMinVolume(AudioManager.STREAM_MUSIC), am.getStreamMaxVolume(AudioManager.STREAM_MUSIC))
            if (level != actual && deviceForStream.invoke(audio, AudioManager.STREAM_MUSIC) == route &&
                session.canRestore(target)) {
                am.setStreamVolume(AudioManager.STREAM_MUSIC, level, 0) // Native safe-volume/DND/device policy stays authoritative.
            }
        }

        fun remember(target: VolumeFocusSession.Owner, route: Int) = identity {
            if (route == 0 || !ready(target) || deviceForStream.invoke(audio, AudioManager.STREAM_MUSIC) != route || otherMedia(target)) return@identity
            val value = manager!!.getStreamVolume(AudioManager.STREAM_MUSIC)
            // getStreamVolume reads the current output, which may have switched since the update.
            if (deviceForStream.invoke(audio, AudioManager.STREAM_MUSIC) == route &&
                session.owner === target && memory.put(target.pkg, route, value)) {
                handler.removeCallbacks(persist)
                handler.postDelayed(persist, 1000L) // Finite coalesced write; no polling or dedicated thread.
            }
        }

        private inline fun <T> identity(block: () -> T): T {
            val token = Binder.clearCallingIdentity()
            try { return block() } finally { Binder.restoreCallingIdentity(token) }
        }
    }
}

/** A14's volume dialog and Control Center send zero flags. Scope attribution to the synchronous update. */
internal class VolumeInput(
    private val session: VolumeFocusSession,
    private val fromKey: Int,
    private val remember: (VolumeFocusSession.Owner, Int) -> Unit,
) : MethodHook() {
    private val panelOwner = ThreadLocal<VolumeFocusSession.Owner>()
    private val manualFlags = AudioManager.FLAG_SHOW_UI or fromKey

    val attributed = object : MethodHook() {
        override fun intercept(chain: XposedInterface.Chain): Any? {
            val owner = session.owner ?: return chain.proceed()
            val fromPanel = ModuleHelper.guarded(false) {
                if (chain.getArg(0) != AudioManager.STREAM_MUSIC || chain.getArg(2) != 0) return@guarded false
                val source = chain.getArg(3)
                // Both packages share the system UID. Exclude local restores and other system callers.
                (source == "com.android.systemui" || source == "miui.systemui.plugin") &&
                    Binder.getCallingUid() == Process.SYSTEM_UID && Binder.getCallingPid() != Process.myPid()
            }
            val panel = if (fromPanel) owner else null
            val previous = panelOwner.get()
            if (panel === previous) return chain.proceed()
            panelOwner.set(panel)
            return try {
                chain.proceed()
            } finally {
                if (previous == null) panelOwner.remove() else panelOwner.set(previous)
            }
        }
    }

    override fun after(callback: AfterHookCallback) = ModuleHelper.guarded {
        if (callback.getThrowable() != null || callback.getArg(0) != AudioManager.STREAM_MUSIC) return@guarded
        val current = session.owner ?: return@guarded
        val flags = callback.getArg(3) as Int
        val panel = flags == 0 && panelOwner.get() === current
        if (!panel && flags and manualFlags == 0) return@guarded
        val changed = callback.getArg(1) != callback.getArg(2)
        // A key at the volume limit still supersedes a queued restore. Merely showing the UI does not.
        if (!changed && !panel && flags and fromKey == 0) return@guarded
        current.manuallyAdjusted = true
        if (changed) remember(current, callback.getArg(4) as Int)
    }
}

/** Focus and configuration callbacks can arrive on different threads. No Binder work under this lock. */
internal class VolumeFocusSession {
    class Owner(val requester: WeakReference<Any>, val pkg: String, val uid: Int) {
        @Volatile var manuallyAdjusted = false
    }
    @Volatile var owner: Owner? = null
        private set
    @Volatile var selected: Set<String> = emptySet()
        private set

    @Synchronized fun gained(requester: Any, pkg: String, uid: Int, accepted: Boolean): Owner? {
        if (!accepted || pkg !in selected) {
            owner = null
            return null
        }
        if (owner?.requester?.get() === requester) return null
        return Owner(WeakReference(requester), pkg, uid).also { owner = it }
    }

    @Synchronized fun released(requester: Any?) {
        if (owner?.requester?.get() === requester) owner = null
    }

    @Synchronized fun configure(apps: Set<String>) {
        if (owner?.pkg !in apps) owner = null
        selected = apps
    }

    fun canRestore(target: Owner): Boolean =
        owner === target && target.requester.get() != null && !target.manuallyAdjusted
}

/** Bounded by 256 package/route entries. The store is private to system_server's primary user. */
internal class VolumeMemory {
    private companion object { const val MAX_SETTING_LENGTH = 32768 }
    private val entries = LinkedHashMap<String, Int>()
    fun get(pkg: String, route: Int): Int? = entries["$pkg@$route"]
    fun put(pkg: String, route: Int, value: Int): Boolean {
        val key = "$pkg@$route"
        if (entries[key] == value) return false
        entries.remove(key)
        entries[key] = value
        if (entries.size > 256) entries.remove(entries.keys.first())
        return true
    }
    fun encode(): String = newestRecords(entries.entries.joinToString(";") { "${it.key}=${it.value}" })

    // Keep whole, most recently changed entries under the Android 14 SettingsState string limit.
    private fun newestRecords(value: String): String {
        if (value.length <= MAX_SETTING_LENGTH) return value
        val separator = value.indexOf(';', value.length - MAX_SETTING_LENGTH - 1)
        return if (separator < 0) "" else value.substring(separator + 1)
    }

    fun decode(value: String) {
        entries.clear()
        newestRecords(value).split(';').takeLast(256).forEach { entry ->
            val at = entry.lastIndexOf('=')
            if (at > 0 && '@' in entry.substring(0, at)) entry.substring(at + 1).toIntOrNull()?.takeIf { it in 0..1000 }?.let {
                entries[entry.substring(0, at)] = it
            }
        }
    }
}
