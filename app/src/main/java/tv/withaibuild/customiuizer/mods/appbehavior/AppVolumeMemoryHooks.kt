package tv.withaibuild.customiuizer.mods.appbehavior

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.os.Binder
import android.os.Handler
import android.provider.Settings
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
        val manualFlags = AudioManager.FLAG_SHOW_UI or AppWindowBehaviorHooks.field(AudioManager::class.java, "FLAG_FROM_KEY").getInt(null)
        val handler = XposedHelpers.callStaticMethod(XposedHelpers.findClass("com.android.internal.os.BackgroundThread", loader), "getHandler") as Handler
        val runtime = VolumeRuntime(loader, service, handler)
        val handles = ArrayList<tv.withaibuild.customiuizer.mods.utils.HookerClassHelper.CustomMethodUnhooker>()
        fun hook(name: String, types: Array<Class<*>>, callback: MethodHook) {
            handles.add(checkNotNull(ModuleHelper.hookMethod(AppWindowBehaviorHooks.method(focus, name, *types), callback)))
        }
        val gained = object : MethodHook() {
            override fun after(callback: AfterHookCallback) = ModuleHelper.guarded {
                if (callback.getThrowable() != null || callback.getArg(0) != AudioManager.AUDIOFOCUS_GAIN) return@guarded
                if (!session.enabled) return@guarded
                val value = callback.getThisObject() ?: return@guarded
                val packageName = pkg.get(value) as String
                val callingUid = uid.getInt(value)
                val usage = (attrs.get(value) as AudioAttributes).usage
                val accepted = callingUid / 100000 == 0 && gain.getInt(value) == AudioManager.AUDIOFOCUS_GAIN &&
                    (usage == AudioAttributes.USAGE_MEDIA || usage == AudioAttributes.USAGE_GAME)
                val next = session.gained(value, packageName, callingUid, accepted) ?: return@guarded
                handler.post { ModuleHelper.guarded { runtime.restore(next) } }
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
            handles.add(checkNotNull(ModuleHelper.hookMethod(AppWindowBehaviorHooks.method(service, "sendVolumeUpdate",
                *Array(5) { Int::class.javaPrimitiveType!! }), object : MethodHook() {
                override fun after(callback: AfterHookCallback) = ModuleHelper.guarded {
                    if (callback.getThrowable() != null || callback.getArg(0) != AudioManager.STREAM_MUSIC ||
                        callback.getArg(1) == callback.getArg(2) || (callback.getArg(3) as Int and manualFlags) == 0) return@guarded
                    val current = session.manuallyChanged() ?: return@guarded
                    val device = callback.getArg(4) as Int
                    handler.post { ModuleHelper.guarded {
                        if (session.owner === current) runtime.remember(current, device)
                    } }
                }
            })))
        } catch (error: Throwable) {
            handles.asReversed().forEach { ModuleHelper.guarded { it.unhook() } }
            throw error
        }
        session.configure(AppBehaviorPolicy.volumeApps(MainModule.mPrefs))
        ModuleHelper.observePreferenceChange(object : ModuleHelper.PreferenceObserver {
            override fun onChange(key: String?) {
                if (key != null && !AppBehaviorPolicy.isVolumeKey(key)) return
                handler.post { ModuleHelper.guarded {
                    session.configure(AppBehaviorPolicy.volumeApps(MainModule.mPrefs))
                } }
            }
        })
    }

    private class VolumeRuntime(loader: ClassLoader, private val service: Class<*>, private val handler: Handler) {
        private val getService = AppWindowBehaviorHooks.method(Class.forName("android.os.ServiceManager", false, loader), "getService", String::class.java)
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
            if (session.owner !== target || target.get() == null || currentUser.invoke(null) != 0) return false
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

        fun restore(target: VolumeFocusSession.Owner, retry: Boolean = true) {
            if (!session.canRestore(target)) return
            identity {
                if (!ready(target) || memory.isEmpty()) return@identity
                // Another active media owner shares this stream. Allow one finite handoff.
                if (otherMedia(target)) {
                    if (retry) handler.postDelayed({ ModuleHelper.guarded { restore(target, false) } }, 250L)
                    return@identity
                }
                val am = manager ?: return@identity
                val route = deviceForStream.invoke(audio, AudioManager.STREAM_MUSIC) as Int
                if (route == 0) return@identity
                val saved = memory.get(target.pkg, route) ?: return@identity
                val actual = am.getStreamVolume(AudioManager.STREAM_MUSIC)
                val level = saved.coerceIn(am.getStreamMinVolume(AudioManager.STREAM_MUSIC), am.getStreamMaxVolume(AudioManager.STREAM_MUSIC))
                if (level != actual && deviceForStream.invoke(audio, AudioManager.STREAM_MUSIC) == route && session.canRestore(target)) {
                    am.setStreamVolume(AudioManager.STREAM_MUSIC, level, 0)
                }
            }
        }

        fun remember(target: VolumeFocusSession.Owner, route: Int) = identity {
            if (route == 0 || !ready(target) || otherMedia(target) || deviceForStream.invoke(audio, AudioManager.STREAM_MUSIC) != route) return@identity
            val value = manager!!.getStreamVolume(AudioManager.STREAM_MUSIC)
            if (session.owner === target && memory.put(target.pkg, route, value)) {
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

/** Only the focus transition is locked. AudioService calls happen outside this monitor. */
internal class VolumeFocusSession {
    class Owner(requester: Any, val pkg: String, val uid: Int) : WeakReference<Any>(requester)
    @Volatile private var selected: Set<String> = emptySet()
    val enabled get() = selected.isNotEmpty()
    @Volatile var owner: Owner? = null
        private set
    private var restoreAllowed = false

    @Synchronized
    fun gained(requester: Any, pkg: String, uid: Int, accepted: Boolean): Owner? {
        if (owner?.get() === requester) return null
        val next = if (accepted && pkg in selected) Owner(requester, pkg, uid) else null
        restoreAllowed = next != null
        owner = next
        return next
    }

    @Synchronized fun released(requester: Any?) {
        if (owner?.get() === requester) owner = null
    }

    @Synchronized fun configure(packages: Set<String>) {
        selected = packages
        val current = owner ?: return
        if (current.pkg !in packages) owner = null
    }

    @Synchronized fun manuallyChanged(): Owner? {
        restoreAllowed = false
        return owner
    }

    @Synchronized fun canRestore(target: Owner) = restoreAllowed && owner === target && target.get() != null
}

internal class VolumeMemory {
    private companion object {
        const val MAX_ENTRIES = 256
        const val MAX_STORE_CHARS = 32768 // SettingsState.MAX_LENGTH_PER_STRING
    }

    private val entries = LinkedHashMap<String, Int>()
    fun isEmpty() = entries.isEmpty()
    fun get(pkg: String, route: Int): Int? = entries["$pkg@$route"]
    fun put(pkg: String, route: Int, value: Int): Boolean {
        val key = "$pkg@$route"
        if (entries[key] == value) return false
        entries.remove(key)
        entries[key] = value
        if (entries.size > MAX_ENTRIES) entries.remove(entries.keys.first())
        return true
    }
    fun encode(): String = fittingRecords(buildString {
        for ((key, level) in entries) {
            if (isNotEmpty()) append(';')
            append(key).append('=').append(level)
        }
    })

    // Discard whole oldest records so a size limit cannot turn a stored level of 15 into 1.
    private fun fittingRecords(value: String): String {
        if (value.length <= MAX_STORE_CHARS) return value
        val separator = value.indexOf(';', value.length - MAX_STORE_CHARS - 1)
        return if (separator < 0) "" else value.substring(separator + 1)
    }

    fun decode(value: String) {
        entries.clear()
        val records = fittingRecords(value)
        var start = records.length
        for (i in 0 until MAX_ENTRIES) {
            start = records.lastIndexOf(';', start - 1)
            if (start < 0) break
        }
        records.substring(start + 1).splitToSequence(';').forEach { entry ->
            val at = entry.lastIndexOf('=')
            if (at <= 0 || entry.lastIndexOf('@', at - 1) < 0) return@forEach
            val level = entry.substring(at + 1).toIntOrNull() ?: return@forEach
            if (level in 0..1000) entries[entry.substring(0, at)] = level
        }
    }
}
