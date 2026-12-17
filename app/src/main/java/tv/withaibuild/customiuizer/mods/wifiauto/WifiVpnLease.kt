package tv.withaibuild.customiuizer.mods.wifiauto

import tv.withaibuild.customiuizer.mods.vpn.VpnAutoSwitchPolicy.Connection
import tv.withaibuild.customiuizer.mods.vpn.VpnAutoSwitchPolicy.Session

/** VPN ownership uses the native runner/connection token, never only package or connected=true. */
internal class WifiVpnLease {
    private var original: Session? = null
    private var last: Session? = null
    private var tracked = false
    private var owned = false
    private var overridden = false

    fun reconcile(action: Int?, access: WifiAutomationCoordinator.Backend, observeOnly: Boolean) {
        if (overridden || (!tracked && action == null)) return
        // A VPN-only event can revoke ownership, but must never undo a manual connect or disconnect.
        if (observeOnly && !tracked) { abandon(true); return }
        if (access.vpnBusy()) { abandon(true); return } // Application automation has priority.
        val backend = access.vpn() ?: return
        val state = backend.snapshot()
        // Only retry an initial connect on a later signal. Never defer a stop or guess ownership.
        if (!state.known && !tracked && action == 1) return
        if (!state.known || state.protected) { abandon(true); return }
        if (!owned && state.session != null && state.connection == Connection.FAILED) { abandon(true); return }
        if (tracked && !same(last, state.session)) { abandon(true); return }
        if (observeOnly) return
        if (action == null) {
            if (owned && !same(original, state.session)) {
                if (original == null) state.session?.let(backend::stop)
                else if (state.session == null && original!!.target.kind == "system") backend.start(original!!.target)
            }
            abandon(false)
            return
        }
        val target = access.vpnTarget()
        if (!target.valid || (state.session != null && state.session.target != target)) { abandon(true); return }
        if (!tracked) { original = state.session; last = state.session; tracked = true }
        if ((action == 1) == (state.session != null)) return
        // The reused manager's app-start paths may open UI or lack a connect contract. Do not automate them.
        if (target.kind != "system") { abandon(true); return }
        val success = if (action == 1) backend.start(target) else state.session?.let(backend::stop) == true
        val after = backend.snapshot()
        if (success && after.known && !after.protected &&
            (if (action == 1) after.session?.target == target else after.session == null)) {
            last = after.session; owned = true
        } else abandon(true)
    }

    private fun same(a: Session?, b: Session?) = if (a == null) b == null else a.same(b)
    private fun abandon(manual: Boolean) { original = null; last = null; tracked = false; owned = false; overridden = overridden || manual }
    fun end() { abandon(false); overridden = false }
}
