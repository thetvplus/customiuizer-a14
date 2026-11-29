package tv.withaibuild.customiuizer.ui.apps

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import androidx.core.net.toUri
import miui.securityspace.XSpaceUserHandle.USER_XSPACE
import tv.withaibuild.customiuizer.BuildConfig
import tv.withaibuild.customiuizer.PrefsProvider
import tv.withaibuild.customiuizer.mods.utils.FatalErrors
import tv.withaibuild.customiuizer.utils.AppData
import tv.withaibuild.customiuizer.utils.AppHelper
import tv.withaibuild.customiuizer.utils.isSystemApplication
import java.lang.reflect.Method

/** One package query per kind until a package change or memory trim. */
internal enum class AppCatalog(private val query: (Context) -> List<AppData>) {
    INSTALLED(::queryInstalled), LAUNCHABLE(::queryLaunchable), SHARE(::queryShare), OPEN_WITH(::queryOpenWith);

    private var snapshot: Lazy<List<AppData>>? = null

    fun load(context: Context): List<AppData> {
        val generation = synchronized(this) {
            snapshot ?: context.applicationContext.let { app ->
                lazy { query(app) }.also { snapshot = it }
            }
        }
        // PackageManager runs outside the lock. Invalidation can detach an in-flight query.
        return generation.value
    }

    @Synchronized
    fun current(): List<AppData>? = snapshot?.takeIf { it.isInitialized() }?.value

    @Synchronized
    fun invalidate() {
        snapshot = null
    }
}

private val allActivityFlags = PackageManager.ResolveInfoFlags.of(
    (PackageManager.MATCH_ALL or PackageManager.MATCH_DISABLED_COMPONENTS).toLong()
)

private fun hasCrossUserPermission(context: Context): Boolean {
    return context.packageManager.checkPermission("android.permission.INTERACT_ACROSS_USERS", BuildConfig.APPLICATION_ID) == PackageManager.PERMISSION_GRANTED
}

@SuppressLint("DiscouragedPrivateApi")
private fun getPackageInfoAsUser(): Method? {
    return try {
        PackageManager::class.java.getMethod("getPackageInfoAsUser", String::class.java, Integer.TYPE, Integer.TYPE)
    } catch (t: Exception) {
        AppHelper.log(t)
        null
    }
}

private val appLabelComparator = Comparator<AppData> { a, b ->
    a.label.compareTo(b.label, ignoreCase = true)
}

private fun getDualUserPackageInfoMethod(context: Context): Method? {
    return if (hasCrossUserPermission(context)) getPackageInfoAsUser() else null
}

private fun addAppWithDualUser(
    result: ArrayList<AppData>,
    app: AppData,
    pm: PackageManager,
    dualUserMethod: Method?
) {
    app.prepareForList()
    result.add(app)
    dualUserMethod ?: return
    try {
        if (dualUserMethod.invoke(pm, app.pkgName, 0, USER_XSPACE) != null) {
            val appDual = AppData().apply {
                enabled = app.enabled
                isSystemApp = app.isSystemApp
                label = app.label
                pkgName = app.pkgName
                actName = app.actName
                user = USER_XSPACE
                prepareForList()
            }
            result.add(appDual)
        }
    } catch (ignore: Throwable) {
        FatalErrors.unwrapAndRethrowIfFatal(ignore)
    }
}

private fun queryInstalled(context: Context): List<AppData> {
    val pm = context.packageManager
    val dualUserMethod = getDualUserPackageInfoMethod(context)

    val flags = PackageManager.ApplicationInfoFlags.of(
        (PackageManager.GET_META_DATA or PackageManager.MATCH_DISABLED_COMPONENTS).toLong()
    )
    val packs = pm.getInstalledApplications(flags)
    val installedApps = ArrayList<AppData>()
    for (pack in packs) try {
        val app = AppData().apply {
            enabled = pack.enabled
            isSystemApp = isSystemApplication(pack.flags)
            label = pack.loadLabel(pm).toString()
            pkgName = pack.packageName
            actName = "-"
        }
        addAppWithDualUser(installedApps, app, pm, dualUserMethod)
    } catch (e: Exception) {
        AppHelper.log(e)
    }
    installedApps.sortWith(appLabelComparator)
    return installedApps
}

private fun queryLaunchable(context: Context): List<AppData> {
    val pm = context.packageManager
    val dualUserMethod = getDualUserPackageInfoMethod(context)

    val mainIntent = Intent(Intent.ACTION_MAIN, null)
    mainIntent.addCategory(Intent.CATEGORY_LAUNCHER)
    val packs = pm.queryIntentActivities(mainIntent, PackageManager.ResolveInfoFlags.of(0))
    val launchable = ArrayList<AppData>()
    for (pack in packs) try {
        val app = AppData().apply {
            pkgName = pack.activityInfo.applicationInfo.packageName
            actName = pack.activityInfo.name
            enabled = pack.activityInfo.enabled
            isSystemApp = isSystemApplication(pack.activityInfo.applicationInfo.flags)
            label = pack.loadLabel(pm).toString()
        }
        addAppWithDualUser(launchable, app, pm, dualUserMethod)
    } catch (t: Exception) {
        AppHelper.log(t)
    }
    launchable.sortWith(appLabelComparator)
    return launchable
}

private fun buildUniquePackageAppList(
    pm: PackageManager,
    packs: List<ResolveInfo>,
    dualUserMethod: Method?
): ArrayList<AppData> {
    val result = ArrayList<AppData>()
    val seenPackages = HashSet<String>(packs.size)
    for (pack in packs) try {
        val packageName = pack.activityInfo.applicationInfo.packageName
        if (packageName in seenPackages) continue
        val app = AppData().apply {
            pkgName = packageName
            actName = "-"
            enabled = pack.activityInfo.applicationInfo.enabled
            isSystemApp = isSystemApplication(pack.activityInfo.applicationInfo.flags)
            label = pack.activityInfo.applicationInfo.loadLabel(pm).toString()
        }
        seenPackages.add(packageName)
        addAppWithDualUser(result, app, pm, dualUserMethod)
    } catch (e: Exception) {
        AppHelper.log(e)
    }
    result.sortWith(appLabelComparator)
    return result
}

private fun queryShare(context: Context): List<AppData> {
    val pm = context.packageManager
    val dualUserMethod = getDualUserPackageInfoMethod(context)

    val mainIntent = Intent().apply {
        action = Intent.ACTION_SEND
        type = "*/*"
        putExtra("CustoMIUIzer", true)
    }
    val packs = pm.queryIntentActivities(mainIntent, allActivityFlags)
    return buildUniquePackageAppList(pm, packs, dualUserMethod)
}

private fun queryOpenWith(context: Context): List<AppData> {
    val pm = context.packageManager
    val dualUserMethod = getDualUserPackageInfoMethod(context)

    val mainIntent = Intent().apply {
        action = Intent.ACTION_VIEW
        setDataAndType("content://${PrefsProvider.AUTHORITY}/test/5".toUri(), "*/*")
        putExtra("CustoMIUIzer", true)
    }
    val mainIntent2 = Intent().apply {
        action = Intent.ACTION_VIEW
        data = "https://github.com".toUri()
        putExtra("CustoMIUIzer", true)
    }
    val packs = pm.queryIntentActivities(mainIntent, allActivityFlags).toMutableList()
    packs.addAll(pm.queryIntentActivities(mainIntent2, PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_ALL.toLong())))

    return buildUniquePackageAppList(pm, packs, dualUserMethod)
}
