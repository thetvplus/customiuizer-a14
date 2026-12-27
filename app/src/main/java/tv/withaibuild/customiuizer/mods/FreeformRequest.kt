package tv.withaibuild.customiuizer.mods

import android.content.ComponentName
import android.content.Intent
import android.os.SystemClock
import java.util.concurrent.atomic.AtomicReference

/** One explicit tile launch per activation. Broadcast queue time counts toward the deadline. */
internal class FreeformRequest {
    companion object {
        const val ACTION = GlobalActions.ACTION_PREFIX + "SetFreeFormPackage"
        private const val TIMEOUT_MS = 5000L

        fun intent(target: ComponentName, user: Int) = Intent(ACTION).setPackage("android")
            .putExtra("component", target)
            .putExtra("user", user)
            .putExtra("sent", SystemClock.elapsedRealtime())
    }

    private class Request(val target: ComponentName, val user: Int, val sent: Long)
    private val enabledAt = SystemClock.elapsedRealtime()
    private val pending = AtomicReference<Request?>()

    fun replace(intent: Intent) {
        if (intent.action != ACTION) return
        val sent = intent.getLongExtra("sent", -1)
        if (sent < enabledAt || SystemClock.elapsedRealtime() - sent !in 0 until TIMEOUT_MS) return
        val user = intent.getIntExtra("user", -1)
        val target = intent.getParcelableExtra("component", ComponentName::class.java) ?: return
        if (user < 0 || target.packageName.isBlank() || target.className.isBlank()) return
        pending.set(Request(target, user, sent))
    }

    fun consume(target: ComponentName, user: Int): Boolean {
        while (true) {
            val request = pending.get() ?: return false
            val expired = SystemClock.elapsedRealtime() - request.sent >= TIMEOUT_MS
            if (!expired && (request.user != user || request.target != target)) return false
            if (pending.compareAndSet(request, null)) return !expired
        }
    }
}
