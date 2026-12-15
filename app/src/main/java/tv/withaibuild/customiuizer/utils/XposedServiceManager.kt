package tv.withaibuild.customiuizer.utils

import android.app.BroadcastOptions
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import io.github.libxposed.service.RemotePreferences
import io.github.libxposed.service.XposedService
import io.github.libxposed.service.XposedServiceHelper
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import tv.withaibuild.customiuizer.mods.utils.FatalErrors
import tv.withaibuild.customiuizer.mods.utils.SystemServerPreferenceInvalidation

/**
 * Single application-level owner for the LSPosed/Vector service connection.
 *
 * UI code must not treat a provisional state as "not active": see [State].
 * [AppHelper.moduleActive] is kept in sync for existing call sites.
 */
object XposedServiceManager {

    /**
     * - [UNKNOWN]: registration attempted, no callback yet.
     * - [BOUND]: the service is connected.
     * - [TIMED_OUT]: we stopped waiting. **This is not proof of anything.** The service can
     *   still bind afterwards, and on a device that has just restarted this process it often
     *   does — a captured log showed LSPosed service transactions taking up to 1.7 s while
     *   the settings app was being killed and relaunched repeatedly.
     * - [DISCONNECTED]: `onServiceDied`, or registration threw. A proven negative.
     *
     * Only [DISCONNECTED] justifies telling the user the module is not active without
     * further waiting.
     */
    enum class State {
        UNKNOWN, BOUND, TIMED_OUT, DISCONNECTED;

        /**
         * True while the state is still only provisional, i.e. the bind may yet succeed.
         *
         * [TIMED_OUT] is provisional for the same reason [UNKNOWN] is: nothing has been
         * observed. A caller that waits only while the state is [UNKNOWN] stops the moment
         * the timeout fires and then reads [TIMED_OUT] as a negative — the exact
         * misjudgement that made "module not active" appear after a language change
         * restarted this process.
         */
        val isProvisional: Boolean
            get() = this == UNKNOWN || this == TIMED_OUT
    }

    /**
     * Whether the module may be reported as not connected to the user.
     *
     * Only [State.DISCONNECTED] is a proven negative. Time passing does not add evidence:
     * [State.TIMED_OUT] can still become [State.BOUND], especially while this process is
     * being killed and relaunched quickly.
     */
    @JvmStatic
    @JvmOverloads
    fun shouldReportInactive(current: State = state): Boolean = current == State.DISCONNECTED

    /**
     * Whether a startup caller should stop waiting for [shouldReportInactive].
     *
     * A caller that is about to act on the state should wait for this, not for the state
     * to stop being [State.isProvisional] - a bind that never arrives leaves the state
     * provisional forever. Expiring the wait budget ends UI polling but deliberately does
     * not turn a timeout into evidence that the module is inactive.
     */
    @JvmStatic
    fun isDecided(): Boolean = !state.isProvisional || decisionBudgetElapsed()

    /**
     * Whether a setting the user changed has not reached the module.
     *
     * The mirror is the only way a setting gets to the module, so while this is true the
     * settings screen is showing values the module is not running on. It is the part of an
     * unbound service the user can actually observe - a toggle that appears to do nothing -
     * so it is worth saying out loud rather than leaving them to conclude the feature is
     * broken.
     *
     * Cleared by the next successful reconcile, which is why the flag needs no persistence:
     * a restart re-mirrors everything from local anyway.
     */
    @JvmStatic
    fun hasUndeliveredChanges(): Boolean = mirrorState.hasUndeliveredChanges

    /**
     * Whether enough time has passed since [init] that a still-pending bind counts against
     * the module.
     *
     * Measured from the registration attempt with [SystemClock.elapsedRealtime], so it is
     * unaffected by the wall clock and by how long any particular screen has been open.
     * Before [init] runs there is nothing to time, and nothing has been observed either,
     * so the budget has not elapsed.
     */
    @JvmStatic
    fun decisionBudgetElapsed(): Boolean {
        val started = initElapsedRealtime
        if (started == NOT_STARTED) return false
        return SystemClock.elapsedRealtime() - started >= FULL_DECISION_BUDGET_MS
    }

    @JvmField
    @Volatile
    var state: State = State.UNKNOWN

    @JvmField
    @Volatile
    var service: XposedService? = null

    @JvmField
    @Volatile
    var remotePrefs: RemotePreferences? = null

    @Volatile
    private var appContext: Context? = null

    private const val NOT_STARTED = 0L

    private const val LOG_TAG = "XposedService"

    @JvmStatic
    fun requestScope(
        packages: List<String>,
        callback: (Boolean, String?) -> Unit,
    ): Boolean {
        val boundService = service ?: return false
        // getScope is a synchronous Binder call. Snapshot it once per selection.
        val granted = try {
            boundService.scope.toHashSet()
        } catch (t: Throwable) {
            FatalErrors.unwrapAndRethrowIfFatal(t)
            return false
        }
        val missing = packages.filterNot { it in granted }
        if (missing.isEmpty()) {
            callback(true, null)
            return true
        }
        return try {
            boundService.requestScope(missing, object : XposedService.OnScopeEventListener {
                override fun onScopeRequestApproved(approved: List<String>) {
                    handler.post { callback(approved.containsAll(missing), null) }
                }

                override fun onScopeRequestFailed(message: String) {
                    handler.post { callback(false, message) }
                }
            })
            true
        } catch (t: Throwable) {
            FatalErrors.unwrapAndRethrowIfFatal(t)
            // The service can die or deny access before onServiceDied reaches us.
            // Report unavailability to the existing UI; never retry an uncertain request.
            false
        }
    }

    private var initialized = false

    /** [SystemClock.elapsedRealtime] at [init], or [NOT_STARTED]. */
    @Volatile
    private var initElapsedRealtime = NOT_STARTED

    /** Bind-generation bookkeeping for the mirror; see [PrefsMirrorState]. */
    private val mirrorState = PrefsMirrorState()

    /**
     * UI deadlines and delayed retry triggers live on the main looper. Preference snapshots,
     * map copies and RemotePreferences editor updates run on [mirrorScope] instead.
     *
     * libxposed 102 `RemotePreferences.Editor.apply()` sends Binder work through its own
     * executor, but it first clones and updates the complete in-memory map on the caller.
     * Doing that from SharedPreferences' main-thread listener delays the switch rebind and
     * makes a successful tap look ignored. A shared Default worker avoids a dedicated thread;
     * limited parallelism preserves editor order without locks around remote calls.
     */
    private val handler = Handler(Looper.getMainLooper())
    private val mirrorFailureHandler = CoroutineExceptionHandler { _, throwable ->
        FatalErrors.unwrapAndRethrowIfFatal(throwable)
        AppHelper.log(LOG_TAG, "mirror worker failed: $throwable")
    }
    private val mirrorDispatcher = Dispatchers.Default.limitedParallelism(1)
    private val mirrorScope = CoroutineScope(SupervisorJob() + mirrorDispatcher + mirrorFailureHandler)

    /**
     * Upper bound on how long [state] may stay [State.UNKNOWN].
     *
     * A caller that needs a decided state must not give up before this. It used to pick
     * its own, shorter deadline, so it stopped waiting while the state was still UNKNOWN
     * and drew no conclusion; the "module not active" dialog then appeared at whatever
     * arbitrary later moment the screen was next entered — most visibly right after the
     * cold restart that a language change forces, which is exactly when binding is
     * slowest.
     */
    const val BIND_DECISION_TIMEOUT_MS = 3500L

    /**
     * Total time from [init] before a startup caller stops waiting for a still-pending bind.
     * Two bind windows plus a margin: the first covers an ordinary start, the
     * second covers a bind still in flight after a process restart - which is what a
     * language change forces, and when binding is slowest.
     *
     * This lives here, not in a screen, so every caller has the same bounded wait regardless
     * of when it happened to open. It never changes the meaning of [State.TIMED_OUT].
     */
    const val FULL_DECISION_BUDGET_MS = BIND_DECISION_TIMEOUT_MS * 2 + 500L

    /**
     * Delay before the single re-mirror attempt that follows a failed remote write.
     *
     * One shot, scheduled only after a failure, on the handler this object already owns - so
     * a device where nothing ever fails posts nothing. Long enough that a service being
     * replaced underneath us has finished, short enough that the user is plausibly still on
     * the screen where they made the change.
     */
    private const val MIRROR_RETRY_DELAY_MS = 2000L

    private val timeoutRunnable = Runnable {
        if (state == State.UNKNOWN) {
            // Give up waiting, but do not claim the module is inactive: the listener stays
            // registered and a later bind still promotes this to BOUND.
            state = State.TIMED_OUT
            AppHelper.moduleActive = false
            AppHelper.log(
                LOG_TAG,
                "no bind within ${BIND_DECISION_TIMEOUT_MS}ms; still waiting for the service"
            )
        }
    }

    private val IGNORE_KEYS = buildSet {
        add("pref_key_miuizer_locale")
        add("pref_key_miuizer_locale_applied")
        add("pref_key_miuizer_launchericon")
        add("pref_key_miuizer_synced_from_lsposed")
        add(CurrentPreferenceContract.CONTRACT_REVISION_KEY)
        // PackageManager owns maintenance state. Only Settings needs the entry visibility switch.
        addAll(CurrentPreferenceContract.INTERNAL_KEYS)
        addAll(MaintenanceJournal.localKeys)
        remove("pref_key_various_disable_system_app_updater")
    }

    private val prefsChanged = SharedPreferences.OnSharedPreferenceChangeListener { sharedPreferences, key ->
        if (key != null && IGNORE_KEYS.contains(key)) return@OnSharedPreferenceChangeListener

        val generation = mirrorState.currentGeneration
        val remote = remotePrefs
        if (remote == null || generation == PrefsMirrorState.NO_GENERATION) {
            // The change is not lost - it is in the local preferences, and the pass that
            // runs on the next bind pushes whatever is there. Recording it is what lets the
            // UI say the module is not running on what the screen shows, instead of the
            // user finding out by toggling something that does nothing.
            markUndelivered("service not bound")
            return@OnSharedPreferenceChangeListener
        }

        // True while a pass is in flight, in which case that pass may be about to write a
        // snapshot taken before this change. The state machine has recorded it and will
        // owe one follow-up pass, so this write does not have to be the last word.
        mirrorState.onLocalChange()

        if (key == null) {
            // A whole-file change (a restore, or a clear) cannot be mirrored key by key.
            // It also must not be re-planned here: this listener runs on whichever thread
            // committed the restore. Hand it to the pass, which owns the planning.
            requestMirrorPass(generation, "bulk preference change")
            return@OnSharedPreferenceChangeListener
        }

        requestPreferenceWrite(sharedPreferences, key, generation)
    }

    /** Leaves the SharedPreferences callback after a constant-time enqueue. */
    private fun requestPreferenceWrite(
        sharedPreferences: SharedPreferences,
        key: String,
        generation: Long
    ) {
        mirrorScope.launch {
            if (!mirrorState.isCurrent(generation)) {
                markUndelivered("generation changed before remote write")
                return@launch
            }
            val remote = remotePrefs
            if (remote == null) {
                markUndelivered("remote preferences disappeared before write")
                return@launch
            }
            val written = try {
                val edit = remote.edit()
                val value = sharedPreferences.all[key]
                if (value == null) edit.remove(key) else putValue(edit, key, value)
                commitRemote(edit, generation)
            } catch (oom: OutOfMemoryError) {
                throw oom
            } catch (t: Throwable) {
                FatalErrors.unwrapAndRethrowIfFatal(t)
                AppHelper.log(LOG_TAG, "remote write for '$key' failed: $t")
                false
            }

            if (written) {
                sendSystemServerInvalidation(key)
            } else {
                markUndelivered("remote write failed")
                scheduleMirrorRetry(generation)
            }
        }
    }

    /**
     * Writes [value] under [key].
     *
     * String sets are copied. `SharedPreferences.getAll` hands out the set it stores, and
     * both this and [PrefsMirror.plan] would otherwise put a live reference to it into the
     * remote store, where a later local edit could mutate it behind the module's back.
     */
    private fun putValue(edit: SharedPreferences.Editor, key: String, value: Any) {
        when (value) {
            is Boolean -> edit.putBoolean(key, value)
            is Float -> edit.putFloat(key, value)
            is Int -> edit.putInt(key, value)
            is Long -> edit.putLong(key, value)
            is String -> edit.putString(key, value)
            is Set<*> -> @Suppress("UNCHECKED_CAST") edit.putStringSet(key, LinkedHashSet(value as Set<String>))
        }
    }

    private fun markUndelivered(reason: String) {
        // Logged once per stretch: a user working through a settings screen with no service
        // would otherwise fill the log with identical lines.
        if (mirrorState.markUndelivered()) {
            AppHelper.log(LOG_TAG, "settings change not mirrored to the module ($reason)")
        }
    }

    /** A rejected write still changes the SDK cache, so a later empty diff is not delivery. */
    private fun commitRemote(edit: SharedPreferences.Editor, generation: Long): Boolean {
        return try {
            edit.commit().also { if (!it) mirrorState.recordUnconfirmedCommit(generation) }
        } catch (t: Throwable) {
            FatalErrors.unwrapAndRethrowIfFatal(t)
            mirrorState.recordUnconfirmedCommit(generation)
            throw t
        }
    }

    /**
     * Sends an explicit preference invalidation broadcast to system_server.
     *
     * The libxposed RemotePreferences change listener does not fire in system_server, so
     * this bridge is the only way system_server learns about runtime preference changes.
     * The broadcast carries no values: either the changed storage key, or a bulk marker
     * that makes system_server re-read its own snapshot. It is sent once per committed
     * remote write, off the caller's thread, and never in response to a received
     * invalidation - system_server never writes back, so there is no feedback loop.
     *
     * @param key the storage key that changed, or null for a bulk invalidation.
     */
    private fun sendSystemServerInvalidation(key: String?) {
        try {
            val context = appContext() ?: return
            val intent = Intent(SystemServerPreferenceInvalidation.ACTION_INVALIDATE)
            if (key == null) {
                intent.putExtra(SystemServerPreferenceInvalidation.EXTRA_BULK, true)
            } else {
                intent.putExtra(SystemServerPreferenceInvalidation.EXTRA_KEY, key)
            }
            val options = BroadcastOptions.makeBasic()
                .setShareIdentityEnabled(true)
                .toBundle()
            context.sendBroadcast(intent, null, options)
        } catch (t: Throwable) {
            FatalErrors.unwrapAndRethrowIfFatal(t)
            AppHelper.log(LOG_TAG, "system_server invalidation broadcast failed: $t")
        }
    }

    /**
     * The application context of this process, resolved once.
     *
     * [XposedServiceManager] is bound before any Activity exists and is not handed a
     * context, so the process-wide application is looked up reflectively, the same way
     * Helpers resolves the app ContentResolver. Only the application is retained.
     */
    private fun appContext(): Context? {
        appContext?.let { return it }
        val app = try {
            val activityThread = Class.forName("android.app.ActivityThread")
            activityThread.getMethod("currentApplication").invoke(null) as? Context
        } catch (t: Throwable) {
            FatalErrors.unwrapAndRethrowIfFatal(t)
            null
        }
        return app?.also { appContext = it }
    }

    /** Queues a pass off the caller's thread. Stale generations are dropped by [runMirror]. */
    private fun requestMirrorPass(generation: Long, reason: String) {
        mirrorScope.launch { runMirror(generation, reason) }
    }

    /**
     * Re-mirrors once, a short while after a failed write.
     *
     * One attempt per bind: [PrefsMirrorState.claimRetry] refuses a second for the same
     * generation, so a write that fails for good leaves the flag set instead of turning into
     * a two-second poll. A new bind is a new generation and gets its own single retry.
     */
    private fun scheduleMirrorRetry(generation: Long) {
        if (!mirrorState.claimRetry(generation)) return
        handler.postDelayed({
            if (mirrorState.isCurrent(generation)) {
                requestMirrorPass(generation, "retry after a failed write")
            }
        }, MIRROR_RETRY_DELAY_MS)
    }

    /**
     * Brings the remote snapshot in line with the local preferences.
     *
     * One pass, plus at most one more if a change landed while the first was reading. Any
     * change that arrives after that leaves the mirror reported as incomplete rather than
     * starting a third pass - the flag is recoverable, an unbounded loop is not.
     */
    private fun runMirror(generation: Long, reason: String): Boolean {
        if (!mirrorState.beginPass(generation)) return false

        var complete = mirrorPass(generation, reason)
        if (mirrorState.claimFollowUpPass(generation)) {
            complete = mirrorPass(generation, "$reason, changed while mirroring") && complete
        }

        val settled = mirrorState.endPass(generation)
        return complete && settled && mirrorState.clearUndelivered(generation)
    }

    /** A component restart must not overtake queued writes or a bind-time reconciliation. */
    suspend fun synchronizeBeforeRestart(): Boolean = withContext(mirrorDispatcher) {
        val generation = mirrorState.currentGeneration
        if (generation == PrefsMirrorState.NO_GENERATION || remotePrefs == null) {
            markUndelivered("restart requested without a preference connection")
            return@withContext false
        }
        runMirror(generation, "before component restart")
    }

    /** One pass. A nonempty plan succeeds only after a confirmed commit. */
    private fun mirrorPass(generation: Long, reason: String): Boolean {
        if (!mirrorState.isCurrent(generation)) return false
        val remote = remotePrefs ?: return false
        val local = AppHelper.appPrefs?.all ?: return false
        return try {
            val plan = PrefsMirror.plan(local, remote.all, IGNORE_KEYS)
            if (!plan.isEmpty) {
                val edit = remote.edit()
                for ((planKey, planValue) in plan.puts) putValue(edit, planKey, planValue)
                for (planKey in plan.removes) edit.remove(planKey)
                if (!commitRemote(edit, generation)) {
                    markUndelivered("mirror commit failed")
                    scheduleMirrorRetry(generation)
                    return false
                }
                AppHelper.log(LOG_TAG, "mirrored ${plan.size} setting(s) to the module ($reason)")
                sendSystemServerInvalidation(null)
            }
            true
        } catch (oom: OutOfMemoryError) {
            throw oom
        } catch (t: Throwable) {
            FatalErrors.unwrapAndRethrowIfFatal(t)
            AppHelper.log(LOG_TAG, "mirror pass failed ($reason): $t")
            markUndelivered("mirror pass failed")
            scheduleMirrorRetry(generation)
            false
        }
    }

    @JvmStatic
    @Synchronized
    fun init(appPrefs: SharedPreferences?) {
        if (initialized) return
        initialized = true
        initElapsedRealtime = SystemClock.elapsedRealtime()

        handler.removeCallbacks(timeoutRunnable)
        handler.postDelayed(timeoutRunnable, BIND_DECISION_TIMEOUT_MS)

        try {
            XposedServiceHelper.registerListener(object : XposedServiceHelper.OnServiceListener {
                override fun onServiceBind(s: XposedService) {
                    handler.removeCallbacks(timeoutRunnable)
                    state = State.BOUND
                    service = s
                    remotePrefs = s.getRemotePreferences(AppHelper.prefsName + "_remote") as RemotePreferences
                    AppHelper.remotePrefs = remotePrefs
                    AppHelper.moduleActive = true

                    // Order matters. The listener goes on before the generation opens, so a
                    // change made between the two cannot fall into a gap where neither the
                    // listener nor the first pass would carry it. Re-registering the same
                    // instance is a no-op in SharedPreferencesImpl, so a second bind does
                    // not double up.
                    appPrefs?.registerOnSharedPreferenceChangeListener(prefsChanged)
                    val generation = mirrorState.onBind()

                    AppHelper.log(
                        LOG_TAG,
                        "service bound ${SystemClock.elapsedRealtime() - initElapsedRealtime}ms " +
                            "after registration (generation $generation)"
                    )
                    // Whatever the incremental mirror missed while unbound is pushed by this
                    // pass. Posted, never run inline: this callback arrives on the daemon's
                    // binder thread. See handler.
                    requestMirrorPass(generation, "service bound")
                }

                override fun onServiceDied(s: XposedService) {
                    handler.removeCallbacks(timeoutRunnable)
                    state = State.DISCONNECTED
                    service = null
                    remotePrefs = null
                    AppHelper.remotePrefs = null
                    AppHelper.moduleActive = false
                    // Ends the generation, which is what makes every queued pass and the
                    // pending retry from this connection no-ops when they run.
                    mirrorState.onUnbind()
                    AppHelper.log(LOG_TAG, "service died")
                    try {
                        appPrefs?.unregisterOnSharedPreferenceChangeListener(prefsChanged)
                    } catch (t: Throwable) {
                        FatalErrors.unwrapAndRethrowIfFatal(t)
                    }
                }
            })
        } catch (t: Throwable) {
            FatalErrors.unwrapAndRethrowIfFatal(t)
            handler.removeCallbacks(timeoutRunnable)
            state = State.DISCONNECTED
            AppHelper.moduleActive = false
            AppHelper.log(LOG_TAG, "registerListener threw, giving up: $t")
        }
    }
}
