package tv.withaibuild.customiuizer.mods

import android.app.Application
import android.content.ClipData
import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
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
