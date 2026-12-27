package tv.withaibuild.customiuizer.mods.wifiauto

import tv.withaibuild.customiuizer.mods.vpn.VpnAutoSwitchCoordinator
import tv.withaibuild.customiuizer.mods.vpn.VpnAutoSwitchPolicy.Connection
import tv.withaibuild.customiuizer.mods.vpn.VpnAutoSwitchPolicy.Session
import tv.withaibuild.customiuizer.mods.vpn.VpnAutoSwitchPolicy.Snapshot
import tv.withaibuild.customiuizer.utils.VpnAutoSwitchSettings.Target

/** VPN ownership uses the native runner/connection token, never only package or connected=true. */
internal class WifiVpnLease {
    private var original: Target? = null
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
        if (tracked && !same(last, state.session)) { abandon(true); return }
        if (releaseFailed(backend, state) || observeOnly) return
        val target = if (action == null) null else access.vpnTarget()
        if (target == null || !target.valid || (state.session != null && state.session.target != target)) {
            // Editing the target ends the old action. The edit alone must not launch the replacement.
            if (owned) restore(backend, state.session)
            abandon(action != null)
            return
        }
        if (!tracked) { original = state.session?.target; last = state.session; tracked = true }
        if ((action == 1) == (state.session != null)) return
        // The reused manager's app-start paths may open UI or lack a connect contract. Do not automate them.
        if (target.kind != "system") { abandon(true); return }
        val after = if (action == 1) backend.start(target)
            else if (state.session != null && backend.stop(state.session)) backend.snapshot() else null
        if (after == null || !after.known || after.protected ||
            (if (action == 1) after.session?.target != target else after.session != null)) {
            abandon(true)
            return
        }
        last = after.session
        owned = true
        releaseFailed(backend, after)
    }

    private fun releaseFailed(backend: VpnAutoSwitchCoordinator.Backend, state: Snapshot): Boolean {
        if (state.session == null || state.connection != Connection.FAILED) return false
        // IKEv2 may leave its failed runner installed. Never release a pre-existing runner.
        if (owned) backend.stop(state.session)
        abandon(true)
        return true
    }

    private fun restore(backend: VpnAutoSwitchCoordinator.Backend, current: Session?) {
        if (original == current?.target) return
        if (current != null && !backend.stop(current)) return
        original?.takeIf { it.kind == "system" }?.let(backend::start)
    }

    private fun same(a: Session?, b: Session?) = if (a == null) b == null else a.same(b)
    private fun abandon(manual: Boolean) { original = null; last = null; tracked = false; owned = false; overridden = overridden || manual }
    fun end() { abandon(false); overridden = false }
}
