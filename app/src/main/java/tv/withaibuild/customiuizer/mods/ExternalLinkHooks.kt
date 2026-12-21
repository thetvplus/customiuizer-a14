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

/** Intercept only ordinary, same-app activity launches before ATMS resolves the intent. */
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
                        if (uid !in Process.FIRST_APPLICATION_UID..Process.LAST_APPLICATION_UID) return@guarded null
                        val token = chain.getArg(5) as? IBinder ?: return@guarded null
                        val source = forToken.invoke(null, token) ?: return@guarded null
                        val activity = info.get(source) as? ActivityInfo ?: return@guarded null
                        if (activity.applicationInfo.uid != uid || activity.packageName != caller) return@guarded null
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

    internal fun browserIntent(pm: PackageManager, pkg: String, uri: Uri): Intent? {
        val view = Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE).setPackage(pkg)
        val target = pm.resolveActivity(view, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo ?: return null
        return view.takeIf { target.exported && target.packageName == pkg && target.permission.isNullOrEmpty() }
    }

    private fun webContainer(pkg: String, web: String) = when (pkg) {
        "com.tencent.mm" -> web == "com.tencent.mm.plugin.webview.ui.tools.WebViewUI" ||
            web == "com.tencent.mm.plugin.webview.ui.tools.MMWebViewUI"
        "com.tencent.mobileqq", "com.tencent.tim" -> web == "com.tencent.mobileqq.activity.QQBrowserActivity" ||
            web == "com.tencent.mobileqq.activity.QQBrowserDelegationActivity"
        "com.baidu.tieba" -> web == "com.baidu.tbadk.browser.TBWebContainerActivity"
        "com.alibaba.android.rimet" -> web == "com.alibaba.lightapp.runtime.activity.CommonWebViewActivity"
        else -> false
    }

    // A named web container alone is insufficient: the same activities host login, QR and payment flows.
    internal inline fun externalUri(pkg: String, intent: Intent, sourceActivity: () -> String): Uri? {
        val target = intent.component ?: return null
        if (target.packageName != pkg || !webContainer(pkg, target.className) ||
            intent.selector != null || intent.clipData != null ||
            intent.flags and (Intent.FLAG_ACTIVITY_FORWARD_RESULT or Intent.FLAG_GRANT_READ_URI_PERMISSION or
                Intent.FLAG_GRANT_WRITE_URI_PERMISSION) != 0 ||
            (intent.action != null && intent.action != Intent.ACTION_VIEW)) return null
        val source = sourceActivity()
        val allowed = when (pkg) {
            "com.tencent.mm" -> source == "com.tencent.mm.ui.LauncherUI" || source == "com.tencent.mm.ui.chatting.ChattingUI" ||
                source == "com.tencent.mm.plugin.sns.ui.improve.ImproveSnsTimelineUI"
            "com.tencent.mobileqq", "com.tencent.tim" -> source == "com.tencent.mobileqq.activity.ChatActivity" ||
                source == "com.tencent.mobileqq.activity.miniaio.MiniChatActivity"
            "com.baidu.tieba" -> source == "com.baidu.tieba.pb.pb.main.PbActivity"
            "com.alibaba.android.rimet" -> source == "com.alibaba.android.dingtalkim.activities.ChatMsgActivity"
            else -> false
        }
        if (!allowed) return null
        val extra = if (pkg == "com.tencent.mm") "rawUrl" else "url"
        val data = intent.dataString
        val url = intent.getStringExtra(extra) ?: data ?: return null
        if (url.length !in 10..8192 || data != null && data != url) return null
        return publicWebUri(url)
    }

    private fun publicWebUri(url: String): Uri? {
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
        "token=", "ticket=", "session=", "code=", "wechat_redirect", "/pay", "/sso", "/signin", "/qrcode")
}
