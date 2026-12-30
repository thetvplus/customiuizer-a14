package tv.withaibuild.customiuizer.mods

import android.app.Activity
import android.app.Dialog
import android.content.Intent
import android.content.pm.ResolveInfo
import android.os.BadParcelableException
import android.os.Bundle
import android.os.Process
import android.view.View
import android.widget.CheckBox
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModuleInterface.PackageReadyParam
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import tv.withaibuild.customiuizer.MainModule
import tv.withaibuild.customiuizer.mods.utils.FatalErrors
import tv.withaibuild.customiuizer.mods.utils.HookerClassHelper.MethodHook
import tv.withaibuild.customiuizer.mods.utils.ModuleHelper
import tv.withaibuild.customiuizer.mods.utils.ProcessRouter
import tv.withaibuild.customiuizer.mods.utils.XposedHelpers
import tv.withaibuild.customiuizer.utils.Helpers.MimeType
import tv.withaibuild.customiuizer.utils.HookUtils

/** The two menus share one query and one chooser callback per host. */
internal object SystemShareMenuHooks {
    private const val INSTALLED = "a14.menu.filter"
    private const val SHARE = "system_cleanshare"
    private const val OPEN_WITH = "system_cleanopenwith"
    private const val XSPACE = 999

    fun installQuery(loader: ClassLoader) {
        val owner = XposedHelpers.findClass("com.android.server.pm.ComputerEngine", loader)
        installOnce(queryMethod(owner), List::class.java) { QueryHook(owner) }
    }

    // Both shorter overloads delegate here. Arg 4 is the calling UID, arg 5 the queried user.
    internal fun queryMethod(owner: Class<*>): Method = owner.getDeclaredMethod(
        "queryIntentActivitiesInternal", Intent::class.java, String::class.java,
        Long::class.javaPrimitiveType, Long::class.javaPrimitiveType,
        Int::class.javaPrimitiveType, Int::class.javaPrimitiveType,
        Boolean::class.javaPrimitiveType, Boolean::class.javaPrimitiveType,
    )

    fun installResolver(param: PackageReadyParam) {
        if (param.packageName == ProcessRouter.SECURITY_CORE_PACKAGE) {
            val owner = XposedHelpers.findClass("com.miui.xspace.ui.activity.XSpaceResolveActivity", param.classLoader)
            installOnce(owner.getDeclaredMethod("onCreate", Bundle::class.java)) { CoreChooserHook(owner) }
        } else {
            val owner = XposedHelpers.findClass("miui.securityspace.XSpaceResolverActivityHelper\$ResolverActivityRunner", param.classLoader)
            installOnce(owner.getDeclaredMethod("run")) { FrameworkChooserHook }
        }
    }

    private inline fun installOnce(method: Method, result: Class<*> = Void.TYPE, prepare: () -> MethodHook) {
        val owner = method.declaringClass
        require(!Modifier.isStatic(method.modifiers) && method.returnType == result)
        synchronized(owner) {
            val installed = XposedHelpers.getAdditionalStaticField(owner, INSTALLED)
            if (installed == true) return
            check(installed == null)
            val hook = prepare()
            // If intercept fails after changing the host, the other feature must not install it again.
            XposedHelpers.setAdditionalStaticField(owner, INSTALLED, false)
            checkNotNull(ModuleHelper.hookMethod(method, hook))
            XposedHelpers.setAdditionalStaticField(owner, INSTALLED, true)
        }
    }

    internal class QueryHook(owner: Class<*>) : MethodHook() {
        private val available = owner.getDeclaredMethod("isPackageAvailable", String::class.java, Int::class.javaPrimitiveType)
            .also { require(!Modifier.isStatic(it.modifiers) && it.returnType == Boolean::class.javaPrimitiveType) }

        override fun intercept(chain: XposedInterface.Chain): Any? {
            val result = chain.proceed()
            if (result !is List<*> || result.isEmpty()) return result
            val prefs = activePrefs() ?: return result
            return try {
                val intent = chain.getArg(0) as? Intent ?: return result
                if (intent.component != null || intent.`package` != null || intent.selector != null) return result
                val user = chain.getArg(5) as? Int ?: return result
                if (user != 0 && user != XSPACE) return result
                val rule = ruleFor(prefs, intent) { chain.getArg(1) as? String } ?: return result
                @Suppress("UNCHECKED_CAST")
                filterResolvedActivities(result as List<ResolveInfo>, user, rule::hidden) { pkg ->
                    available.invoke(chain.thisObject, pkg, XSPACE) == true
                }
            } catch (t: Throwable) {
                FatalErrors.unwrapAndRethrowIfFatal(t)
                if (t !is BadParcelableException && t.cause !is SecurityException) XposedHelpers.log(t)
                result
            }
        }
    }

    internal inline fun filterResolvedActivities(
        resolved: List<ResolveInfo>,
        user: Int,
        selection: (String) -> Hidden,
        hasDual: (String) -> Boolean,
    ): List<ResolveInfo> {
        val decisions = HashMap<String, Boolean>()
        var filtered: ArrayList<ResolveInfo>? = null
        for ((index, item) in resolved.withIndex()) {
            val pkg = item.activityInfo?.packageName
            val remove = pkg != null && decisions.getOrPut(pkg) {
                when (selection(pkg)) {
                    Hidden.NONE -> false
                    Hidden.BOTH -> true
                    Hidden.DUAL -> user == XSPACE
                    Hidden.ORIGINAL -> user == 0 && !hasDual(pkg)
                }
            }
            if (remove && filtered == null) filtered = ArrayList<ResolveInfo>(resolved.size).apply {
                addAll(resolved.subList(0, index))
            }
            if (!remove) filtered?.add(item)
        }
        return filtered ?: resolved
    }

    internal class CoreChooserHook(owner: Class<*>) : MethodHook() {
        // Field names differ across ROMs. Only accept the activity's single declared dialog.
        private val dialog = owner.declaredFields.single {
            !Modifier.isStatic(it.modifiers) && Dialog::class.java.isAssignableFrom(it.type)
        }.apply { isAccessible = true }

        override fun intercept(chain: XposedInterface.Chain): Any? {
            val result = chain.proceed()
            val prefs = activePrefs() ?: return result
            ModuleHelper.guarded {
                val activity = chain.thisObject as Activity
                if (activity.isFinishing || activity.isDestroyed) return@guarded
                val wrapper = activity.intent ?: return@guarded
                if (wrapper.action != "miui.intent.action.ACTION_XSPACE_RESOLVER_ACTIVITY_FROM_CORE") return@guarded
                val pkg = wrapper.getStringExtra("android.intent.extra.xspace_resolver_activity_aim_package") ?: return@guarded
                val intent = wrapper.getParcelableExtra(
                    "android.intent.extra.xspace_resolver_activity_original_intent", Intent::class.java,
                ) ?: return@guarded
                val hidden = chooserSelection(prefs, intent, pkg) ?: return@guarded
                val shown = dialog.get(activity) as? Dialog ?: return@guarded
                if (!shown.isShowing) return@guarded
                val root = shown.window?.decorView ?: return@guarded
                // This activity is exported. Never forward an incoming nested Intent on the user's behalf.
                applySelection(root, hidden, ProcessRouter.SECURITY_CORE_PACKAGE)
            }
            return result
        }
    }

    internal object FrameworkChooserHook : MethodHook() {
        override fun intercept(chain: XposedInterface.Chain): Any? {
            val result = chain.proceed()
            val prefs = activePrefs() ?: return result
            ModuleHelper.guarded {
                val runner = chain.thisObject
                // A remembered default can forward the intent without inflating the chooser.
                val root = XposedHelpers.getObjectField(runner, "mRootView") as? View ?: return@guarded
                val intent = XposedHelpers.getObjectField(runner, "mOriginalIntent") as? Intent ?: return@guarded
                val pkg = XposedHelpers.getObjectField(runner, "mAimPackageName") as? String ?: return@guarded
                val hidden = chooserSelection(prefs, intent, pkg) ?: return@guarded
                applySelection(root, hidden, "android.miui")
            }
            return result
        }
    }

    private fun chooserSelection(prefs: Map<String, Any>, intent: Intent, pkg: String): Hidden? {
        if (pkg.isEmpty() || (intent.component?.packageName ?: intent.`package` ?: pkg) != pkg) return null
        val user = Process.myUid() / 100000
        if (user != 0 && user != XSPACE) return null
        val hidden = ruleFor(prefs, intent) { null }?.hidden(pkg)
        return if (hidden == Hidden.ORIGINAL || hidden == Hidden.DUAL) hidden else null
    }

    private fun applySelection(root: View, hidden: Hidden, resourcesPackage: String) {
        fun item(name: String): View? {
            val id = HookUtils.getResId(root.resources, name, "id", resourcesPackage)
            return if (id == 0) null else root.findViewById(id)
        }
        val original = item("app1") ?: return
        val dual = item("app2") ?: return
        if (original === dual || original.visibility != View.VISIBLE || dual.visibility != View.VISIBLE) return
        val remaining = if (hidden == Hidden.ORIGINAL) dual else original
        if (!remaining.isEnabled || !remaining.hasOnClickListeners()) return
        if (resourcesPackage == "android.miui" && (item("always_option") as? CheckBox)?.isChecked == false) {
            remaining.performClick()
        } else {
            val removed = if (hidden == Hidden.ORIGINAL) original else dual
            removed.visibility = View.GONE
        }
    }

    private fun activePrefs(): Map<String, Any>? {
        val prefs = MainModule.mPrefs.getAll()
        return if (prefs[SHARE] == true || prefs[OPEN_WITH] == true) prefs else null
    }

    private inline fun ruleFor(prefs: Map<String, Any>, intent: Intent, resolvedType: () -> String?): Rule? {
        val openWith = when (intent.action) {
            Intent.ACTION_VIEW -> true
            Intent.ACTION_SEND, Intent.ACTION_SENDTO, Intent.ACTION_SEND_MULTIPLE -> false
            else -> return null
        }
        if (prefs[if (openWith) OPEN_WITH else SHARE] != true) return null
        val apps = prefs[if (openWith) "system_cleanopenwith_apps" else "system_cleanshare_apps"] as? Set<*> ?: return null
        if (apps.isEmpty()) return null
        val category = if (openWith) {
            val type = intent.type ?: resolvedType()
            if (type != null) mimeCategory(type) else when (intent.scheme) {
                "http", "https", "vnd.youtube" -> MimeType.LINK
                // An untyped content URI only matches a rule covering every type. Never query an external provider here.
                "content" -> MimeType.ALL
                else -> return null
            }
        } else {
            if (intent.dataString?.contains(':') == true) return null
            0
        }
        if (intent.getBooleanExtra("CustoMIUIzer", false)) return null
        return Rule(prefs, apps, category)
    }

    internal enum class Hidden { NONE, ORIGINAL, DUAL, BOTH }

    private class Rule(val prefs: Map<String, Any>, val apps: Set<*>, val category: Int) {
        private fun matches(id: String): Boolean {
            if (category == 0) return true
            val flags = prefs["system_cleanopenwith_apps_$id"] as? Int ?: MimeType.ALL
            return flags and category == category
        }

        fun hidden(pkg: String): Hidden {
            val main = "$pkg|0"
            val clone = "$pkg|999"
            val original = (pkg in apps || main in apps) && matches(main)
            val dual = clone in apps && matches(clone)
            return when {
                original && dual -> Hidden.BOTH
                original -> Hidden.ORIGINAL
                dual -> Hidden.DUAL
                else -> Hidden.NONE
            }
        }
    }

    private fun mimeCategory(mimeType: String): Int {
        if (mimeType.startsWith("image/")) return MimeType.IMAGE
        if (mimeType.startsWith("audio/")) return MimeType.AUDIO
        if (mimeType.startsWith("video/")) return MimeType.VIDEO
        if (mimeType.startsWith("text/")) return MimeType.DOCUMENT
        if (mimeType.startsWith("link/")) return MimeType.LINK
        if (!mimeType.startsWith("application/")) return MimeType.OTHERS

        fun subtypeStartsWith(prefix: String) = mimeType.startsWith(prefix, "application/".length)
        if (subtypeStartsWith("vnd.ms-")) {
            // The same vendor prefix also covers fonts, certificate metadata and playlists.
            if (subtypeStartsWith("vnd.ms-fontobject") || subtypeStartsWith("vnd.ms-pki.") ||
                subtypeStartsWith("vnd.ms-wpl")) return MimeType.OTHERS
            return MimeType.DOCUMENT
        }
        if (subtypeStartsWith("pdf") || subtypeStartsWith("msword") || subtypeStartsWith("rtf") ||
            subtypeStartsWith("epub+zip") || subtypeStartsWith("x-mspublisher") ||
            subtypeStartsWith("vnd.openxmlformats-") || subtypeStartsWith("vnd.oasis.opendocument.") ||
            subtypeStartsWith("vnd.sun.xml.") || subtypeStartsWith("vnd.stardivision.")) return MimeType.DOCUMENT
        if (subtypeStartsWith("vnd.android.package-archive") || subtypeStartsWith("octet-stream") ||
            subtypeStartsWith("zip") || subtypeStartsWith("x-zip") || subtypeStartsWith("rar") ||
            subtypeStartsWith("x-rar") || subtypeStartsWith("x-tar") || subtypeStartsWith("x-gtar") ||
            subtypeStartsWith("x-xz") || subtypeStartsWith("x-cab") || subtypeStartsWith("x-bzip") ||
            subtypeStartsWith("gzip") || subtypeStartsWith("x-lz") || subtypeStartsWith("x-compress") ||
            subtypeStartsWith("x-7z") || subtypeStartsWith("java-archive")) return MimeType.ARCHIVE
        return MimeType.OTHERS
    }
}
