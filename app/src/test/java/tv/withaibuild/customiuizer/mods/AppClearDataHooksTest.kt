package tv.withaibuild.customiuizer.mods

import android.app.admin.DevicePolicyManager
import android.content.pm.ApplicationInfo
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.view.Menu
import android.view.MenuInflater
import io.github.libxposed.api.XposedInterface
import java.lang.ref.WeakReference
import java.lang.reflect.Proxy
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import tv.withaibuild.customiuizer.utils.PrefMap

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class AppClearDataHooksTest {
    class Host(var info: ApplicationInfo?) {
        var dpm = RuntimeEnvironment.getApplication().getSystemService(DevicePolicyManager::class.java)
        val updates = Updates(WeakReference(this))
        class Updates(val owner: WeakReference<Host>) : Handler(Looper.getMainLooper()) {
            override fun handleMessage(msg: Message) = Unit
        }
        fun onCreateOptionsMenu(menu: Menu) = true
        fun initView() = Unit
        fun onResume() = Unit
    }

    class Storage(var target: ApplicationInfo?) {
        val policy = RuntimeEnvironment.getApplication().getSystemService(DevicePolicyManager::class.java)
        fun onCreateOptionsMenu(menu: Menu, inflater: MenuInflater) = Unit
        fun onResume() = Unit
    }

    companion object {
        @JvmStatic fun allowed(info: ApplicationInfo, manager: DevicePolicyManager, pkg: String): Boolean {
            require(manager === RuntimeEnvironment.getApplication().getSystemService(DevicePolicyManager::class.java))
            require(pkg == info.packageName)
            if (pkg == "broken.policy") error("unavailable")
            return info.manageSpaceActivityName != null || (pkg != "admin.app" && info.flags and ApplicationInfo.FLAG_SYSTEM == 0)
        }
    }

    private val prefs = PrefMap().apply { put(AppClearDataHooks.KEY, true) }
    private val hooks = AppClearDataHooks.prepare(Host::class.java, Storage::class.java, javaClass, prefs)
    private fun hook(host: Any, method: String) =
        hooks.single { it.first.declaringClass == host.javaClass && it.first.name == method }.second

    private fun app(pkg: String = "example.app") = ApplicationInfo().apply {
        packageName = pkg
        uid = 99910042
        manageSpaceActivityName = "$pkg.Storage"
    }

    private fun chain(host: Any, arg: Any? = null, action: () -> Any?): XposedInterface.Chain =
        Proxy.newProxyInstance(javaClass.classLoader, arrayOf(XposedInterface.Chain::class.java)) { _, method, _ ->
            when (method.name) {
                "getThisObject" -> host
                "getArg" -> arg
                "proceed" -> action()
                else -> error("unexpected chain operation ${method.name}")
            }
        } as XposedInterface.Chain

    @Test fun bothMenusKeepTheCloneUidWithoutChangingSharedMetadata() {
        val source = app()
        val a = Host(source)
        val b = Storage(source)
        val menu = hook(a, "onCreateOptionsMenu")
        val result = menu.intercept(chain(a) { a.info!!.manageSpaceActivityName == null })
        assertEquals(true, result)
        val local = a.info!!
        assertNotSame(source, local)
        assertEquals(source.uid, local.uid)
        assertEquals(source.packageName, local.packageName)
        assertSame(source, b.target)
        assertEquals("example.app.Storage", source.manageSpaceActivityName)
        menu.intercept(chain(a) { true })
        assertSame(local, a.info)
        hook(b, "onCreateOptionsMenu").intercept(chain(b) { assertNull(b.target!!.manageSpaceActivityName) })
        assertNotSame(local, b.target)
        assertEquals(source.uid, b.target!!.uid)
    }

    @Test fun restrictionControlsCannotMakeASystemAppEligibleForClearData() {
        prefs.put("various_restrictapp", true)
        val system = app().apply { uid = 10001; flags = ApplicationInfo.FLAG_SYSTEM }
        val page = Host(system)
        val init = AppRestrictionHooks.detailsPage(Host::class.java, prefs).second
        init.intercept(chain(page) { assertEquals(0, page.info!!.flags and ApplicationInfo.FLAG_SYSTEM) })
        hook(page, "onCreateOptionsMenu").intercept(chain(page) {
            assertSame(system, page.info)
            assertNotNull(page.info!!.manageSpaceActivityName)
            true
        })
    }

    @Test fun deniedMissingAndOrdinaryEntriesAreNeverReplaced() {
        for (source in listOf(app("admin.app"), app("broken.policy"), app().apply { flags = ApplicationInfo.FLAG_SYSTEM },
            app().apply { manageSpaceActivityName = null }, null)) {
            val host = Host(source)
            hook(host, "onCreateOptionsMenu").intercept(chain(host) { true })
            assertSame(source, host.info)
        }
        val source = app()
        val host = Host(source).apply { dpm = null }
        hook(host, "onCreateOptionsMenu").intercept(chain(host) { true })
        assertSame(source, host.info)
    }

    @Test fun resumeUsesFreshHostInfoAndDisablingRestoresTheOriginalRoute() {
        val host = Host(null)
        val first = app()
        val resume = hook(host, "onResume")
        resume.intercept(chain(host) { host.info = first; null })
        assertNull(host.info!!.manageSpaceActivityName)
        val second = app("second.app")
        prefs.put(AppClearDataHooks.KEY, false)
        resume.intercept(chain(host) { host.info = second; null })
        hook(host, "onCreateOptionsMenu").intercept(chain(host) { true })
        assertSame(second, host.info)
        assertEquals("second.app.Storage", host.info!!.manageSpaceActivityName)
        prefs.put(AppClearDataHooks.KEY, true)
        val failure = IllegalStateException("host")
        val thrown = runCatching { resume.intercept(chain(host) { throw failure }) }.exceptionOrNull()
        assertSame(failure, thrown)
        assertSame(second, host.info)
    }

    @Test fun onlyTheHostRefreshMessageRebindsTheCurrentPage() {
        val host = Host(null)
        val handler = host.updates
        val change = hook(handler, "handleMessage")
        fun refresh(what: Int) {
            val message = Message.obtain(handler, what)
            change.intercept(chain(handler, message) { host.info = app(); null })
        }
        refresh(0)
        assertNotNull(host.info!!.manageSpaceActivityName)
        refresh(1)
        assertNull(host.info!!.manageSpaceActivityName)
        handler.owner.clear()
        refresh(1)
        assertNotNull(host.info!!.manageSpaceActivityName)
    }
}
