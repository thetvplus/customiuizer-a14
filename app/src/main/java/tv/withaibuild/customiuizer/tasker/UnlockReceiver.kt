package tv.withaibuild.customiuizer.tasker

import android.app.BroadcastOptions
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.util.Log
import tv.withaibuild.customiuizer.mods.utils.FatalErrors

class UnlockReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        try {
            if (intent.action != Constants.ACTION_FIRE_SETTING) return
            val sender = getSentFromPackage()
            if (sender == null) {
                logLimited("identity-missing", "UnlockReceiver: rejected, broadcast sender identity not shared")
                return
            }

            val bundle = intent.getBundleExtra(Constants.EXTRA_BUNDLE) ?: return
            val state = bundle.getInt(Constants.EXTRA_LOCK_STATE, Int.MIN_VALUE)
            if (state !in -1..1) return
            if (!UnlockTokenProvider().verifyBundle(context, bundle, sender)) {
                logLimited("token-mismatch", "UnlockReceiver: rejected, token/host mismatch")
                return
            }

            val sendIntent = Intent().apply {
                action = UNLOCK_SET_FORCED
                setPackage("com.android.systemui")
                // The host binding and all other plugin extras stay in the settings process.
                putExtra(Constants.EXTRA_LOCK_STATE, state)
            }
            val options = BroadcastOptions.makeBasic().setShareIdentityEnabled(true).toBundle()
            context.sendBroadcast(sendIntent, null, options)
        } catch (t: Throwable) {
            FatalErrors.rethrowIfFatal(t)
            logLimited("unexpected-error", "UnlockReceiver: rejected malformed broadcast")
        }
    }

    private fun logLimited(reason: String, message: String) {
        val now = SystemClock.elapsedRealtime()
        val last = lastLogTimes[reason]
        if (last == null || now - last > LOG_THROTTLE_MS) {
            lastLogTimes[reason] = now
            Log.w(TAG, message)
        }
    }

    companion object {
        private const val TAG = "CustoMIUIzer-UnlockReceiver"
        private const val UNLOCK_SET_FORCED = "tv.withaibuild.customiuizer.mods.action.UnlockSetForced"
        private const val LOG_THROTTLE_MS = 60_000L
        private val lastLogTimes = mutableMapOf<String, Long>()
    }
}
