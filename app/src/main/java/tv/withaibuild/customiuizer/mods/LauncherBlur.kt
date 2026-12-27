package tv.withaibuild.customiuizer.mods

import android.animation.ValueAnimator
import android.view.Window
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import tv.withaibuild.customiuizer.mods.utils.FatalErrors
import tv.withaibuild.customiuizer.mods.utils.XposedHelpers

/** Bound to the installing launcher loader. Neither hook retains an Activity or Window. */
internal class LauncherBlur private constructor(
    private val showing: Method,
    private val start: Method,
    val endpoint: Method,
) {
    val launcher: Class<*> get() = showing.declaringClass
    val utils: Class<*> get() = start.declaringClass

    // isFolderShowing already reads FolderCling.isOpened on the supported launchers.
    // An unknown window or a failed query must not be treated as a closed folder.
    fun isFolderActiveForBlur(host: Any?): Boolean? {
        if (!launcher.isInstance(host)) return null
        return try {
            showing.invoke(host) as Boolean
        } catch (t: Throwable) {
            FatalErrors.unwrapAndRethrowIfFatal(t)
            null
        }
    }

    fun apply(ratio: Float, window: Window, animate: Boolean) {
        try {
            start.invoke(null, ratio, window, animate)
        } catch (e: InvocationTargetException) {
            throw e.targetException
        }
    }

    companion object {
        fun resolve(loader: ClassLoader): LauncherBlur? {
            return resolve(
                XposedHelpers.findClassIfExists("com.miui.home.launcher.Launcher", loader) ?: return null,
                XposedHelpers.findClassIfExists("com.miui.home.launcher.common.BlurUtils", loader) ?: return null,
            )
        }

        fun resolve(launcher: Class<*>, utils: Class<*>): LauncherBlur? {
            val showing = XposedHelpers.findMethodExactIfExists(launcher, "isFolderShowing") ?: return null
            if (showing.returnType != java.lang.Boolean.TYPE || Modifier.isStatic(showing.modifiers)) return null
            val start = XposedHelpers.findMethodExactIfExists(utils, "fastBlur",
                java.lang.Float.TYPE, Window::class.java, java.lang.Boolean.TYPE) ?: return null
            if (!start.isBlurMethod()) return null
            // The short overload supplies the ROM duration and delegates to the long one.
            val endpoint = XposedHelpers.findMethodExactIfExists(utils, "fastBlur",
                java.lang.Float.TYPE, Window::class.java, java.lang.Boolean.TYPE, java.lang.Long.TYPE)
            return LauncherBlur(showing, start, endpoint?.takeIf { it.isBlurMethod() } ?: start)
        }

        private fun Method.isBlurMethod() = Modifier.isStatic(modifiers) && returnType == ValueAnimator::class.java
    }
}
