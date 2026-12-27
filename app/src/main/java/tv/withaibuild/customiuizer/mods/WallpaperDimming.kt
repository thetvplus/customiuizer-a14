package tv.withaibuild.customiuizer.mods

import android.os.Handler
import android.os.Looper
import io.github.libxposed.api.XposedInterface
import java.lang.ref.WeakReference
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import tv.withaibuild.customiuizer.mods.utils.FeatureInstallResult
import tv.withaibuild.customiuizer.mods.utils.HookerClassHelper.MethodHook
import tv.withaibuild.customiuizer.mods.utils.ModuleHelper
import tv.withaibuild.customiuizer.mods.utils.PreferenceObserverRegistry
import tv.withaibuild.customiuizer.mods.utils.PreparedHookBatch
import tv.withaibuild.customiuizer.mods.utils.XposedHelpers
import tv.withaibuild.customiuizer.utils.PrefMap

/** WallpaperT supplies independent dark-mode and brightness-dependent shader flags. */
internal class WallpaperDimming(private val prefs: PrefMap, resolve: (String) -> Class<*>) : MethodHook() {
    companion object {
        private const val KEY = "launcher_disable_wallpaper_dimming"

        fun install(loader: ClassLoader, prefs: PrefMap): FeatureInstallResult {
            val hooks = ModuleHelper.guarded(null) {
                WallpaperDimming(prefs) { XposedHelpers.findClass(it, loader) }.entries()
            } ?: return FeatureInstallResult.FAILED_PERMANENT
            return PreparedHookBatch().install(hooks)
        }
    }

    private val renderer = resolve("com.miui.miwallpaper.opengl.AnimImageWallpaperRenderer")
    private val desktop = resolve("com.miui.miwallpaper.container.openGL.DesktopAnimImageWallpaperRenderer")
    private val keyguard = resolve("com.miui.miwallpaper.container.openGL.KeyguardAnimImageWallpaperRenderer")
    private val program = resolve("com.miui.miwallpaper.opengl.AnimatorProgram")
    private val animator = XposedHelpers.findField(renderer, "mAnimator").also {
        require(it.type == program && !Modifier.isStatic(it.modifiers))
    }
    private val refresh = renderer.command("refresh")
    private val setMask = program.command("updateMaskLayerStatus", java.lang.Boolean.TYPE, java.lang.Boolean.TYPE)

    private fun Class<*>.command(name: String, vararg args: Class<*>): Method =
        getDeclaredMethod(name, *args).apply {
            require(!Modifier.isStatic(modifiers) && returnType == Void.TYPE)
            isAccessible = true
        }

    fun entries(): List<Pair<Method, MethodHook>> {
        require(renderer.isAssignableFrom(desktop) && renderer.isAssignableFrom(keyguard))
        val mask = renderer.command("updateMaskLayerStatus", java.lang.Boolean.TYPE, java.lang.Boolean.TYPE)
        val finish = renderer.command("finish")
        return listOf(mask to this, finish to object : MethodHook() {
            override fun intercept(chain: XposedInterface.Chain): Any? {
                val owner = chain.thisObject
                if (owner != null) ModuleHelper.guarded { release(owner) }
                return chain.proceed()
            }
        })
    }

    override fun intercept(chain: XposedInterface.Chain): Any? {
        val owner = chain.thisObject ?: return chain.proceed()
        // PreviewGlassAnimRender shares this method with the two actual wallpapers.
        if (owner.javaClass != desktop && owner.javaClass != keyguard) return chain.proceed()
        if (chain.getArg(1) != true) {
            ModuleHelper.guarded { release(owner) }
            return chain.proceed()
        }
        val night = chain.getArg(0) as? Boolean ?: return chain.proceed()
        val binding = ModuleHelper.guarded(null) {
            when (val existing = PreferenceObserverRegistry.observerFor(owner)) {
                is Binding -> existing
                null -> Looper.myLooper()?.let { looper ->
                    Binding(owner, looper).also { ModuleHelper.observePreferenceChange(it, owner) }
                }
                else -> null
            }
        } ?: return chain.proceed()
        val remove = prefs.getBoolean(KEY)
        val result = try {
            if (remove) chain.proceed(arrayOf(night, false)) else chain.proceed()
        } catch (failure: Throwable) {
            // A failed native update leaves no reliable mask to replay.
            ModuleHelper.guarded { release(owner) }
            throw failure
        }
        binding.night = night
        binding.removed = remove
        return result
    }

    private fun release(owner: Any) {
        val binding = PreferenceObserverRegistry.observerFor(owner) as? Binding ?: return
        binding.clear()
        binding.handler.removeCallbacks(binding)
        ModuleHelper.unregisterPreferenceObserver(owner)
    }

    // Mask updates and finish run on the engine's render looper. Only a native
    // true second flag needs a binding. Re-read mAnimator after surface recreation.
    private inner class Binding(owner: Any, looper: Looper) :
        WeakReference<Any>(owner), ModuleHelper.PreferenceObserver, Runnable {
        val handler = Handler(looper)
        var night = false
        var removed = false

        override fun onChange(key: String?) {
            if (key == null || key == KEY) handler.post(this)
        }

        override fun run() = ModuleHelper.guarded {
            val owner = get() ?: return@guarded
            val remove = prefs.getBoolean(KEY)
            if (removed == remove) return@guarded
            val current = animator.get(owner) ?: return@guarded
            setMask.invoke(current, night, !remove)
            removed = remove
            refresh.invoke(owner)
        }
    }
}
