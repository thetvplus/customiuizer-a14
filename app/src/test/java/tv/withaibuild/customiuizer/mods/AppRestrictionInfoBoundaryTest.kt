package tv.withaibuild.customiuizer.mods

import android.app.Activity
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.util.ArrayMap
import tv.withaibuild.customiuizer.utils.PrefMap
import tv.withaibuild.customiuizer.mods.utils.FeatureInstallResult
import io.github.libxposed.api.XposedInterface
import java.lang.reflect.Executable
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Robolectric
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class AppRestrictionInfoBoundaryTest {
    class VendorInfo : ApplicationInfo()
    @Test fun incompletePackageWithApplicationInfoIsRejected() {
        val info = PackageInfo().apply { applicationInfo = ApplicationInfo().apply { uid = 10001 } }
        assertNull(Various.resolveAppStateTarget(info, 0))
    }
    @Test fun targetValidationUsesTheActualActivityContextUser() {
        val controller = Robolectric.buildActivity(Activity::class.java).setup()
        try {
            val info = PackageInfo().apply {
                packageName = "target.app"
                applicationInfo = ApplicationInfo().apply { packageName = "target.app"; uid = 10001 }
            }
            assertEquals(Various.AppStateTarget("target.app", 10001), Various.appStateTarget(controller.get(), info))
            info.applicationInfo!!.uid = 1010001
            assertNull(Various.appStateTarget(controller.get(), info))
        } finally { controller.pause().stop().destroy() }
    }
    @Test fun appStateTargetsRequireMatchingPackageUidAndTheActualContextUser() {
        fun info(uid: Int) = PackageInfo().apply {
            packageName = "target.app"
            applicationInfo = ApplicationInfo().apply { packageName = "target.app"; this.uid = uid }
        }
        assertEquals(Various.AppStateTarget("target.app", 10001), Various.resolveAppStateTarget(info(10001), 0))
        assertEquals(Various.AppStateTarget("target.app", 1010001), Various.resolveAppStateTarget(info(1010001), 10))
        assertNull(Various.resolveAppStateTarget(info(1010001), 0))
        assertNull(Various.resolveAppStateTarget(info(10001), 10))
        assertNull(Various.resolveAppStateTarget(info(-1), 0))
        assertNull(Various.resolveAppStateTarget(info(10001), -1))
        assertNull(Various.resolveAppStateTarget(info(10001).apply { applicationInfo!!.packageName = "other.app" }, 0))
        assertNull(Various.resolveAppStateTarget(PackageInfo(), 0))
    }
    class Details(var info: ApplicationInfo?) {
        fun initView() = Unit
    }
    class AppInfo(@JvmField val uid: Int, @JvmField var isSystemApp: Boolean) {
        constructor(other: AppInfo) : this(other.uid, other.isSystemApp)
    }
    class Network(@JvmField var mAppInfo: AppInfo) {
        fun initFirewallData() = Unit
    }
    class Firewall {
        fun setSystemAppWifiRuleAllow(rules: ArrayMap<String, Int>) = Unit
        fun setSystemAppWifiRuleAllow() = Unit
    }
    companion object {
        @JvmStatic fun isGroupUid(uid: Int) = true
        @JvmStatic fun isPreSetApp(name: String) = true
        @JvmStatic fun pkgHasIcon(context: Context, name: String) = false
    }

    private val prefs = PrefMap().apply { put("various_restrictapp", true) }
    private val details = AppRestrictionHooks.detailsPage(Details::class.java, prefs).second

    @Test fun restrictionUiReceivesACopyWithoutChangingSharedPackageMetadata() {
        val original = ApplicationInfo().apply {
            packageName = "system.app"; uid = 10001
            flags = ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_DEBUGGABLE
        }
        val page = Details(original)
        val chain = Chain(page) {
            val local = page.info!!
            assertNotSame(original, local)
            assertEquals(ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_DEBUGGABLE, original.flags)
            assertEquals(ApplicationInfo.FLAG_DEBUGGABLE, local.flags)
            assertEquals(original.packageName, local.packageName)
            assertEquals(original.uid, local.uid)
        }
        details.intercept(chain)
        assertSame(original, page.info)
        assertEquals(1, chain.nativeCalls)
    }

    @Test fun otherUsersUnknownSubclassesAndDisabledOptionKeepNativeInfo() {
        fun unchanged(info: ApplicationInfo?) {
            val page = Details(info)
            val chain = Chain(page) { assertSame(info, page.info) }
            details.intercept(chain)
            assertEquals(1, chain.nativeCalls)
            assertSame(info, page.info)
        }
        unchanged(null)
        unchanged(ApplicationInfo())
        unchanged(VendorInfo().apply { flags = ApplicationInfo.FLAG_SYSTEM })
        for (id in listOf(-1, 1010001, 99910042)) {
            unchanged(ApplicationInfo().apply { uid = id; flags = ApplicationInfo.FLAG_SYSTEM })
        }
        prefs.put("various_restrictapp", false)
        unchanged(ApplicationInfo().apply { uid = 10001; flags = ApplicationInfo.FLAG_SYSTEM })
    }

    @Test fun nativeFailureRestoresTheFieldButAHostReplacementWins() {
        val original = ApplicationInfo().apply { flags = ApplicationInfo.FLAG_SYSTEM }
        val page = Details(original)
        val error = IllegalStateException("native init")
        val chain = Chain(page) { assertNotSame(original, page.info); throw error }
        assertSame(error, assertThrows(IllegalStateException::class.java) { details.intercept(chain) })
        assertEquals(1, chain.nativeCalls)
        assertSame(original, page.info)
        assertEquals(ApplicationInfo.FLAG_SYSTEM, original.flags)
        val next = ApplicationInfo()
        details.intercept(Chain(page) { page.info = next })
        assertSame(next, page.info)
    }

    @Test fun networkOnlySeesALocalCopyDuringFirewallSetup() {
        val shared = AppInfo(10001, true)
        val page = Network(shared)
        val hook = AppRestrictionHooks.networkPage(Network::class.java, prefs).second
        hook.intercept(Chain(page) {
            assertNotSame(shared, page.mAppInfo)
            assertFalse(page.mAppInfo.isSystemApp)
            assertTrue(shared.isSystemApp)
            assertEquals(shared.uid, page.mAppInfo.uid)
        })
        assertSame(shared, page.mAppInfo)
        prefs.put("various_restrictapp", false)
        hook.intercept(Chain(page) { assertSame(shared, page.mAppInfo) })
    }

    @Test fun disablingHandsWifiAndPowerDecisionsBackToTheHost() {
        val (reset, wifi) = AppRestrictionHooks.firewallRule(Firewall::class.java, prefs)
        assertEquals(listOf(ArrayMap::class.java), reset.parameterTypes.toList())
        val provider = AppRestrictionHooks.powerRules(javaClass, javaClass, false, prefs)
        val ui = AppRestrictionHooks.powerRules(javaClass, javaClass, true, prefs)
        assertEquals(listOf("isGroupUid", "pkgHasIcon"), provider.map { it.first.name })
        assertEquals(listOf("isPreSetApp", "pkgHasIcon"), ui.map { it.first.name })
        assertEquals(FeatureInstallResult.SKIPPED,
            AppRestrictionHooks.installPowerKeeper(javaClass.classLoader!!, prefs, "com.miui.powerkeeper:other"))
        val power = provider + ui
        val chain = Chain(Firewall()) { "original" }
        assertNull(wifi.intercept(chain))
        assertEquals(mapOf("isGroupUid" to false, "isPreSetApp" to false, "pkgHasIcon" to true),
            power.associate { (method, hook) -> method.name to hook.intercept(chain) })
        assertEquals(0, chain.nativeCalls)
        prefs.put("various_restrictapp", false)
        for (hook in power.map { it.second } + wifi) assertEquals("original", hook.intercept(chain))
        assertEquals(5, chain.nativeCalls)
    }

    class IdlePolicy {
        fun add(ids: Array<Int>) = Unit
        fun remove(ids: Array<Int>) = Unit
        fun add(uid: Int) = Unit
        fun remove(pkg: String) = Unit
        fun dealSleepModeWhiteList(apps: List<String>, add: Boolean) = Unit
        fun dealSleepModeWhiteList(apps: List<String>) = Unit
        fun removeWhiteListAppsIfEnterForceIdle() = Unit
        fun restoreWhiteListAppsIfQuitForceIdle() = Unit
    }

    class AmbiguousIdlePolicy {
        fun add(ids: Array<Int>) = Unit
        fun remove(ids: Array<Int>) = Unit
        fun unrelated(ids: Array<Int>) = Unit
    }

    @Test fun batteryOptimizationPreservesBothDirectionsWithoutBlockingExitOrSingleAppChanges() {
        val type = IdlePolicy::class.java
        val hooks = BatteryOptimizationHooks.prepare(type, type, type, prefs)
        assertEquals(setOf(
            type.getDeclaredMethod("add", Array<Int>::class.java),
            type.getDeclaredMethod("remove", Array<Int>::class.java),
            type.getDeclaredMethod("dealSleepModeWhiteList", List::class.java, Boolean::class.javaPrimitiveType),
            type.getDeclaredMethod("removeWhiteListAppsIfEnterForceIdle"),
        ), hooks.map { it.first }.toSet())
        val chain = Chain(IdlePolicy()) { null }
        // The independent "restrict system apps" option is already on.
        for ((_, hook) in hooks) hook.intercept(chain)
        assertEquals(4, chain.nativeCalls)
        prefs.put("various_persist_batteryoptimization", true)
        for ((_, hook) in hooks) hook.intercept(chain)
        assertEquals(4, chain.nativeCalls)
        prefs.remove("various_persist_batteryoptimization")
        for ((_, hook) in hooks) hook.intercept(chain)
        assertEquals(8, chain.nativeCalls)
    }

    @Test fun batteryOptimizationRejectsAmbiguousBatchesAndSkipsTheSettingsProcess() {
        val type = IdlePolicy::class.java
        prefs.put("various_persist_batteryoptimization", true)
        assertThrows(IllegalStateException::class.java) {
            BatteryOptimizationHooks.prepare(AmbiguousIdlePolicy::class.java, type, type, prefs)
        }
        assertEquals(FeatureInstallResult.SKIPPED,
            BatteryOptimizationHooks.install(javaClass.classLoader!!, prefs, "com.miui.powerkeeper:ui"))
    }

    private class Chain(private val page: Any, private val action: () -> Any?) : XposedInterface.Chain {
        var nativeCalls = 0
        override fun getExecutable(): Executable = error("unused")
        override fun getThisObject(): Any = page
        override fun getArgs(): List<Any?> = error("must not copy arguments")
        override fun getArg(index: Int): Any? = error("must not read arguments")
        override fun proceed(): Any? { nativeCalls++; return action() }
        override fun proceed(args: Array<Any?>): Any? = error("unused")
        override fun proceedWith(receiver: Any): Any? = error("unused")
        override fun proceedWith(receiver: Any, args: Array<Any>): Any? = error("unused")
    }
}
