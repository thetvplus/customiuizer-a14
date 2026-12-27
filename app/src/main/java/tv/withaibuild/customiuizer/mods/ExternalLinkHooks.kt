package tv.withaibuild.customiuizer.mods

import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import android.os.IBinder
import android.os.Process
import io.github.libxposed.api.XposedInterface
import java.net.URI
import java.net.URISyntaxException
import tv.withaibuild.customiuizer.MainModule
import tv.withaibuild.customiuizer.mods.appbehavior.AppWindowBehaviorHooks.field
import tv.withaibuild.customiuizer.mods.appbehavior.AppWindowBehaviorHooks.method
import tv.withaibuild.customiuizer.mods.utils.HookerClassHelper.MethodHook
import tv.withaibuild.customiuizer.mods.utils.ModuleHelper
import tv.withaibuild.customiuizer.mods.utils.PreferenceObserverRegistry
import tv.withaibuild.customiuizer.mods.utils.XposedHelpers
import tv.withaibuild.customiuizer.utils.isSystemApplication

/** Route opt-in web launches before ATMS resolves the intent. Never launch as system_server. */
internal object ExternalLinkHooks {
    private const val KEY = "system_external_links"
    private const val APPS = "system_external_links_apps"

    fun install(loader: ClassLoader) {
        val service = Class.forName("com.android.server.wm.ActivityTaskManagerService", false, loader)
        val record = Class.forName("com.android.server.wm.ActivityRecord", false, loader)
        val forToken = method(record, "forToken", IBinder::class.java)
        val info = field(record, "info")
        val context = field(service, "mContext")
        val browser = method(PackageManager::class.java, "getDefaultBrowserPackageNameAsUser", Integer.TYPE)
        val start = method(service, "startActivity", Class.forName("android.app.IApplicationThread", false, loader),
            String::class.java, String::class.java, Intent::class.java, String::class.java, IBinder::class.java,
            String::class.java, Integer.TYPE, Integer.TYPE, Class.forName("android.app.ProfilerInfo", false, loader),
            Bundle::class.java)
        val options = object : PreferenceObserverRegistry.PreferenceObserver {
            @Volatile var selected: Set<*> = emptySet<String>()

            override fun onChange(key: String?) {
                if (key != null && key != KEY && key != APPS) return
                val prefs = MainModule.mPrefs.getAll()
                selected = if (prefs[KEY] == true) prefs[APPS] as? Set<*> ?: emptySet<String>() else emptySet<String>()
            }
        }
        val hook = object : MethodHook() {
            override fun intercept(chain: XposedInterface.Chain): Any? {
                val apps = options.selected
                if (apps.isEmpty()) return chain.proceed()
                val caller = chain.getArg(1) as? String ?: return chain.proceed()
                if (caller !in apps || chain.getArg(4) != null || chain.getArg(6) != null ||
                    chain.getArg(7) != -1) return chain.proceed()
                val original = chain.getArg(3) as? Intent ?: return chain.proceed()
                val replacement = ModuleHelper.guarded<Intent?>(null) {
                    val uri = externalUri(caller, original) {
                        val uid = Binder.getCallingUid()
                        val token = chain.getArg(5) as? IBinder ?: return@guarded null
                        val source = forToken.invoke(null, token) ?: return@guarded null
                        val activity = info.get(source) as? ActivityInfo ?: return@guarded null
                        if (!verifiedCaller(caller, uid, activity)) return@guarded null
                        activity.name
                    } ?: return@guarded null
                    val pm = (context.get(chain.thisObject) as Context).packageManager
                    // Only role lookup and resolution run as the system. The original caller launches the URL.
                    val identity = Binder.clearCallingIdentity()
                    try {
                        val pkg = browser.invoke(pm, 0) as? String ?: return@guarded null
                        if (pkg == caller || pkg.isBlank()) return@guarded null
                        browserIntent(pm, pkg, uri)
                    } finally {
                        Binder.restoreCallingIdentity(identity)
                    }
                } ?: return chain.proceed()
                if (caller !in options.selected) return chain.proceed()
                val args = XposedHelpers.getArgsArray(chain)
                args[3] = replacement
                return chain.proceed(args)
            }
        }
        checkNotNull(ModuleHelper.hookMethod(start, hook))
        PreferenceObserverRegistry.observePreferenceChange(options)
        options.onChange(null)
    }

    // The selector stores package names for the primary user. A shared system
    // UID alone cannot identify the caller: the activity token must match too.
    internal fun verifiedCaller(pkg: String, uid: Int, activity: ActivityInfo): Boolean {
        val app = activity.applicationInfo ?: return false
        if (activity.packageName != pkg || app.uid != uid) return false
        return uid in Process.FIRST_APPLICATION_UID..Process.LAST_APPLICATION_UID ||
            (uid in 1 until Process.FIRST_APPLICATION_UID && isSystemApplication(app.flags))
    }

    internal fun browserIntent(pm: PackageManager, pkg: String, uri: Uri): Intent? {
        val view = Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE).setPackage(pkg)
        val target = pm.resolveActivity(view, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo ?: return null
        return view.takeIf { target.exported && target.packageName == pkg && target.permission.isNullOrEmpty() }
    }

    private val webScreens = arrayOf("WebViewActivity", "BrowserActivity", "WebActivity",
        "WebPageActivity", "WebContainerActivity", "WebViewUI", "H5Activity")
    private val privateScreens = arrayOf("Login", "SignIn", "Auth", "Passport", "Pay", "Wallet",
        "Checkout", "Scan", "QrCode", "Verify", "Captcha")
    private val urlKeys = arrayOf("url", "rawUrl", "webUrl", "web_url", "targetUrl", "target_url")

    private fun privateScreen(name: String): Boolean {
        val screen = name.substringAfterLast('.')
        return privateScreens.any { screen.contains(it, ignoreCase = true) }
    }

    // Keep the five known apps on their exact container and source pairs.
    // Other packages may supply a URL to their own recognizable web activity.
    private fun webContainer(pkg: String, web: String) = when (pkg) {
        "com.tencent.mm" -> web == "com.tencent.mm.plugin.webview.ui.tools.WebViewUI" ||
            web == "com.tencent.mm.plugin.webview.ui.tools.MMWebViewUI"
        "com.tencent.mobileqq", "com.tencent.tim" -> web == "com.tencent.mobileqq.activity.QQBrowserActivity" ||
            web == "com.tencent.mobileqq.activity.QQBrowserDelegationActivity"
        "com.baidu.tieba" -> web == "com.baidu.tbadk.browser.TBWebContainerActivity"
        "com.alibaba.android.rimet" -> web == "com.alibaba.lightapp.runtime.activity.CommonWebViewActivity"
        else -> webScreens.any { web.endsWith(it, ignoreCase = true) } && !privateScreen(web)
    }

    private fun allowedSource(pkg: String, source: String) = when (pkg) {
        "com.tencent.mm" -> source == "com.tencent.mm.ui.LauncherUI" || source == "com.tencent.mm.ui.chatting.ChattingUI" ||
            source == "com.tencent.mm.plugin.sns.ui.improve.ImproveSnsTimelineUI"
        "com.tencent.mobileqq", "com.tencent.tim" -> source == "com.tencent.mobileqq.activity.ChatActivity" ||
            source == "com.tencent.mobileqq.activity.miniaio.MiniChatActivity"
        "com.baidu.tieba" -> source == "com.baidu.tieba.pb.pb.main.PbActivity"
        "com.alibaba.android.rimet" -> source == "com.alibaba.android.dingtalkim.activities.ChatMsgActivity"
        else -> !privateScreen(source)
    }

    internal inline fun externalUri(pkg: String, intent: Intent, sourceActivity: () -> String): Uri? {
        val target = intent.component
        if (target == null) {
            // An explicit recipient, non-web scheme or result flow has its own routing contract.
            if (intent.action != Intent.ACTION_VIEW || intent.`package` != null ||
                (intent.scheme != "https" && intent.scheme != "http")) return null
        } else if (target.packageName != pkg || (intent.`package` != null && intent.`package` != pkg) ||
            (intent.action != null && intent.action != Intent.ACTION_VIEW) || !webContainer(pkg, target.className)) {
            return null
        }
        if (intent.type != null || intent.selector != null || intent.clipData != null ||
            intent.flags and (Intent.FLAG_ACTIVITY_FORWARD_RESULT or Intent.FLAG_ACTIVITY_REQUIRE_NON_BROWSER or
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                Intent.FLAG_GRANT_PREFIX_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION) != 0) return null
        val source = sourceActivity()
        val allowed = if (target == null) !privateScreen(source) else allowedSource(pkg, source)
        if (!allowed || intent.hasExtra("android.support.customtabs.extra.SESSION")) return null
        var url = intent.dataString
        // Reject conflicting destinations. Do not guess from arbitrary extras or
        // treat a URL in an ordinary native screen as a web navigation.
        for (key in urlKeys) {
            val extra = intent.getStringExtra(key) ?: continue
            if (url != null && url != extra) return null
            url = extra
        }
        return publicWebUri(url ?: return null)
    }

    private fun publicWebUri(url: String): Uri? {
        if (url.length !in 10..8192) return null
        val parsed = try { URI(url) } catch (_: URISyntaxException) { return null }
        if (parsed.scheme != "https" && parsed.scheme != "http" || parsed.rawUserInfo != null) return null
        val host = parsed.host?.lowercase()?.trimEnd('.') ?: return null
        if ('.' !in host || !host.last().isLetter() || internalDomains.any { domain ->
                host == domain || host.endsWith(domain) && host[host.length - domain.length - 1] == '.'
            }) return null
        val decoded = Uri.decode(url).lowercase()
        if (sensitive.any { it in decoded }) return null
        return Uri.parse(url)
    }

    private val internalDomains = listOf("qq.com", "weixin.com", "wechat.com", "tenpay.com", "wechatpay.cn",
        "servicewechat.com", "baidu.com", "dingtalk.com", "dingtalkapps.com", "aliwork.com", "alipay.com",
        "localhost", "local")
    private val sensitive = listOf("oauth", "login", "passport", "authorize", "redirect_uri", "access_token",
        "token=", "ticket=", "session=", "code=", "wechat_redirect", "/pay", "/sso", "/signin", "/qrcode",
        "/checkout", "/auth/", "/sign-in", "/captcha", "/scan/")
}
