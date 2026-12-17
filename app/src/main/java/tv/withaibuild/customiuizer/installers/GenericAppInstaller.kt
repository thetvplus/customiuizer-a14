package tv.withaibuild.customiuizer.installers

import android.app.Application
import android.content.Context
import io.github.libxposed.api.XposedModuleInterface.PackageReadyParam
import tv.withaibuild.customiuizer.mods.utils.HookInstallation
import tv.withaibuild.customiuizer.mods.utils.HookInstallStateMachine
import tv.withaibuild.customiuizer.mods.utils.FeatureInstallRegistry
import tv.withaibuild.customiuizer.mods.utils.FeatureSpec
import tv.withaibuild.customiuizer.mods.utils.FeatureTarget
import tv.withaibuild.customiuizer.mods.utils.HookDiagnostics
import tv.withaibuild.customiuizer.mods.utils.HookerClassHelper.AfterHookCallback
import tv.withaibuild.customiuizer.mods.utils.HookerClassHelper.MethodHook
import tv.withaibuild.customiuizer.mods.utils.InstallPhase
import tv.withaibuild.customiuizer.mods.utils.ModuleHelper
import tv.withaibuild.customiuizer.mods.utils.feature.GenericAppFeatures
import tv.withaibuild.customiuizer.utils.PrefMap

/**
 * Installer for the shared [Application.attach] hook.
 *
 * This is the single place where launcher post-attach hooks, status-bar color,
 * overscroll suppression and media-player volume hooks are installed, once the
 * target application has a live context.
 */
object GenericAppInstaller {
    // Application.attach is a single boot-class method in each process, shared
    // by package ClassLoaders. FeatureInstallState still owns individual features.
    private val attachHook = HookInstallStateMachine()

    @JvmStatic
    @JvmOverloads
    fun installPostAttach(
        lpparam: PackageReadyParam,
        mPrefs: PrefMap,
        isLauncherPkg: Boolean,
        isStatusBarColor: Boolean,
        isNoOverscroll: Boolean,
        controlMedia: Boolean,
        pocoFolderIconBlur: Boolean = false,
        pocoRecentsDeck: Boolean = false,
        pocoCompatibility: Boolean = false,
    ) {
        attachHook.install {
            ModuleHelper.findAndHookMethodWithId(
                Application::class.java.name,
                Application::class.java.classLoader,
                "attach",
                HookInstallation.STABLE_ID_APPLICATION_ATTACH,
                Context::class.java,
                object : MethodHook() {
                    override fun after(callback: AfterHookCallback) {
                        val registry = FeatureInstallRegistry()
                        for (feature: FeatureSpec in GenericAppFeatures.selected(
                            lpparam,
                            mPrefs,
                            isLauncherPkg,
                            isStatusBarColor,
                            isNoOverscroll,
                            controlMedia,
                            pocoFolderIconBlur,
                            callback.getArg(0) as? Context,
                            pocoRecentsDeck,
                            pocoCompatibility,
                        )) {
                            registry.register(feature)
                        }

                        // installAll includes ANY features for a concrete target.
                        if (isLauncherPkg || pocoCompatibility) {
                            registry.installAll(FeatureTarget.LAUNCHER, InstallPhase.APPLICATION_ATTACHED, mPrefs)
                        } else {
                            registry.installAll(FeatureTarget.ANY, InstallPhase.APPLICATION_ATTACHED, mPrefs)
                        }

                        HookDiagnostics.printSummaryForStage("post-attach")
                    }
                }
            ) != null
        }
    }
}
