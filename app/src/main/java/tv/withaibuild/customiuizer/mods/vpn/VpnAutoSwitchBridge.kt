package tv.withaibuild.customiuizer.mods.vpn

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Bundle
import android.os.Handler
import tv.withaibuild.customiuizer.MainModule
import tv.withaibuild.customiuizer.mods.utils.ModuleHelper
import tv.withaibuild.customiuizer.utils.Helpers
import tv.withaibuild.customiuizer.utils.VpnAutoSwitchSettings
import tv.withaibuild.customiuizer.utils.WifiNetworkAccess

/** Read-only extension of the existing signed settings transport, available while disabled. */
internal object VpnAutoSwitchBridge {
    fun install(context: Context, loader: ClassLoader) {
        ModuleHelper.registerModuleReceiver(context, "vpnAutoOptions", object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                val wifi = intent.action == WifiNetworkAccess.CURRENT
                if ((!wifi && intent.action != VpnAutoSwitchSettings.OPTIONS) || !isOrderedBroadcast || getSentFromUid() !in 0..<100000 ||
                    !ModuleHelper.isTrustedBroadcast(this, Helpers.modulePkg)) return
                val handler = ModuleHelper.guarded<Handler?>(null) { VpnAutoSwitchHooks.backgroundHandler(loader) } ?: return
                val pending = goAsync()
                val queued = handler.post {
                    var deferred = false
                    try {
                        ModuleHelper.guarded {
                            if (wifi) {
                                WifiNetworkAccess.connectedForSettings(context)?.let {
                                    pending.setResultExtras(it)
                                    pending.setResultCode(-1)
                                }
                                return@guarded
                            }
                            val profiles = ModuleHelper.guarded<List<Pair<String, String>>?>(null) {
                                VpnAutoSwitchAccess(context, loader).profiles()
                            }
                            val extras = Bundle().apply {
                                if (profiles != null) {
                                    putStringArrayList("keys", profiles.mapTo(ArrayList()) { it.first })
                                    putStringArrayList("names", profiles.mapTo(ArrayList()) { it.second })
                                }
                            }
                            fun setResult() {
                                val rules = VpnAutoSwitchSettings.Options.read(MainModule.mPrefs)
                                extras.putString("status", when {
                                    !rules.enabled -> "DISABLED"
                                    profiles == null && rules.target.kind == "system" -> "UNAVAILABLE"
                                    !rules.configured -> "CONFIGURE"
                                    else -> VpnAutoSwitchHooks.status
                                })
                                pending.setResultExtras(extras)
                                pending.setResultCode(-1)
                            }
                            deferred = VpnAutoSwitchHooks.refreshWifiAccess {
                                ModuleHelper.guarded {
                                    try { setResult() } finally { pending.finish() }
                                }
                            }
                            if (!deferred) setResult()
                        }
                    } finally { if (!deferred) pending.finish() }
                }
                if (!queued) pending.finish()
            }
        }, IntentFilter(VpnAutoSwitchSettings.OPTIONS).apply { addAction(WifiNetworkAccess.CURRENT) },
            Context.RECEIVER_EXPORTED, "${Helpers.modulePkg}.permission.BROADCAST")
    }
}
