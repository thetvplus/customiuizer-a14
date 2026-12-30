package tv.withaibuild.customiuizer.subs

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.wifi.SupplicantState
import android.os.Handler
import android.os.Looper
import tv.withaibuild.customiuizer.mods.utils.ModuleHelper
import tv.withaibuild.customiuizer.utils.VpnAutoSwitchSettings.NetworkRules
import tv.withaibuild.customiuizer.utils.WifiAutomaticSettings.Identity
import tv.withaibuild.customiuizer.utils.WifiNetworkAccess

/** One request per visible page. The app may receive a connected but redacted WifiInfo. */
internal class CurrentWifiRequest {
    private val handler = Handler(Looper.getMainLooper())
    private var pending: BroadcastReceiver? = null
    val waiting get() = pending != null
    private var reply: ((Identity?) -> Unit)? = null
    private val timeout = Runnable { finish(null) }

    fun cancel() {
        if (pending != null) handler.removeCallbacks(timeout)
        pending = null
        reply = null
    }

    private fun finish(identity: Identity?) {
        val deliver = reply ?: return
        cancel()
        deliver(identity)
    }

    fun read(context: Context, requireBssid: Boolean = false, deliver: (Identity?) -> Unit) {
        cancel()
        val app = context.applicationContext
        val info = WifiNetworkAccess.current(app)
        val local = info?.let { NetworkRules.identity(it.ssid, it.bssid) }
        if ((local != null && (!requireBssid || local.bssid != null)) || info?.supplicantState != SupplicantState.COMPLETED) {
            deliver(local)
            return
        }
        val result = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (pending !== this) return
                val data = if (resultCode == -1 && WifiNetworkAccess.canReadCurrent(context)) getResultExtras(false) else null
                finish(data?.let { NetworkRules.identity(it.getString("ssid"), it.getString("bssid")) })
            }
        }
        pending = result
        reply = deliver
        handler.postDelayed(timeout, 2_000L)
        val sent = ModuleHelper.guarded(false) {
            ModuleHelper.sendOrderedBroadcastWithIdentity(app, Intent(WifiNetworkAccess.CURRENT).setPackage("android"),
                resultReceiver = result, scheduler = handler)
            true
        }
        if (!sent) finish(null)
    }
}
