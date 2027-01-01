package tv.withaibuild.customiuizer.subs

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import tv.withaibuild.customiuizer.R
import tv.withaibuild.customiuizer.mods.utils.ModuleHelper
import tv.withaibuild.customiuizer.utils.WifiAutomaticSettings
import tv.withaibuild.customiuizer.utils.WifiAutomaticSettings.Identity
import tv.withaibuild.customiuizer.utils.WifiNetworkAccess

internal fun Context.displaySsid(name: String, binary: Boolean) =
    if (binary) getString(R.string.system_vpnauto_hex_ssid, name) else name

// A14 serializes these requests on the Wi-Fi service thread. Never queue concurrent waits on it.
internal val wifiIo = Dispatchers.IO.limitedParallelism(1)

/** One request per visible page. The app may receive a connected but redacted WifiInfo. */
internal class CurrentWifiRequest {
    private val handler = Handler(Looper.getMainLooper())
    private var localRead: Job? = null
    private var pending: BroadcastReceiver? = null
    val waiting get() = localRead?.isActive == true || pending != null
    private var reply: ((Identity?) -> Unit)? = null
    private val timeout = Runnable { finish(null) }

    fun cancel() {
        localRead?.cancel()
        localRead = null
        if (pending != null) handler.removeCallbacks(timeout)
        pending = null
        reply = null
    }

    private fun finish(identity: Identity?) {
        val deliver = reply ?: return
        cancel()
        deliver(identity)
    }

    fun read(context: Context, scope: CoroutineScope, requireBssid: Boolean = false, deliver: (Identity?) -> Unit) {
        cancel()
        val app = context.applicationContext
        reply = deliver
        localRead = scope.launch {
            val info = withContext(wifiIo) { WifiNetworkAccess.current(app) }
            localRead = null
            if (info == null || !WifiNetworkAccess.canReadCurrent(app)) return@launch finish(null)
            val local = WifiAutomaticSettings.identity(info.ssid, info.bssid)
            if (local != null && (!requireBssid || local.bssid != null)) finish(local)
            else requestFromSystem(app)
        }
    }

    private fun requestFromSystem(app: Context) {
        val result = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (pending !== this) return
                val data = if (resultCode == -1 && WifiNetworkAccess.canReadCurrent(context)) getResultExtras(false) else null
                finish(data?.let { WifiAutomaticSettings.identity(it.getString("ssid"), it.getString("bssid")) })
            }
        }
        pending = result
        handler.postDelayed(timeout, 2_000L)
        val sent = ModuleHelper.guarded(false) {
            ModuleHelper.sendOrderedBroadcastWithIdentity(app, Intent(WifiNetworkAccess.CURRENT).setPackage("android"),
                resultReceiver = result, scheduler = handler)
            true
        }
        if (!sent) finish(null)
    }
}
