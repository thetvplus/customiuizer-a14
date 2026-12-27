package tv.withaibuild.customiuizer.mods

import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Binder
import android.os.Process
import io.github.libxposed.api.XposedInterface
import tv.withaibuild.customiuizer.mods.utils.HookerClassHelper.MethodHook
import tv.withaibuild.customiuizer.mods.utils.ModuleHelper
import tv.withaibuild.customiuizer.mods.utils.PreparedHookBatch
import tv.withaibuild.customiuizer.mods.utils.XposedHelpers
import java.lang.ref.SoftReference
import java.lang.reflect.Modifier
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.abs

/** Expand only the Settings reply. The service's regional flag, cloud policy and cached rows stay native. */
internal object ForceDarkAppHooks {
    private const val PER_USER = 100_000

    fun install(loader: ClassLoader) {
        val owner = XposedHelpers.findClass("com.android.server.ForceDarkAppListManager", loader)
        val data = XposedHelpers.findClass("com.miui.darkmode.DarkModeAppData", loader)
        val detail = XposedHelpers.findClass("com.miui.darkmode.DarkModeAppDetailInfo", loader)
        val policy = XposedHelpers.findClass("com.android.server.DarkModeAppSettingsInfo", loader)
        val hooks = Hooks(owner, data, detail, policy)
        check(PreparedHookBatch().install(hooks.entries(owner, data)).isActive)
    }

    private fun Class<*>.method(name: String, result: Class<*>, vararg args: Class<*>) =
        getDeclaredMethod(name, *args).apply {
            require(!Modifier.isStatic(modifiers) && returnType == result) { toString() }
            isAccessible = true
        }

    private fun userApp(info: ApplicationInfo, user: Int): Boolean =
        info.flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) == 0 &&
            Process.isApplicationUid(info.uid) && info.uid / PER_USER == user

    internal class Hooks(owner: Class<*>, data: Class<*>, detail: Class<*>, policy: Class<*>) {
        private val packages = XposedHelpers.findField(owner, "mAppListCacheRef")
        private val rules = XposedHelpers.findField(owner, "mForceDarkAppSettings")
        private val pm = XposedHelpers.findField(owner, "mPackageManager")
        private val security = XposedHelpers.findField(owner, "mSecurityManagerService")
        private val getEnabled = security.type.method("getAppDarkModeForUser", java.lang.Boolean.TYPE, String::class.java, Integer.TYPE)
        private val getInfo = owner.method("getAppInfo", detail, policy, ApplicationInfo::class.java, Integer.TYPE)
        private val isVisible = policy.method("isShowInSettings", java.lang.Boolean.TYPE)
        private val getOverride = policy.method("getOverrideEnableValue", Integer.TYPE)
        private val getPackage = detail.method("getPkgName", String::class.java)
        private val getTime = data.method("getCreateTime", java.lang.Long.TYPE)
        private val setTime = data.method("setCreateTime", Void.TYPE, java.lang.Long.TYPE)
        private val getRows = data.method("getDarkModeAppDetailInfoList", List::class.java)
        private val setRows = data.method("setDarkModeAppDetailInfoList", Void.TYPE, List::class.java)
        private val newData = data.getConstructor()
        private val newRule = policy.getConstructor()

        init {
            require(SoftReference::class.java.isAssignableFrom(packages.type))
            require(Map::class.java.isAssignableFrom(rules.type) && PackageManager::class.java.isAssignableFrom(pm.type))
            require(listOf(packages, rules, pm, security).none { Modifier.isStatic(it.modifiers) })
        }

        // Settings sends its last createTime back and reuses its disk cache on a null reply.
        // Only a matching reply for this user may reuse a native timestamp. A negative timestamp
        // forces a native rebuild after disabling, including across a system_server restart.
        private class Reply(val stamp: Long = 0, val user: Int = -1)
        private val last = AtomicReference(Reply())

        val listHook = object : MethodHook() {
            override fun intercept(chain: XposedInterface.Chain): Any? {
                if (!SystemDisplayHooks.showUserDarkModeApps || Binder.getCallingPid() == Process.myPid()) return chain.proceed()
                val uid = Binder.getCallingUid()
                val user = chain.getArg(1) as? Int ?: return chain.proceed()
                if (uid % PER_USER != Process.SYSTEM_UID || uid / PER_USER != user) return chain.proceed()
                val stamp = chain.getArg(0) as? Long ?: return chain.proceed()
                val previous = last.get()
                val time = if (previous.user == user && previous.stamp == stamp) abs(stamp) else 0L
                val result = if (stamp == time) chain.proceed() else chain.proceed(arrayOf<Any?>(time, user))
                if (result == null || !SystemDisplayHooks.showUserDarkModeApps) return result
                val manager = chain.thisObject ?: return result
                return ModuleHelper.guarded(result) { expand(manager, result, user, previous) }
            }
        }

        private fun expand(manager: Any, result: Any, user: Int, previous: Reply): Any {
            // getInstalledPkgList() has just populated this soft reference. Never start another package scan.
            val installed = (packages.get(manager) as? SoftReference<*>)?.get() as? List<*> ?: return result
            val time = getTime.invoke(result) as Long
            val native = getRows.invoke(result) as? List<*> ?: return result
            val config = rules.get(manager) as? Map<*, *> ?: return result
            val names = HashSet<String>(native.size + installed.size)
            for (row in native) names.add(getPackage.invoke(row) as? String ?: return result)
            var rows: ArrayList<Any?>? = null
            var fallback: Any? = null
            for (pkg in installed) {
                val app = (pkg as? PackageInfo)?.applicationInfo ?: continue
                val name = app.packageName ?: continue
                if (!userApp(app, user) || !names.add(name)) continue
                val setting = config[name] ?: fallback ?: newRule.newInstance().also { fallback = it }
                val row = getInfo.invoke(manager, setting, app, user) ?: continue
                if (rows == null) rows = ArrayList(native)
                rows.add(row)
            }
            if (!SystemDisplayHooks.showUserDarkModeApps) return result
            if (rows == null) {
                if (time > 0) last.compareAndSet(previous, Reply(time, user))
                return result
            }
            val reply = newData.newInstance()
            setRows.invoke(reply, rows)
            // A write racing this query must not be hidden by publishing an older cache hit.
            if (time > 0 && last.compareAndSet(previous, Reply(-time, user))) setTime.invoke(reply, -time)
            return reply
        }

        val writeHook = object : MethodHook() {
            override fun intercept(chain: XposedInterface.Chain): Any? {
                val result = chain.proceed()
                // Native setAppDarkModeEnable advances createTime only for its own rows.
                if (SystemDisplayHooks.showUserDarkModeApps || last.get().user >= 0) last.set(Reply())
                return result
            }
        }

        val enabledHook = object : MethodHook() {
            override fun intercept(chain: XposedInterface.Chain): Any? {
                val result = chain.proceed()
                if (!SystemDisplayHooks.showUserDarkModeApps || result !is Boolean) return result
                val name = chain.getArg(0) as? String ?: return result
                val user = chain.getArg(1) as? Int ?: return result
                val owner = chain.thisObject
                return ModuleHelper.guarded(result) {
                    val rule = (rules.get(owner) as? Map<*, *>)?.get(name) ?: return@guarded result
                    if (isVisible.invoke(rule) == true || (getOverride.invoke(rule) as Int) !in 1..2) return@guarded result
                    // Hidden rules may pin the answer. Only the owning app or system can read the user's choice.
                    val caller = Binder.getCallingUid()
                    if (caller / PER_USER != user) return@guarded result
                    val app = try {
                        (pm.get(owner) as PackageManager).getApplicationInfo(name, PackageManager.ApplicationInfoFlags.of(0))
                    } catch (_: PackageManager.NameNotFoundException) {
                        return@guarded result
                    }
                    if (!userApp(app, user) || (caller != app.uid && caller % PER_USER != Process.SYSTEM_UID)) return@guarded result
                    getEnabled.invoke(security.get(owner), name, user) as Boolean
                }
            }
        }

        fun entries(owner: Class<*>, data: Class<*>) = listOf(
            owner.method("getDarkModeAppList", data, java.lang.Long.TYPE, Integer.TYPE) to listHook,
            owner.method("setAppDarkModeEnable", Void.TYPE, String::class.java, java.lang.Boolean.TYPE, Integer.TYPE) to writeHook,
            owner.method("getAppDarkModeEnable", java.lang.Boolean.TYPE, String::class.java, Integer.TYPE) to enabledHook
        )
    }
}
