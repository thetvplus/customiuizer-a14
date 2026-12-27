package tv.withaibuild.customiuizer.mods

import android.app.Application
import android.content.ClipData
import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ExternalLinkHooksTest {
    private val wx = "com.tencent.mm"
    private val chat = "com.tencent.mm.ui.chatting.ChattingUI"
    private val url = "https://example.org/a%20b?x=1&y=2#part"
    private fun route(caller: String, source: String, intent: Intent) =
        ExternalLinkHooks.externalUri(caller, intent) { source }

    @Test fun onlyAnExportedBrowserGetsACleanViewIntent() {
        val pm = ApplicationProvider.getApplicationContext<Application>().packageManager
        val pkg = "example.browser"
        val uri = Uri.parse(url)
        assertNull(ExternalLinkHooks.browserIntent(pm, pkg, uri))
        val component = ComponentName(pkg, "$pkg.Browser")
        val entry = shadowOf(pm).addActivityIfNotPresent(component)
        shadowOf(pm).addIntentFilterForActivity(component, IntentFilter(Intent.ACTION_VIEW).apply {
            addCategory(Intent.CATEGORY_DEFAULT)
            addCategory(Intent.CATEGORY_BROWSABLE)
            addDataScheme("https")
        })
        entry.exported = false
        assertNull(ExternalLinkHooks.browserIntent(pm, pkg, uri))
        entry.exported = true
        val view = requireNotNull(ExternalLinkHooks.browserIntent(pm, pkg, uri))
        assertEquals(pkg, view.`package`)
        assertEquals(Intent.ACTION_VIEW, view.action)
        assertEquals(uri, view.data)
        assertTrue(view.hasCategory(Intent.CATEGORY_BROWSABLE))
        assertNull(view.extras)
        assertEquals(0, view.flags)
    }
    private fun page(link: String = url) = Intent().setClassName(wx, "com.tencent.mm.plugin.webview.ui.tools.WebViewUI")
        .putExtra("rawUrl", link)

    @Test fun exactChatAndPostTargetsKeepTheOriginalUrl() {
        assertEquals(url, route(wx, chat, page()).toString())
        assertEquals(url, route(wx, "com.tencent.mm.ui.LauncherUI", page()).toString())
        for (pkg in listOf("com.tencent.mobileqq", "com.tencent.tim")) {
            val intent = Intent().setClassName(pkg, "com.tencent.mobileqq.activity.QQBrowserDelegationActivity")
                .putExtra("url", url)
            assertEquals(url, route(pkg, "com.tencent.mobileqq.activity.ChatActivity", intent).toString())
        }
        val post = Intent(Intent.ACTION_VIEW, Uri.parse(url))
            .setClassName("com.baidu.tieba", "com.baidu.tbadk.browser.TBWebContainerActivity")
        assertEquals(url, route("com.baidu.tieba", "com.baidu.tieba.pb.pb.main.PbActivity", post).toString())
        val ding = "com.alibaba.android.rimet"
        val message = Intent().setClassName(ding, "com.alibaba.lightapp.runtime.activity.CommonWebViewActivity").putExtra("url", url)
        assertEquals(url, route(ding, "com.alibaba.android.dingtalkim.activities.ChatMsgActivity", message).toString())
    }

    @Test fun systemUidNeedsTheMatchingSystemActivityAndAppUidsStayInThePrimaryUser() {
        val pkg = "example.settings"
        val source = ActivityInfo().apply {
            packageName = pkg
            applicationInfo = ApplicationInfo().apply { uid = 1000 }
        }
        assertFalse(ExternalLinkHooks.verifiedCaller(pkg, 1000, source))
        for (flag in listOf(ApplicationInfo.FLAG_SYSTEM, ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) {
            source.applicationInfo.flags = flag
            assertTrue(ExternalLinkHooks.verifiedCaller(pkg, 1000, source))
            assertFalse(ExternalLinkHooks.verifiedCaller("other.package", 1000, source))
            assertFalse(ExternalLinkHooks.verifiedCaller(pkg, 1001, source))
        }
        source.applicationInfo.uid = 101000
        assertFalse(ExternalLinkHooks.verifiedCaller(pkg, 101000, source))
        source.applicationInfo.flags = 0
        source.applicationInfo.uid = 10234
        assertTrue(ExternalLinkHooks.verifiedCaller(pkg, 10234, source))
        source.applicationInfo.uid = 110234
        assertFalse(ExternalLinkHooks.verifiedCaller(pkg, 110234, source))
    }

    @Test fun selectedAppsCanSendOrdinaryWebRequestsOrOpenTheirOwnWebContainers() {
        val pkg = "example.reader"
        val source = "example.reader.ArticlesActivity"
        val view = Intent(Intent.ACTION_VIEW, Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE)
        assertEquals(url, route(pkg, source, view).toString())
        assertEquals(url, route("com.android.settings", "com.android.settings.Settings", view).toString())
        assertEquals(url, route(wx, chat, view).toString())
        for ((screen, key) in listOf("ArticleWebViewActivity" to "url", "BrowserActivity" to "rawUrl",
            "WebActivity" to "webUrl", "H5Activity" to "web_url")) {
            val web = Intent().setClassName(pkg, "$pkg.$screen").putExtra(key, url)
            assertEquals(screen, url, route(pkg, source, web).toString())
            assertNull(route(pkg, source, web.putExtra("targetUrl", "https://other.example.org/")))
        }
        assertEquals(url, route(pkg, source, view.setClassName(pkg, "$pkg.WebContainerActivity")).toString())
    }

    @Test fun genericRulesLeaveNativeTargetsPrivateFlowsAndUnrelatedLaunchesAlone() {
        val pkg = "example.reader"
        fun view() = Intent(Intent.ACTION_VIEW, Uri.parse(url))
        for (intent in listOf(
            view().setClassName(pkg, "$pkg.ArticleActivity"), view().setClassName("example.other", "WebViewActivity"),
            view().setPackage("example.other"), view().setAction(Intent.ACTION_SEND),
            view().setDataAndType(Uri.parse(url), "text/plain"), view().addFlags(Intent.FLAG_ACTIVITY_REQUIRE_NON_BROWSER),
            view().addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), view().apply { selector = Intent(Intent.ACTION_VIEW) },
            Intent().putExtra("url", url), Intent(Intent.ACTION_VIEW, Uri.parse("content://example.org/doc"))
        )) {
            assertNull(ExternalLinkHooks.externalUri(pkg, intent) { error("Unexpected token lookup for $intent") })
        }
        for (screen in listOf("QrScannerActivity", "SignInActivity", "PaymentActivity", "OAuthActivity")) {
            assertNull(route(pkg, "$pkg.$screen", view()))
        }
        assertNull(route(pkg, "$pkg.Home", view().setClassName(pkg, "$pkg.PaymentWebViewActivity")))
        assertNull(route(pkg, "$pkg.Home", view().putExtra("android.support.customtabs.extra.SESSION", "callback")))
        assertNull(route(pkg, "$pkg.Home", view().putExtra("url", "https://other.example.org/")))
        assertNull(route(pkg, "$pkg.Home", view().setData(Uri.parse("https://example.org/login?token=secret"))))
        assertNull(route(wx, "com.tencent.mm.plugin.scanner.ui.BaseScanUI", view()))
    }

    @Test fun serviceAndSensitiveUrlsStayInApp() {
        for (unsafe in listOf("intent://other", "file:///private", "javascript:alert(1)",
            "https://weixin.qq.com./a", "https://pay.tenpay.com/a", "https://user@example.org/a",
            "https://example.org/%6cogin", "https://example.org/?access_token=private",
            "https://example.org/#wechat_redirect", "https://127.0.0.1/a", "https://example.org/%xy",
            "https://example.org/" + "x".repeat(8192))) {
            assertNull(unsafe.take(48), route(wx, chat, page(unsafe)))
        }
    }

    @Test fun mismatchedSourceDestinationAmbiguousDataAndResultFlowsPassThrough() {
        assertNull(ExternalLinkHooks.externalUri(wx, page().setClassName(wx, "other.WebViewUI")) {
            error("Not a registered container")
        })
        assertNull(route(wx, "com.tencent.mm.plugin.scanner.ui.BaseScanUI", page()))
        assertNull(route(wx, chat, page().setClassName("other", page().component!!.className)))
        assertNull(route(wx, chat, page().setData(Uri.parse("https://other.example.org/"))))
        assertNull(route(wx, chat, page().addFlags(Intent.FLAG_ACTIVITY_FORWARD_RESULT)))
        assertNull(route(wx, chat, page().apply { clipData = ClipData.newPlainText("text", url) }))
    }
}
