package tv.withaibuild.customiuizer.mods.utils.feature

import io.github.libxposed.api.XposedModuleInterface
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import tv.withaibuild.customiuizer.MainModule
import tv.withaibuild.customiuizer.mods.LauncherCompatibility
import tv.withaibuild.customiuizer.mods.utils.FeatureTarget
import tv.withaibuild.customiuizer.mods.utils.InstallPhase
import tv.withaibuild.customiuizer.utils.PrefMap
import java.io.File
import java.lang.reflect.Proxy

class RemainingFeaturesWiringTest {
    @Test fun deckInstallationRequiresItsMasterSwitchInBothLauncherRoutes() {
        val prefs=PrefMap().apply {
            put("system_recents_ios18_deck_motion",true)
            put("system_recents_ios18_deck_size_auto",false)
            put("system_recents_ios18_deck_size",72)
        }
        val spec=LauncherPostAttachFeatures.all(fakePackageReadyParam(),prefs).single { it.id==LauncherIosRecentsDeckFeatureId }
        assertEquals(InstallPhase.APPLICATION_ATTACHED,spec.phase)
        assertEquals(FeatureTarget.LAUNCHER,spec.target)
        for(enabled in listOf(false,true,false)) {
            prefs.put("system_recents_ios18_deck",enabled)
            assertEquals(enabled,spec.isEnabled(prefs))
            assertEquals(enabled,GenericAppFeatures.shouldInstallPocoRecentsDeck(prefs,
                "com.mi.android.globallauncher","com.mi.android.globallauncher"))
        }
    }


    @Test fun folderIconBlurIsAnIndependentOptInForTheSharedLauncherTarget() {
        val off = PrefMap()
        val spec = LauncherPostAttachFeatures.all(fakePackageReadyParam(), off).single { it.id == LauncherFolderIconBlurFeatureId }
        assertFalse(spec.isEnabled(off))
        assertFalse(spec.isEnabled(PrefMap().apply { put("launcher_folderblur_opacity", 80) }))
        assertTrue(spec.isEnabled(PrefMap().apply { put("launcher_folder_icon_blur", true) }))
        assertEquals("launcher_folder_icon_blur", spec.preferenceKey)
        assertEquals(FeatureTarget.LAUNCHER, spec.target)
        assertEquals(InstallPhase.APPLICATION_ATTACHED, spec.phase)
    }

    @Test
    fun guardProviderRetainsChinaPathButRejectsInternationalStalePreference() {
        val prefs = PrefMap().apply {
            put("pref_key_various_disable_defraud_apps_detect", true)
        }
        assertTrue(GuardProviderDisableDefraudAppsFeature.evaluateEnabled(prefs, false))
        assertFalse(GuardProviderDisableDefraudAppsFeature.evaluateEnabled(prefs, true))
        assertFalse(GuardProviderDisableDefraudAppsFeature.evaluateEnabled(PrefMap(), false))
    }

    @Test
    fun installersNoLongerContainDirectPreferenceChecks() {
        val installers = listOf(
            "app/src/main/java/tv/withaibuild/customiuizer/installers/LauncherInstaller.java",
            "app/src/main/java/tv/withaibuild/customiuizer/installers/InputMethodInstaller.java",
            "app/src/main/java/tv/withaibuild/customiuizer/installers/SettingsInstaller.java",
            "app/src/main/java/tv/withaibuild/customiuizer/installers/SecurityCenterInstaller.java",
            "app/src/main/java/tv/withaibuild/customiuizer/installers/PhoneInstaller.java",
            "app/src/main/java/tv/withaibuild/customiuizer/installers/PowerKeeperInstaller.java",
            "app/src/main/java/tv/withaibuild/customiuizer/installers/GuardProviderInstaller.java",
            "app/src/main/java/tv/withaibuild/customiuizer/installers/PackageInstallerRouter.java",
            "app/src/main/java/tv/withaibuild/customiuizer/installers/MediaInstaller.java",
            "app/src/main/java/tv/withaibuild/customiuizer/installers/AndroidPackageInstaller.java",
            "app/src/main/java/tv/withaibuild/customiuizer/installers/GenericAppInstaller.java",
        )
        for (path in installers) {
            val src = source(path)
            assertFalse("$path should not directly read mPrefs in install/handleLoadLauncher", src.contains("mPrefs.get"))
        }
    }

    @Test
    fun remainingFeatureIdsAreUnique() {
        val all = LauncherPackageReadyFeatures.all(fakePackageReadyParam(), PrefMap()) +
            LauncherPostAttachFeatures.all(fakePackageReadyParam(), PrefMap()) +
            InputMethodFeatures.all(fakePackageReadyParam(), PrefMap()) +
            SettingsFeatures.all(fakePackageReadyParam(), PrefMap()) +
            SecurityCenterFeatures.all(fakePackageReadyParam(), PrefMap()) +
            PhoneFeatures.all(fakePackageReadyParam(), PrefMap()) +
            PowerKeeperFeatures.all(fakePackageReadyParam(), PrefMap()) +
            GuardProviderFeatures.all(fakePackageReadyParam(), PrefMap()) +
            PackageInstallerFeatures.all(fakePackageReadyParam(), PrefMap()) +
            MediaFeatures.all(fakePackageReadyParam(), PrefMap()) +
            AndroidPackageFeatures.all(fakePackageReadyParam(), PrefMap()) +
            GenericAppFeatures.all(fakePackageReadyParam(), PrefMap())
        val ids = all.map { it.id }
        assertEquals("All remaining features should have unique FeatureIds", ids.size, ids.toSet().size)
    }

    @Test
    fun nativeClearDataIsOptInAndIndependentOfExtraAppInfo() {
        val prefs = PrefMap().apply { put("various_appdetails", true) }
        val spec = SecurityCenterFeatures.all(fakePackageReadyParam("com.miui.securitycenter"), prefs)
            .single { it.id == SecurityCenterNativeClearDataFeatureId }
        assertEquals("various_native_clear_data", spec.preferenceKey)
        assertFalse(spec.isEnabled(prefs))
        prefs.put("various_native_clear_data", true)
        assertTrue(spec.isEnabled(prefs))
        val feature = spec.create()
        assertTrue(feature.isEnabled(prefs))
        prefs.put("various_native_clear_data", false)
        assertFalse(feature.isEnabled(prefs))
    }

    @Test
    fun missingGuardHandlingIsOptInAndIndependentOfOtherSecurityCenterFeatures() {
        val prefs = PrefMap().apply { put("various_appdetails", true) }
        val spec = SecurityCenterFeatures.all(fakePackageReadyParam("com.miui.securitycenter"), prefs)
            .single { it.preferenceKey == "various_adb_install_guard" }
        assertFalse(spec.isEnabled(prefs))
        prefs.put("various_adb_install_guard", true)
        assertTrue(spec.isEnabled(prefs))
        val feature = spec.create()
        assertTrue(feature.isEnabled(prefs))
        prefs.put("various_adb_install_guard", false)
        assertFalse(feature.isEnabled(prefs))
    }

    @Test
    fun wallpaperDimmingIsIndependentAndLimitedToTheWallpaperHost() {
        val prefs = PrefMap()
        fun spec(pkg: String) = MediaFeatures.all(fakePackageReadyParam(pkg), prefs)
            .single { it.id == MediaWallpaperDimmingFeatureId }
        val wallpaper = spec("com.miui.miwallpaper")
        assertFalse(wallpaper.isEnabled(prefs))
        prefs.put("launcher_disable_wallpaperscale", true)
        assertFalse(wallpaper.isEnabled(prefs))
        prefs.put("launcher_disable_wallpaper_dimming", true)
        assertTrue(wallpaper.isEnabled(prefs))
        assertTrue(wallpaper.create().isEnabled(prefs))
        for (pkg in listOf("com.miui.home", "com.android.systemui", "com.miui.gallery", "com.miui.screenshot")) {
            assertFalse(spec(pkg).isEnabled(prefs))
        }
    }

    @Test
    fun launcherCompatibilityHonorsDefaultsIndividualChangesAndBulkDisable() {
        val prefs = MainModule.mPrefs
        val saved = prefs.getAll()
        val feature = LauncherPackageReadyFeatures.all(fakePackageReadyParam(), prefs)
            .single { it.id == LauncherDisableLogFeatureId }
        try {
            prefs.replaceSnapshot(mapOf("launcher_fixanim" to true, "launcher_fixlaunch" to true))
            LauncherCompatibility.onChange(null)
            assertTrue(feature.isEnabled(prefs) && LauncherCompatibility.disableLog)
            assertTrue(LauncherCompatibility.fixAnim && LauncherCompatibility.fixLaunch)
            prefs.put("launcher_fixanim", false)
            LauncherCompatibility.onChange("launcher_fixanim")
            assertFalse(LauncherCompatibility.fixAnim)
            assertTrue(LauncherCompatibility.fixLaunch)

            prefs.replaceSnapshot(mapOf("launcher_disable_log" to false))
            LauncherCompatibility.onChange(null)
            assertFalse(feature.isEnabled(prefs))
            assertFalse(LauncherCompatibility.disableLog || LauncherCompatibility.fixAnim || LauncherCompatibility.fixLaunch)
        } finally {
            prefs.replaceSnapshot(saved)
            LauncherCompatibility.onChange(null)
        }
    }

    @Test
    fun retiredLauncherZoomFeatureIsAbsentWhileOtherAnimationFeaturesRemain() {
        val legacyPrefs = PrefMap().apply { put("launcher_nozoomanim", true) }
        val features = LauncherPostAttachFeatures.all(fakePackageReadyParam(), legacyPrefs)
        assertTrue(features.none { it.preferenceKey == "launcher_nozoomanim" })
        assertFalse(features.single { it.id == LauncherFixAnimFeatureId }.isEnabled(legacyPrefs))
        assertTrue(features.single { it.id == LauncherFixAnimFeatureId }.isEnabled(PrefMap().apply {
            put("launcher_fixanim", true)
        }))
        assertTrue(features.single { it.id == LauncherNoUnlockAnimationFeatureId }.isEnabled(PrefMap().apply {
            put("launcher_nounlockanim", true)
        }))
        assertTrue(features.single { it.id == LauncherUseOldLaunchAnimationFeatureId }.isEnabled(PrefMap().apply {
            put("launcher_oldlaunchanim", true)
        }))
    }

    @Test
    fun mainModuleStillRoutesToInstallers() {
        val main = source("app/src/main/java/tv/withaibuild/customiuizer/MainModule.java")
        assertTrue("MainModule must call InputMethodInstaller.install", main.contains("InputMethodInstaller.install(lpparam, mPrefs);"))
        assertTrue("MainModule must call AndroidPackageInstaller.install", main.contains("AndroidPackageInstaller.install(lpparam, mPrefs);"))
        assertTrue("MainModule must call MediaInstaller.install", main.contains("MediaInstaller.install(lpparam, mPrefs);"))
        assertTrue("MainModule must call LauncherInstaller.install", main.contains("LauncherInstaller.install(lpparam, mPrefs);"))
        assertTrue("MainModule must call PackageInstallerRouter.install", main.contains("PackageInstallerRouter.install(lpparam, mPrefs);"))
        assertTrue("MainModule must call SecurityCenterInstaller.install", main.contains("SecurityCenterInstaller.install(lpparam, mPrefs);"))
        assertTrue("MainModule must call SettingsInstaller.install", main.contains("SettingsInstaller.install(lpparam, mPrefs);"))
        assertTrue("MainModule must call PhoneInstaller.install", main.contains("PhoneInstaller.install(lpparam, mPrefs);"))
        assertTrue("MainModule must call PowerKeeperInstaller.install", main.contains("PowerKeeperInstaller.install(lpparam, mPrefs);"))
        assertTrue("MainModule must call GuardProviderInstaller.install", main.contains("GuardProviderInstaller.install(lpparam, mPrefs);"))
        assertTrue("MainModule must delegate post-attach hooks to GenericAppInstaller", main.contains("GenericAppInstaller.installPostAttach(lpparam, mPrefs"))
        assertTrue("MainModule must call onPackageReady diagnostic summary", main.contains("HookDiagnostics.printSummaryForStage(\"onPackageReady\");"))
    }

    @Test
    fun genericAppInstallerCreatesOnlyRoutedSpecsInsideAttachCallback() {
        val installer = source("app/src/main/java/tv/withaibuild/customiuizer/installers/GenericAppInstaller.java")
        val callback = installer.indexOf("after(")
        val registry = installer.indexOf("FeatureInstallRegistry()")
        assertTrue("generic registry must be short-lived inside Application.attach", callback >= 0 && registry > callback)
        assertTrue("generic installer must construct only routed specs", installer.contains("GenericAppFeatures.selected("))

        val param = fakePackageReadyParam()
        val prefs = PrefMap()
        assertTrue(GenericAppFeatures.selected(param, prefs, false, false, false, false).isEmpty())

        val statusBar = GenericAppFeatures.selected(param, prefs, false, true, false, false)
        assertEquals(1, statusBar.size)
        assertEquals("system_statusbarcolor", statusBar.single().preferenceKey)

        val noOverscroll = GenericAppFeatures.selected(param, prefs, false, false, true, false)
        assertEquals(1, noOverscroll.size)
        assertEquals("system_nooverscroll", noOverscroll.single().preferenceKey)

        val media = GenericAppFeatures.selected(param, prefs, false, false, false, true)
        assertEquals(1, media.size)
        assertEquals("controls_volumemedia_up", media.single().preferenceKey)
    }

    @Test
    fun representativeFeaturesHaveCorrectTargetPhaseAndKey() {
        val launcherReady = LauncherPackageReadyFeatures.all(fakePackageReadyParam(), PrefMap()).first()
        assertEquals(FeatureTarget.LAUNCHER, launcherReady.target)
        assertEquals(InstallPhase.PACKAGE_READY, launcherReady.phase)

        val launcherAttach = LauncherPostAttachFeatures.all(fakePackageReadyParam(), PrefMap()).first()
        assertEquals(FeatureTarget.LAUNCHER, launcherAttach.target)
        assertEquals(InstallPhase.APPLICATION_ATTACHED, launcherAttach.phase)

        val input = InputMethodFeatures.all(fakePackageReadyParam(), PrefMap()).first()
        assertEquals(FeatureTarget.ANY, input.target)
        assertEquals(InstallPhase.PACKAGE_READY, input.phase)

        val settings = SettingsFeatures.all(fakePackageReadyParam(), PrefMap()).first { it.preferenceKey == "miuizer_settingsiconpos" }
        assertEquals(FeatureTarget.SYSTEM_PACKAGE, settings.target)
        assertEquals(InstallPhase.PACKAGE_READY, settings.phase)
        assertEquals("miuizer_settingsiconpos", settings.preferenceKey)

        val security = SecurityCenterFeatures.all(fakePackageReadyParam(), PrefMap()).first { it.preferenceKey == "various_appdetails" }
        assertEquals(FeatureTarget.SYSTEM_PACKAGE, security.target)
        assertEquals(InstallPhase.PACKAGE_READY, security.phase)

        val phone = PhoneFeatures.all(fakePackageReadyParam(), PrefMap()).first()
        assertEquals(FeatureTarget.SYSTEM_PACKAGE, phone.target)
        assertEquals(InstallPhase.PACKAGE_READY, phone.phase)

        val power = PowerKeeperFeatures.all(fakePackageReadyParam(), PrefMap()).first()
        assertEquals(FeatureTarget.SYSTEM_PACKAGE, power.target)
        assertEquals(InstallPhase.PACKAGE_READY, power.phase)

        val guard = GuardProviderFeatures.all(fakePackageReadyParam(), PrefMap()).first()
        assertEquals(FeatureTarget.SYSTEM_PACKAGE, guard.target)
        assertEquals(InstallPhase.PACKAGE_READY, guard.phase)

        val pkgInstaller = PackageInstallerFeatures.all(fakePackageReadyParam(), PrefMap()).first()
        assertEquals(FeatureTarget.SYSTEM_PACKAGE, pkgInstaller.target)
        assertEquals(InstallPhase.PACKAGE_READY, pkgInstaller.phase)

        val media = MediaFeatures.all(fakePackageReadyParam(), PrefMap()).first()
        assertEquals(FeatureTarget.SYSTEM_PACKAGE, media.target)
        assertEquals(InstallPhase.PACKAGE_READY, media.phase)

        val android = AndroidPackageFeatures.all(fakePackageReadyParam(), PrefMap()).first()
        assertEquals(FeatureTarget.SYSTEM_PACKAGE, android.target)
        assertEquals(InstallPhase.PACKAGE_READY, android.phase)

        val generic = GenericAppFeatures.all(fakePackageReadyParam(), PrefMap()).first { it.preferenceKey == "system_statusbarcolor" }
        assertEquals(FeatureTarget.ANY, generic.target)
        assertEquals(InstallPhase.APPLICATION_ATTACHED, generic.phase)
        assertEquals("system_statusbarcolor", generic.preferenceKey)
    }

    @Test fun securityCoreGetsOnlyTheTwoMenuRules() {
        val specs = AndroidPackageFeatures.all(fakePackageReadyParam("com.miui.securitycore"), PrefMap())
        assertEquals(listOf("system_cleanshare", "system_cleanopenwith"), specs.map { it.preferenceKey })
    }

    private fun fakePackageReadyParam(pkg: String = "com.example.test"): XposedModuleInterface.PackageReadyParam {
        return Proxy.newProxyInstance(
            XposedModuleInterface.PackageReadyParam::class.java.classLoader,
            arrayOf(XposedModuleInterface.PackageReadyParam::class.java)
        ) { _, method, _ ->
            when (method.name) {
                "getPackageName" -> pkg
                "getClassLoader" -> ClassLoader.getSystemClassLoader()
                "toString" -> "FakePackageReadyParam"
                "equals" -> false
                "hashCode" -> 0
                else -> null
            }
        } as XposedModuleInterface.PackageReadyParam
    }

    private fun source(relativePath: String): String {
        var directory = File(System.getProperty("user.dir").orEmpty()).absoluteFile
        val candidates = when {
            relativePath.endsWith(".java") -> {
                listOf(
                    relativePath.replace(".java", ".kt"),
                    relativePath
                )
            }
            relativePath.endsWith(".kt") -> {
                listOf(
                    relativePath,
                    relativePath.replace(".kt", ".java")
                )
            }
            else -> listOf(relativePath)
        }
        while (true) {
            for (path in candidates) {
                val candidate = File(directory, path)
                if (candidate.isFile) return candidate.readText()
            }
            directory = directory.parentFile
                ?: error("Repository root not found while locating $relativePath")
        }
    }
}
