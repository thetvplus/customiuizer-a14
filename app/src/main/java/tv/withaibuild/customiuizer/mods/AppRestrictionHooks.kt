package tv.withaibuild.customiuizer.mods

import android.content.Context
import android.content.pm.ApplicationInfo
import android.util.ArrayMap
import io.github.libxposed.api.XposedInterface
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import tv.withaibuild.customiuizer.mods.utils.FeatureInstallResult
import tv.withaibuild.customiuizer.mods.utils.HookerClassHelper.MethodHook
import tv.withaibuild.customiuizer.mods.utils.ModuleHelper
import tv.withaibuild.customiuizer.mods.utils.PreparedHookBatch
import tv.withaibuild.customiuizer.mods.utils.XposedHelpers
import tv.withaibuild.customiuizer.utils.PrefMap

internal object AppRestrictionHooks {
    const val KEY = "various_restrictapp"

    fun installSecurityCenter(loader: ClassLoader, prefs: PrefMap, firewallOnly: Boolean) =
        PreparedHookBatch().install(if (firewallOnly) {
            val service = XposedHelpers.findClass("com.miui.networkassistant.service.FirewallService", loader)
            listOf(firewallRule(service, prefs))
        } else {
            val details = XposedHelpers.findClass("com.miui.appmanager.ApplicationsDetailsActivity", loader)
            val network = XposedHelpers.findClass("com.miui.networkassistant.ui.fragment.ShowAppDetailFragment", loader)
            listOf(detailsPage(details, prefs), networkPage(network, prefs))
        })

    // initView derives the restriction UI from FLAG_SYSTEM. The shared AppManageUtils
    // query also supplies clear-data policy, which must see the real package flags.
    internal fun detailsPage(owner: Class<*>, prefs: PrefMap): Pair<Method, MethodHook> {
        val init = owner.getDeclaredMethod("initView")
        check(init.returnType == Void.TYPE && !Modifier.isStatic(init.modifiers))
        return init to pageInfo(prefs, appManagerInfoField(owner)) { source ->
            // As before, only the primary user's app details opt into the extra controls.
            if (source.javaClass != ApplicationInfo::class.java) return@pageInfo null
            source as ApplicationInfo
            if (source.uid !in 0 until 100_000 || source.flags and ApplicationInfo.FLAG_SYSTEM == 0) null
            else ApplicationInfo(source).apply { flags = flags and ApplicationInfo.FLAG_SYSTEM.inv() }
        }
    }

    internal fun networkPage(owner: Class<*>, prefs: PrefMap): Pair<Method, MethodHook> {
        val init = owner.getDeclaredMethod("initFirewallData")
        val info = owner.getDeclaredField("mAppInfo").apply { isAccessible = true }
        val system = info.type.getField("isSystemApp")
        val copy = info.type.getConstructor(info.type)
        check(init.returnType == Void.TYPE && !Modifier.isStatic(init.modifiers) && !Modifier.isStatic(info.modifiers) &&
            system.type == Boolean::class.javaPrimitiveType && !Modifier.isStatic(system.modifiers))
        // AppMonitorWrapper owns the original. Use the host's copy constructor, including uid and tagId.
        return init to pageInfo(prefs, info) { source ->
            if (source.javaClass != info.type || !system.getBoolean(source)) null
            else copy.newInstance(source).also { system.setBoolean(it, false) }
        }
    }

    private fun pageInfo(prefs: PrefMap, field: Field, copy: (Any) -> Any?) = object : MethodHook() {
        override fun intercept(chain: XposedInterface.Chain): Any? {
            if (!prefs.getBoolean(KEY)) return chain.proceed()
            val page = chain.thisObject ?: return chain.proceed()
            val original = ModuleHelper.guarded<Any?>(null) { field.get(page) } ?: return chain.proceed()
            val local = ModuleHelper.guarded<Any?>(null) {
                copy(original)?.also { field.set(page, it) }
            } ?: return chain.proceed()
            try {
                return chain.proceed()
            } finally {
                ModuleHelper.guarded { if (field.get(page) === local) field.set(page, original) }
            }
        }
    }

    // The service loads the saved rules first. Only its subsequent reset of system apps to Allow is optional.
    internal fun firewallRule(owner: Class<*>, prefs: PrefMap) =
        owner.getDeclaredMethod("setSystemAppWifiRuleAllow", ArrayMap::class.java).apply {
            check(returnType == Void.TYPE && !Modifier.isStatic(modifiers))
        } to overrideWhenEnabled(prefs, null)

    fun installPowerKeeper(loader: ClassLoader, prefs: PrefMap, process: String?): FeatureInstallResult {
        val ui = when (process) {
            "com.miui.powerkeeper" -> false
            "com.miui.powerkeeper:ui" -> true
            else -> return FeatureInstallResult.SKIPPED
        }
        val owner = if (ui) "com.miui.powerkeeper.provider.PreSetApp" else "com.miui.powerkeeper.provider.PreSetGroup"
        return PreparedHookBatch().install(powerRules(XposedHelpers.findClass(owner, loader),
            XposedHelpers.findClass("com.miui.powerkeeper.utils.Utils", loader), ui, prefs))
    }

    internal fun powerRules(owner: Class<*>, utils: Class<*>, ui: Boolean, prefs: PrefMap): List<Pair<Method, MethodHook>> {
        // Keep the group map intact. Only initUserConfigure asks whether to substitute a group head.
        val preset = if (ui) owner.getDeclaredMethod("isPreSetApp", String::class.java)
            else owner.getDeclaredMethod("isGroupUid", Integer.TYPE)
        val icon = utils.getDeclaredMethod("pkgHasIcon", Context::class.java, String::class.java)
        check(preset.returnType == Boolean::class.javaPrimitiveType && Modifier.isStatic(preset.modifiers))
        check(icon.returnType == Boolean::class.javaPrimitiveType && Modifier.isStatic(icon.modifiers))
        return listOf(preset to overrideWhenEnabled(prefs, false), icon to overrideWhenEnabled(prefs, true))
    }

    private fun overrideWhenEnabled(prefs: PrefMap, value: Boolean?) = object : MethodHook() {
        override fun intercept(chain: XposedInterface.Chain): Any? {
            return if (prefs.getBoolean(KEY)) value else chain.proceed()
        }
    }
}
