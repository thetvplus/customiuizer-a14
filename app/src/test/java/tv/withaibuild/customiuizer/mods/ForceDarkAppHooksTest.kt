package tv.withaibuild.customiuizer.mods

import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.os.Process
import io.github.libxposed.api.XposedInterface
import java.lang.ref.SoftReference
import java.lang.reflect.Executable
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowBinder
import tv.withaibuild.customiuizer.MainModule

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class ForceDarkAppHooksTest {
    class Rule(val visible: Boolean = false, val pinned: Int = 0) {
        fun isShowInSettings() = visible
        fun getOverrideEnableValue() = pinned
    }
    class Row(val pkgName: String, val enabled: Boolean)
    class Data {
        var createTime = 0L
        var darkModeAppDetailInfoList: List<Row> = emptyList()
    }
    class Security {
        val enabled = mutableSetOf<Pair<String, Int>>()
        fun getAppDarkModeForUser(pkg: String, user: Int) = pkg to user in enabled
    }
    class Manager {
        @JvmField val mPackageManager = RuntimeEnvironment.getApplication().packageManager
        @JvmField val mSecurityManagerService = Security()
        @JvmField val mForceDarkAppSettings = HashMap<String, Rule>()
        val installed = arrayListOf<PackageInfo>()
        @JvmField val mAppListCacheRef = SoftReference(installed)
        val native = Data().apply { createTime = 87L }
        var failure: Throwable? = null
        fun getDarkModeAppList(time: Long, user: Int): Data? =
            if (time > 0 && time == native.createTime) null else native
        fun setAppDarkModeEnable(pkg: String, enabled: Boolean, user: Int) = Unit
        fun getAppDarkModeEnable(pkg: String, user: Int) = false
        private fun getAppInfo(rule: Rule, app: ApplicationInfo, user: Int): Row {
            failure?.let { throw it }
            check(!rule.visible)
            return Row(app.packageName, mSecurityManagerService.getAppDarkModeForUser(app.packageName, user))
        }
    }

    private val saved = MainModule.mPrefs.getAll()
    private val owner = Manager()
    private val hooks = ForceDarkAppHooks.Hooks(Manager::class.java, Data::class.java, Row::class.java, Rule::class.java)
    private val key = "system_force_darken_allapps"
    private fun enabled(on: Boolean) {
        MainModule.mPrefs.put(key, on)
        SystemDisplayHooks.refreshDisplaySnapshot()
    }

    @Before fun setUp() {
        ShadowBinder.setCallingPid(Process.myPid() + 1)
        ShadowBinder.setCallingUid(Process.SYSTEM_UID)
        enabled(true)
        assertEquals(3, hooks.entries(Manager::class.java, Data::class.java).size)
    }

    @After fun tearDown() {
        ShadowBinder.reset()
        MainModule.mPrefs.replaceSnapshot(saved)
        SystemDisplayHooks.refreshDisplaySnapshot()
    }

    private fun pkg(name: String, id: Int = 10_042, flags: Int = 0) = PackageInfo().apply {
        packageName = name
        applicationInfo = ApplicationInfo().apply {
            packageName = name
            uid = id
            this.flags = flags
        }
    }

    private fun query(time: Long = 0L, user: Int = 0): Data? {
        val chain = Call(listOf(time, user)) { owner.getDarkModeAppList(it[0] as Long, it[1] as Int) }
        val result = hooks.listHook.intercept(chain)
        assertEquals(1, chain.calls)
        return result as Data?
    }

    @Test fun settingsSeesOnlyMissingUserAppsAndNoNativeOrRegionalStateIsChanged() {
        val original = Row("stock", true)
        owner.native.darkModeAppDetailInfoList = listOf(original)
        owner.installed.addAll(listOf(
            pkg("stock"), pkg("hidden"), pkg("extra"), pkg("hidden"),
            pkg("system", flags = ApplicationInfo.FLAG_SYSTEM),
            pkg("updated", flags = ApplicationInfo.FLAG_UPDATED_SYSTEM_APP),
            pkg("service", id = 1000), pkg("profile", id = 110_042)
        ))
        val hidden = Rule(pinned = 2)
        owner.mForceDarkAppSettings["hidden"] = hidden
        owner.mSecurityManagerService.enabled.add("hidden" to 0)
        val extended = query(87L)!!
        val rows = extended.darkModeAppDetailInfoList
        assertEquals(listOf("stock", "hidden", "extra"), rows.map { it.pkgName })
        assertSame(original, rows.first())
        assertTrue(rows[1].enabled)
        assertFalse(rows[2].enabled)
        assertFalse(hidden.visible)
        assertEquals(listOf(original), owner.native.darkModeAppDetailInfoList)
        assertEquals(87L, owner.native.createTime)
        assertTrue(extended.createTime < 0)
        assertNull(query(extended.createTime))
        enabled(false)
        assertSame(owner.native, query(extended.createTime))
        assertNull(query(87L))
    }

    @Test fun noAdditionsKeepTheOriginalReplyAndAllowAnUnchangedCacheHit() {
        owner.installed.add(pkg("stock"))
        owner.native.darkModeAppDetailInfoList = listOf(Row("stock", false))
        assertSame(owner.native, query())
        assertNull(query(owner.native.createTime))
    }

    @Test fun savedChoiceRefreshesTheSettingsCacheEvenWhenTheRowIsNotInTheNativeList() {
        owner.installed.add(pkg("hidden"))
        val extended = query()!!
        assertFalse(extended.darkModeAppDetailInfoList.single().enabled)
        val write = Call(emptyList()) { owner.mSecurityManagerService.enabled.add("hidden" to 0); null }
        hooks.writeHook.intercept(write)
        assertEquals(1, write.calls)
        assertTrue(query(extended.createTime)!!.darkModeAppDetailInfoList.single().enabled)
    }

    @Test fun aChoiceWrittenDuringListCreationInvalidatesTheInFlightReply() {
        owner.installed.add(pkg("extra"))
        val pending = Call(listOf<Any?>(0L, 0)) {
            hooks.writeHook.intercept(Call(emptyList()) { null })
            owner.native
        }
        val reply = hooks.listHook.intercept(pending) as Data
        assertEquals("extra", reply.darkModeAppDetailInfoList.single().pkgName)
        assertNotNull(query(reply.createTime))
        assertEquals(1, pending.calls)
    }

    @Test fun internalTrackingForeignCallersOtherUsersAndMissingPackageCacheStayNative() {
        owner.installed.add(pkg("extra"))
        assertSame(owner.native, query(user = 1))
        ShadowBinder.setCallingUid(10_042)
        assertSame(owner.native, query())
        ShadowBinder.setCallingUid(Process.SYSTEM_UID)
        ShadowBinder.setCallingPid(Process.myPid())
        assertSame(owner.native, query())
        ShadowBinder.setCallingPid(Process.myPid() + 1)
        owner.mAppListCacheRef.clear()
        assertSame(owner.native, query())
    }

    @Test fun userChoiceOverridesOnlyHiddenPinnedUserRulesAndStopsWhenDisabled() {
        val name = "sample.hidden"
        shadowOf(owner.mPackageManager).installPackage(pkg(name))
        owner.mSecurityManagerService.enabled.add(name to 0)
        fun read() = hooks.enabledHook.intercept(Call(listOf(name, 0)) { false })
        assertEquals(false, read())
        owner.mForceDarkAppSettings[name] = Rule(visible = true, pinned = 2)
        assertEquals(false, read())
        owner.mForceDarkAppSettings[name] = Rule(pinned = 2)
        assertEquals(true, read())
        ShadowBinder.setCallingUid(10_043)
        assertEquals(false, read())
        ShadowBinder.setCallingUid(10_042)
        assertEquals(true, read())
        enabled(false)
        assertEquals(false, read())
    }

    @Test fun failuresPropagateOnceAndPartialRowsCannotEscape() {
        val region = miui.os.Build.IS_INTERNATIONAL_BUILD
        for (failure in listOf(IllegalStateException("native"), OutOfMemoryError("fatal"))) {
            val call = Call(listOf<Any?>(87L, 0)) {
                assertEquals(region, miui.os.Build.IS_INTERNATIONAL_BUILD)
                throw failure
            }
            assertSame(failure, assertThrows(Throwable::class.java) { hooks.listHook.intercept(call) })
            assertEquals(1, call.calls)
            assertEquals(region, miui.os.Build.IS_INTERNATIONAL_BUILD)
        }
        owner.installed.add(pkg("extra"))
        owner.failure = IllegalStateException("bad metadata")
        assertSame(owner.native, query())
        owner.failure = OutOfMemoryError("fatal")
        assertSame(owner.failure, assertThrows(OutOfMemoryError::class.java) { query() })
        assertTrue(owner.native.darkModeAppDetailInfoList.isEmpty())
    }

    private inner class Call(
        private val arguments: List<Any?>,
        private val native: (List<Any?>) -> Any?,
    ) : XposedInterface.Chain {
        var calls = 0
        override fun getExecutable(): Executable = error("unused")
        override fun getThisObject(): Any = owner
        override fun getArgs(): List<Any?> = error("argument copy")
        override fun getArg(index: Int): Any? = arguments[index]
        override fun proceed(): Any? { calls++; return native(arguments) }
        override fun proceed(args: Array<Any?>): Any? { calls++; return native(args.asList()) }
        override fun proceedWith(receiver: Any): Any? = error("unexpected receiver change")
        override fun proceedWith(receiver: Any, args: Array<Any>): Any? = error("unexpected receiver change")
    }
}
