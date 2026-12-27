package tv.withaibuild.customiuizer.mods

import android.app.admin.DevicePolicyManager
import android.content.pm.ApplicationInfo
import android.os.Handler
import android.os.Message
import android.view.Menu
import android.view.MenuInflater
import java.lang.ref.WeakReference
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import tv.withaibuild.customiuizer.mods.utils.HookerClassHelper.AfterHookCallback
import tv.withaibuild.customiuizer.mods.utils.HookerClassHelper.BeforeHookCallback
import tv.withaibuild.customiuizer.mods.utils.HookerClassHelper.MethodHook
import tv.withaibuild.customiuizer.mods.utils.ModuleHelper
import tv.withaibuild.customiuizer.mods.utils.PreparedHookBatch
import tv.withaibuild.customiuizer.mods.utils.XposedHelpers
import tv.withaibuild.customiuizer.utils.PrefMap

internal fun appManagerInfoField(owner: Class<*>): Field = owner.declaredFields.single {
    it.type == ApplicationInfo::class.java && !Modifier.isStatic(it.modifiers) && !Modifier.isFinal(it.modifiers)
}.apply { isAccessible = true }

/** Keep Security Center's own menu, confirmation, user selection and clear-data operation. */
internal object AppClearDataHooks {
    const val KEY = "various_native_clear_data"

    fun install(loader: ClassLoader, prefs: PrefMap) = PreparedHookBatch().install(prepare(
        XposedHelpers.findClass("com.miui.appmanager.ApplicationsDetailsActivity", loader),
        XposedHelpers.findClass("com.miui.appmanager.fragment.AMStorageDetailsFragment", loader),
        XposedHelpers.findClass("com.miui.appmanager.AppManageUtils", loader), prefs,
    ))

    internal fun prepare(activity: Class<*>, storage: Class<*>, utils: Class<*>, prefs: PrefMap): List<Pair<Method, MethodHook>> {
        val policy = XposedHelpers.findMethodsByExactParameters(utils, Boolean::class.javaPrimitiveType,
            ApplicationInfo::class.java, DevicePolicyManager::class.java, String::class.java).single()
        check(Modifier.isStatic(policy.modifiers) && Modifier.isPublic(policy.modifiers))
        val details = Page(activity, policy, prefs)
        val fragment = Page(storage, policy, prefs)
        val menu = activity.getDeclaredMethod("onCreateOptionsMenu", Menu::class.java)
        val storageMenu = storage.getDeclaredMethod("onCreateOptionsMenu", Menu::class.java, MenuInflater::class.java)
        check(menu.returnType == Boolean::class.javaPrimitiveType && storageMenu.returnType == Void.TYPE)

        // Message 1 replaces ApplicationInfo after enable/disable. A separate message reads
        // it for the clear-data menu, so use the handler boundary, not the inlined setter.
        val handler = activity.declaredFields.single {
            !Modifier.isStatic(it.modifiers) && it.type.superclass == Handler::class.java &&
                it.type.name.startsWith(activity.name + "$")
        }.type
        val owner = handler.declaredFields.single {
            it.type == WeakReference::class.java && !Modifier.isStatic(it.modifiers)
        }.apply { isAccessible = true }
        return listOf(
            menu to details.beforeMenu, storageMenu to fragment.beforeMenu,
            activity.getDeclaredMethod("onResume") to details.afterRefresh,
            storage.getDeclaredMethod("onResume") to fragment.afterRefresh,
            handler.getDeclaredMethod("handleMessage", Message::class.java) to object : MethodHook() {
                override fun after(callback: AfterHookCallback) {
                    if (callback.getThrowable() != null || (callback.getArg(0) as? Message)?.what != 1) return
                    val page = (owner.get(callback.getThisObject()) as? WeakReference<*>)?.get()
                    if (activity.isInstance(page)) details.bind(page)
                }
            },
        )
    }

    private class Page(owner: Class<*>, private val policy: Method, private val prefs: PrefMap) {
        private val info = appManagerInfoField(owner)
        private val manager = owner.declaredFields.single {
            it.type == DevicePolicyManager::class.java && !Modifier.isStatic(it.modifiers)
        }.apply { isAccessible = true }

        val beforeMenu = object : MethodHook() {
            override fun before(callback: BeforeHookCallback) = bind(callback.getThisObject())
        }
        val afterRefresh = object : MethodHook() {
            override fun after(callback: AfterHookCallback) {
                if (callback.getThrowable() == null) bind(callback.getThisObject())
            }
        }

        fun bind(page: Any?) = ModuleHelper.guarded {
            if (page == null || !prefs.getBoolean(KEY)) return@guarded
            val source = info.get(page) as? ApplicationInfo ?: return@guarded
            if (source.manageSpaceActivityName == null || source.packageName.isNullOrEmpty()) return@guarded
            val dpm = manager.get(page) as? DevicePolicyManager ?: return@guarded
            // With a manage-space activity the native predicate can skip admin/system checks.
            // Evaluate the normal branch first. A denied app keeps its original entry.
            val local = ApplicationInfo(source).apply { manageSpaceActivityName = null }
            if (policy.invoke(null, local, dpm, source.packageName) == true) info.set(page, local)
        }
    }
}
