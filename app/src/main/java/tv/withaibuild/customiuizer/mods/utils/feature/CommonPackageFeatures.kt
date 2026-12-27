package tv.withaibuild.customiuizer.mods.utils.feature

import io.github.libxposed.api.XposedModuleInterface.PackageReadyParam
import tv.withaibuild.customiuizer.mods.System as ModsSystem
import tv.withaibuild.customiuizer.mods.Various
import tv.withaibuild.customiuizer.mods.homeindicator.HomeIndicatorHooks
import tv.withaibuild.customiuizer.mods.island.IslandNativeAppSource
import tv.withaibuild.customiuizer.mods.utils.FeatureDefinition
import tv.withaibuild.customiuizer.mods.utils.FeatureInstallResult
import tv.withaibuild.customiuizer.mods.utils.FeatureSpec
import tv.withaibuild.customiuizer.mods.utils.FeatureTarget
import tv.withaibuild.customiuizer.mods.utils.InstallPhase
import tv.withaibuild.customiuizer.mods.utils.LazyFeatureSpec
import tv.withaibuild.customiuizer.mods.utils.StatusBarContentGeometry
import tv.withaibuild.customiuizer.utils.PrefMap

object CommonPackageFeatures {
    @JvmStatic
    fun hasEnabledFeature(prefs: PrefMap, packageName: String): Boolean =
        StatusBarHeightFeature.evaluateEnabled(prefs, packageName) ||
            AlarmCompatFeature.evaluateEnabled(prefs, packageName) || IslandNativeAppSource.enabled(prefs, packageName) ||
            LauncherHomeIndicatorFeature.enabled(prefs, packageName)

    @JvmStatic
    fun all(lpparam: PackageReadyParam, mPrefs: PrefMap): List<FeatureSpec> = listOf(
        LazyFeatureSpec(
            id = LauncherHomeIndicatorFeatureId,
            name = "Launcher iOS Home Indicator",
            preferenceKey = "controls_ios_home_indicator",
            target = FeatureTarget.ANY,
            phase = InstallPhase.PACKAGE_READY,
            enabled = { prefs -> LauncherHomeIndicatorFeature.enabled(prefs, lpparam.packageName.orEmpty()) },
            factory = { LauncherHomeIndicatorFeature(lpparam) },
        ),
        LazyFeatureSpec(
            id = IslandLiveSourceFeatureId,
            name = "Island Native Activity Sources",
            preferenceKey = "system_island_live_kinds",
            target = FeatureTarget.ANY,
            phase = InstallPhase.PACKAGE_READY,
            enabled = { prefs -> IslandNativeAppSource.enabled(prefs, lpparam.packageName.orEmpty()) },
            factory = { IslandLiveSourceFeature(lpparam, mPrefs) },
        ),
        LazyFeatureSpec(
            id = StatusBarHeightFeatureId,
            name = "Status Bar Height",
            preferenceKey = "system_statusbarheight",
            target = FeatureTarget.ANY,
            phase = InstallPhase.PACKAGE_READY,
            enabled = { prefs -> StatusBarHeightFeature.evaluateEnabled(prefs, lpparam.packageName.orEmpty()) },
            factory = { StatusBarHeightFeature(lpparam, mPrefs) },
        ),
        LazyFeatureSpec(
            id = AlarmCompatFeatureId,
            name = "Alarm Compat",
            preferenceKey = "various_alarmcompat",
            target = FeatureTarget.ANY,
            phase = InstallPhase.PACKAGE_READY,
            enabled = { prefs -> AlarmCompatFeature.evaluateEnabled(prefs, lpparam.packageName.orEmpty()) },
            factory = { AlarmCompatFeature(lpparam, mPrefs) },
        ),
    )
}

internal class LauncherHomeIndicatorFeature(private val param: PackageReadyParam) : FeatureDefinition {
    override val id = LauncherHomeIndicatorFeatureId
    override val name = "Launcher iOS Home Indicator"
    override val preferenceKey = HomeIndicatorHooks.KEY
    override val target = FeatureTarget.ANY
    override val phase = InstallPhase.PACKAGE_READY

    override fun isEnabled(prefs: PrefMap) = enabled(prefs, param.packageName.orEmpty())
    override fun install() = HomeIndicatorHooks.installLauncher(param)

    companion object {
        fun enabled(prefs: PrefMap, packageName: String): Boolean =
            HomeIndicatorHooks.supportsLauncher(packageName) &&
                IosHomeIndicatorFeature.evaluateEnabled(prefs)
    }
}

internal class IslandLiveSourceFeature(lpparam: PackageReadyParam, mPrefs: PrefMap) : BasePackageReadyFeature(
    lpparam, mPrefs, IslandLiveSourceFeatureId, "Island Native Activity Sources", "system_island_live_kinds", FeatureTarget.ANY,
) {
    override fun isEnabledCondition(prefs: PrefMap) = IslandNativeAppSource.enabled(prefs, packageName)
    override fun installHook() = IslandNativeAppSource.install(lpparam, mPrefs)
}

internal class StatusBarHeightFeature(
    lpparam: PackageReadyParam,
    mPrefs: PrefMap
) : BasePackageReadyFeature(
    lpparam,
    mPrefs,
    StatusBarHeightFeatureId,
    "Status Bar Height",
    "system_statusbarheight",
    FeatureTarget.ANY,
) {
    companion object {
        /**
         * Resource replacement for `status_bar_height` only belongs in processes that
         * actually read those dimens. Window height itself is applied in system_server
         * via [StatusBarHeightInsetsFeature]. Installing the Resources/Theme trampoline
         * in every app is wasted work and extra crash surface.
         */
        internal val RESOURCE_PACKAGES = setOf(
            "android",
            "com.android.systemui",
            "com.miui.home",
        )

        @JvmStatic
        fun evaluateEnabled(prefs: PrefMap, packageName: String): Boolean {
            if (prefs.getBoolean(StatusBarContentGeometry.DUAL_ROWS_PREF)) {
                return packageName == "com.miui.home" || packageName == "com.mi.android.globallauncher"
            }
            return prefs.getInt("system_statusbarheight", 11) > 11 && packageName in RESOURCE_PACKAGES
        }
    }

    override fun isEnabledCondition(prefs: PrefMap) =
        Companion.evaluateEnabled(prefs, packageName)
    override fun installHook() = ModsSystem.StatusBarHeightHook(lpparam)
}

internal class AlarmCompatFeature(
    lpparam: PackageReadyParam,
    mPrefs: PrefMap
) : BasePackageReadyFeature(
    lpparam,
    mPrefs,
    AlarmCompatFeatureId,
    "Alarm Compat",
    "various_alarmcompat",
    FeatureTarget.ANY,
) {
    companion object {
        @JvmStatic
        fun evaluateEnabled(prefs: PrefMap, packageName: String): Boolean =
            prefs.getBoolean("various_alarmcompat") && prefs.getStringSet("various_alarmcompat_apps").contains(packageName)
    }

    override fun isEnabledCondition(prefs: PrefMap) = Companion.evaluateEnabled(prefs, packageName)
    override fun installHook() = Various.AlarmCompatHook()
}
