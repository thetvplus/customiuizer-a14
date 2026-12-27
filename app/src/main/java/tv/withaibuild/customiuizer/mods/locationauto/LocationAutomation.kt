package tv.withaibuild.customiuizer.mods.locationauto

import android.os.Handler
import android.os.SystemClock
import tv.withaibuild.customiuizer.mods.utils.ModuleHelper
import tv.withaibuild.customiuizer.utils.PrefMap
import java.lang.ref.WeakReference

internal data class LocationAutomationOptions(
    val enabled: Boolean,
    val mode: String,
    val apps: Set<String>,
    val autoClose: Boolean,
    val closeDelaySeconds: Int = 0,
) {
    val desired: Boolean? = when {
        !enabled || apps.isEmpty() -> null
        mode == ALLOW -> true
        mode == BLOCK -> false
        else -> null
    }
    val tracksTasks = desired == true && autoClose
    val delaysBlockedClose = desired == false && closeDelaySeconds > 0

    fun sameTriggers(other: LocationAutomationOptions): Boolean =
        desired == other.desired && tracksTasks == other.tracksTasks && apps == other.apps

    fun allowsWrite(enable: Boolean, prefs: PrefMap): Boolean =
        (desired == enable || (!enable && tracksTasks)) && sameTriggers(read(prefs))

    companion object {
        const val PREFIX = "system_locationauto_"
        const val ALLOW = "allow"
        const val BLOCK = "block"

        @Suppress("UNCHECKED_CAST") // PreferenceBootstrap publishes owned String sets.
        fun read(prefs: PrefMap): LocationAutomationOptions {
            val values = prefs.getAll()
            return LocationAutomationOptions(
                values[PREFIX + "enabled"] as? Boolean ?: false,
                values[PREFIX + "mode"] as? String ?: ALLOW,
                (values[PREFIX + "apps"] as? Set<String>).orEmpty(),
                values[PREFIX + "close"] as? Boolean ?: false,
                (values[PREFIX + "close_delay"] as? Int ?: 0).coerceIn(0, 30),
            )
        }
    }
}

/** Handler-confined task ownership and one pending automatic close. */
internal class LocationAutomation(
    private val handler: Handler,
    private val block: () -> Unit,
    private val acquire: () -> Boolean,
    private val release: (removedId: Int) -> Unit,
    private val finished: () -> Unit,
) {
    private val tasks = HashMap<Int, WeakReference<Any>>()
    private var ownsLocation = false
    private var overflow = false
    val idle: Boolean get() = tasks.isEmpty()
    private var closeStartedAt = -1L
    private var closingTaskId: Int? = null
    private var blockingActivity: WeakReference<Any>? = null
    private val close = Runnable {
        ModuleHelper.guarded {
            closeStartedAt = -1L
            try {
                val removedId = closingTaskId
                if (removedId != null) release(removedId)
                else if (blockingActivity?.get() != null) block()
            } finally {
                blockingActivity = null
                finished()
            }
        }
    }

    fun resumed(id: Int, task: Any) {
        cancelClose()
        if (tasks.size == MAX_TASKS && id !in tasks) discardCollectedTasks()
        if (id in tasks || tasks.size < MAX_TASKS) {
            if (tasks[id]?.get() !== task) tasks[id] = WeakReference(task)
        } else {
            // An untracked card may remain open. Leave location on until the rules change.
            overflow = true
        }
        if (!ownsLocation && acquire()) ownsLocation = true
    }

    fun removed(id: Int, task: Any, delaySeconds: Int = 0): Boolean {
        if (tasks[id]?.get() !== task) return false
        tasks.remove(id)
        discardCollectedTasks()
        if (idle) {
            if (ownsLocation && !overflow) requestClose(delaySeconds, id)
            else finished()
        }
        return true
    }

    fun unobservedTaskRemoved(id: Int, delaySeconds: Int) {
        if (!idle || overflow) return
        cancelClose()
        requestClose(delaySeconds, id)
    }

    fun blockWhileResumed(activity: Any, delaySeconds: Int) {
        if (blockingActivity?.get() !== activity) blockingActivity = WeakReference(activity)
        requestClose(delaySeconds, null)
    }

    fun leftForeground(activity: Any) {
        if (blockingActivity?.get() !== activity) return
        cancelClose()
        finished()
    }

    private fun requestClose(delaySeconds: Int, removedId: Int?) {
        if (closeStartedAt >= 0L) return
        closingTaskId = removedId
        closeStartedAt = SystemClock.uptimeMillis()
        scheduleClose(delaySeconds)
    }

    fun updateDelay(delaySeconds: Int) {
        if (closeStartedAt < 0L) return
        handler.removeCallbacks(close)
        scheduleClose(delaySeconds)
    }

    private fun scheduleClose(delaySeconds: Int) {
        val deadline = closeStartedAt + delaySeconds * 1000L
        if (deadline <= SystemClock.uptimeMillis()) close.run()
        else if (!handler.postAtTime(close, deadline)) {
            closeStartedAt = -1L
            blockingActivity = null
            finished()
        }
    }

    fun cancelClose() {
        blockingActivity = null
        if (closeStartedAt < 0L) return
        closeStartedAt = -1L
        handler.removeCallbacks(close)
    }

    fun locationTurnedOff() {
        ownsLocation = false
        cancelClose()
        if (idle) finished()
    }

    private fun discardCollectedTasks() {
        if (tasks.isNotEmpty()) tasks.values.removeIf { it.get() == null }
    }

    private companion object {
        const val MAX_TASKS = 128
    }
}
