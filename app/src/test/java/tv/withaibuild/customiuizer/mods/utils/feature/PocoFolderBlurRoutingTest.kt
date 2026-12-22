package tv.withaibuild.customiuizer.mods.utils.feature

import io.github.libxposed.api.XposedModuleInterface.PackageReadyParam
import org.junit.Assert.*
import org.junit.Test
import tv.withaibuild.customiuizer.mods.utils.FeatureTarget
import tv.withaibuild.customiuizer.mods.utils.InstallPhase
import tv.withaibuild.customiuizer.mods.utils.ProcessRouter
import tv.withaibuild.customiuizer.mods.utils.ProcessScope
import tv.withaibuild.customiuizer.utils.PrefMap
import java.lang.reflect.Proxy

class PocoFolderBlurRoutingTest {
    private val poco = "com.mi.android.globallauncher"
    private val enabled = PrefMap().apply { put("launcher_folder_icon_blur", true) }

    @Test fun onlyTheOptedInPocoMainProcessCanRequestTheAttachHook() {
        assertTrue(GenericAppFeatures.shouldInstallPocoFolderIconBlur(enabled, poco, poco))
        for (process in listOf<String?>(null, "$poco:remote", "com.miui.home", "other")) {
            assertFalse(GenericAppFeatures.shouldInstallPocoFolderIconBlur(enabled, poco, process))
        }
        for (pkg in listOf("com.miui.home", "com.other.launcher")) {
            assertFalse(GenericAppFeatures.shouldInstallPocoFolderIconBlur(enabled, pkg, pkg))
        }
        assertFalse(GenericAppFeatures.shouldInstallPocoFolderIconBlur(PrefMap(), poco, poco))
        assertFalse(GenericAppFeatures.shouldInstallPocoFolderIconBlur(
            PrefMap().apply { put("launcher_folderblur_opacity", 80) }, poco, poco))
    }

    private fun packageParam(pkg: String) =
        Proxy.newProxyInstance(PackageReadyParam::class.java.classLoader,
            arrayOf(PackageReadyParam::class.java)) { _, method, _ ->
            when (method.name) {
                "getPackageName" -> pkg
                "getClassLoader" -> javaClass.classLoader
                else -> null
            }
        } as PackageReadyParam

    @Test fun pocoUsesOnlyTheFolderSpecAndKeepsTheGenericProcessRoute() {
        assertEquals(ProcessScope.GENERIC_APP, ProcessRouter.resolve(poco, poco))
        val param = packageParam(poco)
        assertTrue(GenericAppFeatures.selected(param, enabled, false, false, false, false).isEmpty())
        val specs = GenericAppFeatures.selected(param, enabled, false, false, false, false, true)
        val spec = specs.single()
        assertEquals(PocoFolderIconBlurFeatureId, spec.id)
        assertEquals(FeatureTarget.ANY, spec.target)
        assertEquals(InstallPhase.APPLICATION_ATTACHED, spec.phase)
        assertTrue(spec.isEnabled(enabled))
        assertFalse(spec.isEnabled(PrefMap()))
        assertFalse(LauncherPostAttachFeature.evaluateEnabled(enabled, poco))
    }
    @Test fun deckOptInIsIndependentAndCannotActivateTheWholeLauncherCatalog() {
        val prefs=PrefMap().apply { put("system_recents_ios18_deck",true) }
        assertTrue(GenericAppFeatures.shouldInstallPocoRecentsDeck(prefs,poco,poco))
        assertFalse(GenericAppFeatures.shouldInstallPocoRecentsDeck(enabled,poco,poco))
        assertFalse(GenericAppFeatures.shouldInstallPocoFolderIconBlur(prefs,poco,poco))
        for(process in listOf<String?>(null,"$poco:remote","com.miui.home"))
            assertFalse(GenericAppFeatures.shouldInstallPocoRecentsDeck(prefs,poco,process))
        for(pkg in listOf("com.miui.home","com.other.launcher"))
            assertFalse(GenericAppFeatures.shouldInstallPocoRecentsDeck(prefs,pkg,pkg))
        val param = packageParam(poco)
        val spec=GenericAppFeatures.selected(param,prefs,false,false,false,false,
            includePocoRecentsDeck=true).single()
        assertEquals(PocoRecentsDeckFeatureId,spec.id)
        assertEquals(InstallPhase.APPLICATION_ATTACHED,spec.phase)
        assertTrue(spec.isEnabled(prefs)); assertFalse(spec.isEnabled(PrefMap()))
        assertEquals(ProcessScope.GENERIC_APP,ProcessRouter.resolve(poco,poco))
        assertFalse(LauncherPostAttachFeature.evaluateEnabled(prefs,poco))
    }

    @Test fun onlyVerifiedCompatibilityFixesCanOptInThePocoMainProcess() {
        val prefs = PrefMap()
        assertFalse(GenericAppFeatures.shouldInstallPocoCompatibility(prefs, poco, poco))
        prefs.put("launcher_disable_log", true)
        assertFalse(GenericAppFeatures.shouldInstallPocoCompatibility(prefs, poco, poco))
        fun selected(pkg: String) = GenericAppFeatures.selected(packageParam(pkg), prefs, false, false,
            false, false, includePocoCompatibility = true)
        for (key in listOf("launcher_fixlaunch", "launcher_fixanim", "system_recents_disable_wallpaperscale",
            "launcher_disable_wallpaperscale", "system_fw_splitscreen")) {
            prefs.put(key, true)
            assertTrue(GenericAppFeatures.shouldInstallPocoCompatibility(prefs, poco, poco))
            assertFalse(GenericAppFeatures.shouldInstallPocoCompatibility(prefs, poco, "$poco:remote"))
            assertFalse(GenericAppFeatures.shouldInstallPocoCompatibility(prefs, "other", "other"))
            assertTrue(selected("other").isEmpty())
            val specs = selected(poco)
            val expected = if (key == "launcher_disable_wallpaperscale") "system_recents_disable_wallpaperscale" else key
            assertEquals(expected, specs.single { it.isEnabled(prefs) }.preferenceKey)
            assertTrue(specs.all { it.target == FeatureTarget.LAUNCHER && it.phase == InstallPhase.APPLICATION_ATTACHED })
            prefs.put(key, false)
            assertTrue(specs.none { it.isEnabled(prefs) })
        }
    }
}
