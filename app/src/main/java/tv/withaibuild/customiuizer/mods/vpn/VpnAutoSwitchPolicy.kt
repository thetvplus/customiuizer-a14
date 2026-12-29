package tv.withaibuild.customiuizer.mods.vpn

import tv.withaibuild.customiuizer.utils.VpnAutoSwitchSettings as Settings

/** Single-handler state. No process scans, clock loop, VPN configuration or Android dependencies. */
internal class VpnAutoSwitchPolicy(options: Settings.Options) {
    var options = options
        private set
    data class Session(val target: Settings.Target, val token: Any) {
        fun same(other: Session?): Boolean = other != null && target == other.target && token === other.token
    }
    // A client start is asynchronous. Once excluded, its package alone can no longer identify
    // a later session. Keep the deadline solely to prevent overlapping start commands.
    class PendingStart(val target: Settings.Target, val until: Long) {
        var interrupted = false
            private set

        fun observe(network: NetworkDecision, session: Session?) {
            // A session first seen during a gap may already be a manual one on the new route.
            if (network == NetworkDecision.EXCLUDE || (network == NetworkDecision.WAIT && session != null))
                interrupted = true
        }
    }
    enum class Connection { CONNECTING, CONNECTED, FAILED }
    data class Snapshot(
        val known: Boolean,
        val protected: Boolean = false,
        val session: Session? = null,
        val connection: Connection = Connection.CONNECTED,
    )
    enum class Action { NONE, START, STOP }
    enum class NetworkDecision { ALLOW, EXCLUDE, WAIT }
    enum class Status { READY, CONNECTING, OWNED, EXISTING, PROTECTED, PAUSED, FAILED, UNAVAILABLE, EXCLUDED, WAITING_NETWORK }
    private data class TaskKey(val id: Int, val pkg: String)
    private val tasks = HashMap<TaskKey, Any>()
    private var overflow = false
    // A failed command waits for another foreground transition. Manual changes wait for all tasks to exit.
    private var blocked: Status? = null
    var pendingStart: PendingStart? = null
        private set
    private var idleSince: Long? = null
    var owned: Session? = null
        private set
    var status = Status.READY
        private set
    val hasTasks: Boolean get() = tasks.isNotEmpty()
    val active: Boolean get() = hasTasks || overflow || owned != null || pendingStart != null

    fun forOptions(updated: Settings.Options): VpnAutoSwitchPolicy = VpnAutoSwitchPolicy(updated).also { next ->
        if (options.configured && updated.configured) {
            tasks.forEach { (key, owner) -> if (key.pkg in updated.apps) next.tasks[key] = owner }
            next.overflow = overflow
            if (blocked == Status.PAUSED) next.pauseUntilExit()
        }
    }

    fun pauseUntilExit() {
        if (hasTasks) blocked = Status.PAUSED
    }

    fun continuePendingStart(start: PendingStart) {
        check(owned == null && pendingStart == null && start.target == options.target)
        pendingStart = start
    }

    fun update(updated: Settings.Options, now: Long) {
        require(updated.configured && updated.target == options.target)
        val rearmed = !options.autoClose && updated.autoClose
        options = updated
        tasks.entries.removeIf { it.key.pkg !in updated.apps }
        if (tasks.isEmpty()) {
            blocked = null
            if (idleSince == null || rearmed) idleSince = now
        }
    }

    val deadline: Long get() = pendingStart?.until ?: when {
        owned != null && tasks.isEmpty() && !overflow && options.autoClose -> (idleSince ?: 0L) + options.closeDelayMs
        else -> 0
    }

    fun nextDelay(now: Long): Long? = deadline.takeIf { it > now }?.minus(now)

    fun resumed(pkg: String, user: Int, taskId: Int, taskOwner: Any): Boolean {
        if (!options.configured || user != 0 || taskId < 0 || pkg !in options.apps) return false
        val key = TaskKey(taskId, pkg)
        val retry = blocked == Status.FAILED || blocked == Status.UNAVAILABLE
        if (retry) blocked = null
        if (tasks[key] === taskOwner) return retry ||
            (blocked == null && (status == Status.UNAVAILABLE || status == Status.WAITING_NETWORK))
        tasks.entries.removeIf { it.key.id == taskId && it.value !== taskOwner }
        if (tasks.size >= Settings.MAX_TASKS && key !in tasks) {
            // Unknown live tasks must never cause a premature automatic disconnect.
            overflow = true
            return false
        }
        tasks[key] = taskOwner
        idleSince = null
        return true
    }

    fun removed(taskId: Int, user: Int, now: Long, taskOwner: Any? = null): Boolean {
        if (user != 0 || !tasks.entries.removeIf { it.key.id == taskId && (taskOwner == null || it.value === taskOwner) }) return false
        return afterRemoval(now)
    }

    private fun afterRemoval(now: Long): Boolean {
        if (tasks.isEmpty()) {
            blocked = null
            idleSince = now
        }
        return true
    }

    fun evaluate(snapshot: Snapshot, now: Long, network: NetworkDecision = NetworkDecision.ALLOW): Action {
        val start = pendingStart
        start?.observe(network, snapshot.session)
        if (!snapshot.known) {
            status = Status.UNAVAILABLE
            if (start != null && now >= start.until) {
                if (start.interrupted) pendingStart = null else startFailed()
            } else if (hasTasks && owned == null && start == null && blocked == null) {
                // An unknown first read may hide a manual connection. A later disconnect is not a trigger.
                blocked = Status.UNAVAILABLE
            }
            return Action.NONE
        }
        if (snapshot.protected) {
            relinquish()
            pauseUntilExit()
            status = Status.PROTECTED
            return Action.NONE
        }
        if (owned != null && !owned!!.same(snapshot.session)) {
            owned = null
            pauseUntilExit()
        }
        val systemFailure = snapshot.connection == Connection.FAILED && options.target.kind == "system"
        if (start != null) {
            if (snapshot.session != null) {
                if (!start.interrupted && now <= start.until && snapshot.session.target == start.target) owned = snapshot.session
                else pauseUntilExit()
                pendingStart = null
            } else if (now >= start.until && start.interrupted) {
                // The handoff may already be in WAIT or ALLOW when the original deadline arrives.
                pendingStart = null
            } else if (now >= start.until || systemFailure) {
                startFailed()
                return Action.NONE
            }
        }
        if (owned != null) {
            // IKEv2 can publish FAILED and shut down its executor while mVpnRunner is still set.
            if (systemFailure) {
                startFailed()
                return Action.STOP
            }
            if (network == NetworkDecision.EXCLUDE && options.autoClose) {
                status = Status.EXCLUDED
                return Action.STOP
            }
            if (tasks.isEmpty() && !overflow && options.autoClose && now >= (idleSince ?: now) + options.closeDelayMs) {
                status = Status.READY
                return Action.STOP
            }
            status = if (snapshot.connection == Connection.CONNECTED) Status.OWNED else Status.CONNECTING
            return Action.NONE
        }
        if (tasks.isEmpty() && !overflow) {
            status = if (pendingStart != null) Status.CONNECTING else Status.READY
            return Action.NONE
        }
        if (snapshot.session != null) {
            blocked = Status.PAUSED
            status = if (snapshot.connection == Connection.FAILED) Status.FAILED else Status.EXISTING
            return Action.NONE
        }
        blocked?.let { status = it; return Action.NONE }
        if (overflow) { status = Status.PAUSED; return Action.NONE }
        if (!options.configured) { status = Status.UNAVAILABLE; return Action.NONE }
        // Keep the triggering tasks. A network handoff can resume them without a new Activity transition.
        if (network != NetworkDecision.ALLOW) {
            status = if (network == NetworkDecision.EXCLUDE) Status.EXCLUDED else Status.WAITING_NETWORK
            return Action.NONE
        }
        status = Status.CONNECTING
        if (pendingStart != null) return Action.NONE
        pendingStart = PendingStart(options.target, now + Settings.START_TIMEOUT)
        return Action.START
    }

    fun startFailed() {
        pendingStart = null
        if (hasTasks) blocked = Status.FAILED
        status = Status.FAILED
    }
    fun relinquish() { owned = null; pendingStart = null }

}
