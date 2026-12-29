package tv.withaibuild.customiuizer.mods.vpn

import tv.withaibuild.customiuizer.utils.VpnAutoSwitchSettings as Settings

/** Single-handler state. No process scans, clock loop, VPN configuration or Android dependencies. */
internal class VpnAutoSwitchPolicy(options: Settings.Options) {
    var options = options
        private set
    data class Session(val target: Settings.Target, val token: Any) {
        fun same(other: Session?): Boolean = other != null && target == other.target && token === other.token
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
    private var pendingUntil = 0L
    private var idleSince: Long? = null
    val pendingStartDeadline: Long get() = pendingUntil
    var owned: Session? = null
        private set
    var status = Status.READY
        private set
    val hasTasks: Boolean get() = tasks.isNotEmpty()
    val active: Boolean get() = hasTasks || overflow || owned != null || pendingUntil > 0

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

    fun continuePendingStart(until: Long) {
        check(owned == null && pendingUntil == 0L)
        pendingUntil = until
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

    val deadline: Long get() = when {
        pendingUntil > 0 -> pendingUntil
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
        if (!snapshot.known) {
            if (pendingUntil > 0 && now >= pendingUntil) startFailed()
            else {
                // An unknown first read may hide a manual connection. A later disconnect is not a trigger.
                if (hasTasks && owned == null && pendingUntil == 0L && blocked == null) blocked = Status.UNAVAILABLE
                status = Status.UNAVAILABLE
            }
            return Action.NONE
        }
        if (snapshot.protected) {
            owned = null; pendingUntil = 0
            pauseUntilExit()
            status = Status.PROTECTED
            return Action.NONE
        }
        if (owned != null && !owned!!.same(snapshot.session)) {
            owned = null
            pauseUntilExit()
        }
        val systemFailure = snapshot.connection == Connection.FAILED && options.target.kind == "system"
        if (pendingUntil > 0) {
            if (snapshot.session != null) {
                if (now <= pendingUntil && snapshot.session.target == options.target) owned = snapshot.session
                else pauseUntilExit()
                pendingUntil = 0
            } else if (now >= pendingUntil && network == NetworkDecision.EXCLUDE) {
                // Retain the original claim window for a late client, but allow a fresh start on exit.
                pendingUntil = 0
            } else if (now >= pendingUntil || systemFailure) {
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
            status = if (pendingUntil > 0) Status.CONNECTING else Status.READY
            return Action.NONE
        }
        if (snapshot.session != null) {
            blocked = Status.PAUSED
            status = if (snapshot.connection == Connection.FAILED) Status.FAILED else Status.EXISTING
            return Action.NONE
        }
        blocked?.let { status = it; return Action.NONE }
        if (overflow) { status = Status.PAUSED; return Action.NONE }
        if (pendingUntil > 0) { status = Status.CONNECTING; return Action.NONE }
        if (!options.configured) { status = Status.UNAVAILABLE; return Action.NONE }
        // Keep the triggering tasks. A network handoff can resume them without a new Activity transition.
        if (network != NetworkDecision.ALLOW) {
            status = if (network == NetworkDecision.EXCLUDE) Status.EXCLUDED else Status.WAITING_NETWORK
            return Action.NONE
        }
        pendingUntil = now + Settings.START_TIMEOUT
        status = Status.CONNECTING
        return Action.START
    }

    fun startFailed() {
        pendingUntil = 0
        if (hasTasks) blocked = Status.FAILED
        status = Status.FAILED
    }
    fun relinquish() { owned = null; pendingUntil = 0 }

}
