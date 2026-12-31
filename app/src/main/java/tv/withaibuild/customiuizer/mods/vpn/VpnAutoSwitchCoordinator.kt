package tv.withaibuild.customiuizer.mods.vpn

import tv.withaibuild.customiuizer.mods.vpn.VpnAutoSwitchPolicy.NetworkDecision
import tv.withaibuild.customiuizer.utils.VpnAutoSwitchSettings as Settings

/** Handler-owned command lifecycle. At most one retiring start; it blocks further starts until resolved. */
internal class VpnAutoSwitchCoordinator(options: Settings.Options, private val backend: Backend) {
    interface Backend {
        fun snapshot(): VpnAutoSwitchPolicy.Snapshot
        /** Null means the command was rejected. An asynchronous client may not have a session yet. */
        fun start(target: Settings.Target): VpnAutoSwitchPolicy.Snapshot?
        fun stop(expected: VpnAutoSwitchPolicy.Session): Boolean
    }

    private var retiring: VpnAutoSwitchPolicy.PendingStart? = null
    var policy = VpnAutoSwitchPolicy(options)
        private set
    var status = policy.status
        private set
    val active: Boolean get() = policy.active || retiring != null

    // A second network callback can replace EXCLUDE before the queued check runs.
    // Retire only the pending ownership claim here. Commands still use the latest route.
    fun observeRoute(decision: NetworkDecision) {
        if (decision != NetworkDecision.EXCLUDE) return
        (policy.pendingStart ?: retiring)?.observe(decision, null)
    }

    fun configure(updated: Settings.Options, now: Long) {
        if (updated.configured && policy.options.configured && updated.target == policy.options.target) {
            policy.update(updated, now)
            return
        }
        val next = policy.forOptions(updated)
        policy.owned?.let { owned ->
            // A manual disconnect can precede its updateState callback. Only our own stop permits a handoff.
            if (!updated.autoClose || !backend.stop(owned)) next.pauseUntilExit()
        }
        policy.pendingStart?.takeIf { it.until > now }?.let {
            check(retiring == null) { "A retiring VPN start must finish before another start" }
            retiring = it
        }
        policy.relinquish()
        policy = next
    }

    /** Returns one next wake-up delay, never a polling interval. */
    fun reconcile(now: Long, network: NetworkDecision = NetworkDecision.ALLOW): Long? {
        // With both switches off, even a late connection is the user's to keep.
        if (!policy.options.enabled && !policy.options.autoClose) retiring = null
        if (!active) {
            status = VpnAutoSwitchPolicy.Status.READY
            return null
        }
        var snapshot = backend.snapshot()
        retiring?.let { lease ->
            val session = snapshot.session
            lease.observe(network, session)
            // A protected or different session ends our claim, even if the same target returns later.
            when {
                now > lease.until || snapshot.protected || (session != null && session.target != lease.target) -> Unit
                policy.hasTasks && policy.options.target == lease.target -> policy.continuePendingStart(lease)
                snapshot.known && session != null -> {
                    if (!lease.interrupted && policy.options.autoClose) {
                        if (!backend.stop(session)) policy.pauseUntilExit()
                        snapshot = backend.snapshot()
                    }
                }
                now < lease.until -> {
                    status = VpnAutoSwitchPolicy.Status.CONNECTING
                    return lease.until - now
                }
            }
            retiring = null
        }
        var action = policy.evaluate(snapshot, now, network)
        if (action == VpnAutoSwitchPolicy.Action.START) {
            // A synchronous system start can already have failed with a runner to release.
            val started = backend.start(policy.options.target)
            if (started != null) action = policy.evaluate(started, now, network)
            else policy.startFailed()
        }
        if (action == VpnAutoSwitchPolicy.Action.STOP) {
            val owned = policy.owned
            policy.relinquish()
            if (owned != null && !backend.stop(owned) && network == NetworkDecision.EXCLUDE) policy.pauseUntilExit()
            policy.evaluate(backend.snapshot(), now, network)
        }
        status = policy.status
        return policy.nextDelay(now)
    }

    fun abandon() {
        retiring = null
        policy.relinquish()
    }
}
