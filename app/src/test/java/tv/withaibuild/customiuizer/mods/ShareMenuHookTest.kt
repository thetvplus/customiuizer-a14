package tv.withaibuild.customiuizer.mods

import android.app.Activity
import android.app.Application
import android.app.Dialog
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.ResolveInfo
import android.net.Uri
import android.view.View
import android.widget.CheckBox
import android.widget.LinearLayout
import io.github.libxposed.api.XposedInterface
import java.lang.reflect.Executable
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers
import tv.withaibuild.customiuizer.MainModule
import tv.withaibuild.customiuizer.utils.Helpers.MimeType
import tv.withaibuild.customiuizer.utils.HookUtils

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ShareMenuHookTest {
    private val prefs = MainModule.mPrefs
    private val saved = prefs.getAll()
    private val engine = Engine()
    private val query = SystemShareMenuHooks.QueryHook(Engine::class.java)
    private val ids = ReflectionHelpers.getStaticField<MutableMap<String, Int>>(HookUtils::class.java, "resIdCache")
    private val savedIds = ids.toMap()
    private val native = listOf("selected", "other").map { pkg ->
        ResolveInfo().apply { activityInfo = ActivityInfo().apply { packageName = pkg; name = "$pkg.Handler" } }
    }
    private val send = Intent(Intent.ACTION_SEND).setType("text/plain")
    private val photo = Intent(Intent.ACTION_VIEW, Uri.parse("content://example/image"))

    @After fun restore() {
        prefs.replaceSnapshot(saved)
        ids.clear()
        ids.putAll(savedIds)
    }

    private fun runQuery(intent: Intent, user: Int = 0, type: String? = null): Any? {
        val chain = Chain(engine, listOf(intent, type, 0L, 0L, 10001, user, false, true)) { native }
        return query.intercept(chain).also { assertEquals(1, chain.calls) }
    }

    @Test fun onlyImplicitQueriesForTheSelectedProfileAndActionAreFiltered() {
        assertEquals(8, SystemShareMenuHooks.queryMethod(Engine::class.java).parameterCount)
        prefs.replaceSnapshot(mapOf("system_cleanshare" to true, "system_cleanshare_apps" to setOf("selected|999")))
        assertSame(native, runQuery(send))
        assertSame(native, runQuery(send, 10))
        assertEquals(native.drop(1), runQuery(send, 999))
        assertSame(native, runQuery(Intent(send).setPackage("selected"), 999))
        assertSame(native, runQuery(Intent(send).setClassName("selected", "Target"), 999))
        assertSame(native, runQuery(Intent(send).apply { selector = Intent(Intent.ACTION_VIEW) }, 999))
        assertSame(native, runQuery(Intent(send).putExtra("CustoMIUIzer", true), 999))
        assertSame(native, runQuery(Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:a@example.org")), 999))
        assertSame(native, runQuery(photo, 999, "image/png"))
        assertEquals(0, engine.lookups)
    }

    @Test fun resolvedMimeAndLiveSwitchesUseOneSnapshotAndNeverEditTheNativeResult() {
        prefs.replaceSnapshot(mapOf(
            "system_cleanshare" to true, "system_cleanshare_apps" to setOf("selected"),
            "system_cleanopenwith" to true, "system_cleanopenwith_apps" to setOf("selected|0"),
            "system_cleanopenwith_apps_selected|0" to MimeType.IMAGE,
        ))
        assertEquals(native.drop(1), runQuery(photo, type = "image/png"))
        assertSame(native, runQuery(photo, type = "video/mp4"))
        assertSame(native, runQuery(photo))
        prefs.put("system_cleanopenwith", false)
        assertSame(native, runQuery(photo, type = "image/png"))
        assertEquals(native.drop(1), runQuery(send))
        prefs.put("system_cleanshare", false)
        assertSame(native, query.intercept(Chain(engine) { native }))
        prefs.put("system_cleanopenwith", true)
        prefs.put("system_cleanopenwith_apps_selected|0", MimeType.LINK)
        assertSame(native, runQuery(photo, type = "image/png"))
        assertEquals(native.drop(1), runQuery(Intent(Intent.ACTION_VIEW, Uri.parse("https://example.org"))))
        prefs.remove("system_cleanopenwith_apps")
        assertSame(native, runQuery(Intent(Intent.ACTION_VIEW, Uri.parse("https://example.org"))))
        assertEquals(3, engine.lookups)
        assertEquals(2, native.size)
    }

    @Test fun multiShareAndUntypedLinksKeepTheSelectorDiscoveryQueriesUnfiltered() {
        prefs.replaceSnapshot(mapOf(
            "system_cleanshare" to true, "system_cleanshare_apps" to setOf("selected|0"),
            "system_cleanopenwith" to true, "system_cleanopenwith_apps" to setOf("selected|0"),
            "system_cleanopenwith_apps_selected|0" to MimeType.LINK,
        ))
        for (intent in listOf(
            Intent(Intent.ACTION_SEND_MULTIPLE).setType("*/*"),
            Intent(Intent.ACTION_VIEW, Uri.parse("http://example.org")),
            Intent(Intent.ACTION_VIEW, Uri.parse("https://example.org")),
            Intent(Intent.ACTION_VIEW, Uri.parse("vnd.youtube:video")),
        )) {
            assertEquals(native.drop(1), runQuery(intent))
            assertSame(native, runQuery(Intent(intent).putExtra("CustoMIUIzer", true)))
        }
        assertEquals(4, engine.lookups)
    }

    @Test fun documentRulesIncludeOfficeFamiliesAndEbooksWithoutClaimingFontsOrPlaylists() {
        prefs.replaceSnapshot(mapOf(
            "system_cleanopenwith" to true, "system_cleanopenwith_apps" to setOf("selected|0"),
            "system_cleanopenwith_apps_selected|0" to MimeType.DOCUMENT,
        ))
        for (type in listOf(
            "application/rtf", "application/epub+zip", "application/x-mspublisher",
            "application/vnd.oasis.opendocument.text", "application/vnd.oasis.opendocument.spreadsheet",
            "application/vnd.oasis.opendocument.presentation", "application/vnd.sun.xml.writer",
            "application/vnd.stardivision.writer", "application/vnd.ms-excel.sheet.macroEnabled.12",
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document", "text/plain",
        )) {
            assertEquals(type, native.drop(1), runQuery(photo, type = type))
            assertSame(type, native, runQuery(photo, 999, type))
        }
        val other = listOf("application/vnd.ms-fontobject", "application/vnd.ms-pki.seccat", "application/vnd.ms-wpl")
        for (type in other) {
            assertSame(type, native, runQuery(photo, type = type))
        }
        prefs.put("system_cleanopenwith_apps_selected|0", MimeType.OTHERS)
        for (type in other) assertEquals(type, native.drop(1), runQuery(photo, type = type))
    }

    @Test fun archiveSelectionAppliesToTheChosenProfileAndKeepsOtherCategoriesVisible() {
        prefs.replaceSnapshot(mapOf(
            "system_cleanopenwith" to true, "system_cleanopenwith_apps" to setOf("selected|999"),
            "system_cleanopenwith_apps_selected|999" to MimeType.ARCHIVE,
        ))
        for (type in listOf("application/x-gtar", "application/x-gtar-compressed", "application/x-xz",
            "application/x-cab", "application/x-7z-compressed", "application/gzip", "application/zip")) {
            val intent = Intent(Intent.ACTION_VIEW).setDataAndType(photo.data, type)
            assertEquals(type, native.drop(1), runQuery(intent, 999))
            assertSame(type, native, runQuery(intent))
        }
        assertSame(native, runQuery(photo, 999, "application/epub+zip"))
        assertSame(native, runQuery(photo, 999, "application/pdf"))
        assertSame(native, runQuery(photo, 999))
    }

    @Test fun failuresPreserveTheOriginalAndNeverRepeatTheNativeQuery() {
        prefs.replaceSnapshot(mapOf("system_cleanshare" to true, "system_cleanshare_apps" to setOf("selected|0")))
        engine.failure = SecurityException("unknown clone state")
        assertSame(native, runQuery(send))
        val fatal = OutOfMemoryError()
        engine.failure = fatal
        assertSame(fatal, assertThrows(OutOfMemoryError::class.java) { runQuery(send) })
        val failure = IllegalArgumentException()
        val chain = Chain(engine) { throw failure }
        assertSame(failure, assertThrows(IllegalArgumentException::class.java) { query.intercept(chain) })
        assertEquals(1, chain.calls)
    }

    class Host : Activity() {
        var chooser: Dialog? = null
    }

    private class Runner(val mRootView: View?, val mOriginalIntent: Intent, val mAimPackageName: String)

    @Test fun frameworkRunnerNeverChoosesAHiddenCloneOrPersistsADefault() {
        val context = RuntimeEnvironment.getApplication()
        val root = LinearLayout(context)
        val clicks = mutableListOf<Int>()
        for (id in 1..2) {
            ids["android.miui:id/app$id"] = id
            root.addView(View(context).apply { this.id = id; setOnClickListener { clicks.add(it.id) } })
        }
        ids["android.miui:id/always_option"] = 3
        val always = CheckBox(context).apply { id = 3 }
        root.addView(always)
        fun choose(view: View?) {
            val chain = Chain(Runner(view, send, "selected")) { null }
            SystemShareMenuHooks.FrameworkChooserHook.intercept(chain)
            assertEquals(1, chain.calls)
        }
        prefs.replaceSnapshot(mapOf("system_cleanshare" to true, "system_cleanshare_apps" to setOf("selected|0", "selected|999")))
        choose(root)
        assertTrue(clicks.isEmpty())
        prefs.put("system_cleanshare_apps", setOf("selected|0"))
        choose(null)
        choose(root)
        assertEquals(listOf(2), clicks)
        always.isChecked = true
        choose(root)
        assertEquals(listOf(2), clicks)
        assertEquals(View.GONE, root.getChildAt(0).visibility)
    }

    @Test fun exportedXSpaceChooserHidesOnlyOneMatchingChoiceAndNeverClicks() {
        val controller = Robolectric.buildActivity(Host::class.java).setup()
        val host = controller.get()
        val hook = SystemShareMenuHooks.CoreChooserHook(Host::class.java)
        val wrapper = Intent("miui.intent.action.ACTION_XSPACE_RESOLVER_ACTIVITY_FROM_CORE")
            .putExtra("android.intent.extra.xspace_resolver_activity_aim_package", "selected")
            .putExtra("android.intent.extra.xspace_resolver_activity_original_intent", send)
        host.intent = wrapper
        var clicks = 0
        fun open(expected: List<Int>) {
            val views = (1..2).map { id ->
                ids["com.miui.securitycore:id/app$id"] = id
                View(host).apply { this.id = id; setOnClickListener { clicks++ } }
            }
            val chain = Chain(host) {
                host.chooser = Dialog(host).apply {
                    setContentView(LinearLayout(host).apply { views.forEach { addView(it) } })
                    show()
                }
                null
            }
            hook.intercept(chain)
            assertEquals(1, chain.calls)
            assertEquals(expected, views.map { it.visibility })
            assertEquals(0, clicks)
            host.chooser?.dismiss()
        }
        try {
            prefs.replaceSnapshot(mapOf("system_cleanshare" to true, "system_cleanshare_apps" to setOf("selected|0")))
            open(listOf(View.GONE, View.VISIBLE))
            prefs.put("system_cleanshare_apps", setOf("selected|999"))
            open(listOf(View.VISIBLE, View.GONE))
            prefs.put("system_cleanshare_apps", setOf("selected|0", "selected|999"))
            open(listOf(View.VISIBLE, View.VISIBLE))
            prefs.put("system_cleanshare_apps", setOf("selected|0"))
            prefs.put("system_cleanshare", false)
            open(listOf(View.VISIBLE, View.VISIBLE))
            prefs.put("system_cleanshare", true)
            wrapper.action = "unrelated"
            open(listOf(View.VISIBLE, View.VISIBLE))
        } finally {
            host.chooser?.dismiss()
            controller.pause().stop().destroy()
        }
    }

    @Suppress("UNUSED_PARAMETER")
    class Engine {
        var lookups = 0
        var failure: Throwable? = null
        fun isPackageAvailable(pkg: String, user: Int): Boolean {
            lookups++
            assertEquals("selected", pkg)
            assertEquals(999, user)
            failure?.let { throw it }
            return false
        }
        fun queryIntentActivitiesInternal(i: Intent, t: String?, f: Long, u: Int) = emptyList<ResolveInfo>()
        fun queryIntentActivitiesInternal(i: Intent, t: String?, f: Long, p: Long, uid: Int, u: Int, a: Boolean, b: Boolean) =
            emptyList<ResolveInfo>()
    }

    private class Chain(
        val owner: Any, val arguments: List<Any?> = emptyList(), val native: () -> Any?,
    ) : XposedInterface.Chain {
        var calls = 0
        override fun getExecutable(): Executable = error("no runtime signature guessing")
        override fun getThisObject() = owner
        override fun getArgs(): List<Any?> = error("no copy")
        override fun getArg(index: Int) = arguments[index]
        override fun proceed(): Any? { calls++; return native() }
        override fun proceed(args: Array<Any?>): Any? = error("unused")
        override fun proceedWith(receiver: Any): Any? = error("unused")
        override fun proceedWith(receiver: Any, args: Array<Any>): Any? = error("unused")
    }
}
