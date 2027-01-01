package tv.withaibuild.customiuizer.mods.utils.gesture

import android.content.Context
import android.media.AudioManager
import android.view.View
import android.util.Log
import tv.withaibuild.customiuizer.utils.HookUtils
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method

/**
 * Launcher for the action chosen at gesture DOWN time.
 *
 * This keeps [StatusBarGestureEffectExecutor] testable on the JVM: the production
 * launcher is injected in the constructor, while tests can inject a recorder.
 */
fun interface GestureActionLauncher {
    fun launch(context: Any?, key: String, action: Int, skipLock: Boolean): Boolean
}

private const val TAG = "StatusBarGestureEffectExecutor"

/** Executes status bar and control center commands without retaining a View or a plugin loader. */
class StatusBarGestureEffectExecutor(
    private val actionLauncher: GestureActionLauncher = DefaultGestureActionLauncher(),
) : GestureEffectExecutor {

    /**
     * Volume flags mirror the legacy GlobalActions implementation:
     * FLAG_FROM_KEY, SHOW_UI, ALLOW_RINGER_MODES, PLAY_SOUND and VIBRATE.
     */
    internal companion object {
        const val VOLUME_FLAGS = (1 shl 12) or
            AudioManager.FLAG_SHOW_UI or
            AudioManager.FLAG_ALLOW_RINGER_MODES or
            AudioManager.FLAG_PLAY_SOUND or
            AudioManager.FLAG_VIBRATE
    }

    private class Preview(val ownerId: Int, var ratio: Float)
    private val previews = mutableMapOf<Int, Preview>()
    // An older gesture can end after its replacement has already committed or cancelled.
    // Keep only displaced owners until they write again, reset or detach.
    private val displaced = HashSet<Int>()

    override fun execute(
        commands: List<GestureCommand>,
        dependencies: GestureDependencies,
        config: GestureConfig,
        context: Any?,
    ) {
        if (commands.isEmpty()) return
        val ctx = when (context) {
            is View -> context.context
            is Context -> context
            else -> null
        }

        val audioManager = dependencies.audioManager as? AudioManager

        for (command in commands) {
            when (command) {
                is GestureCommand.ApplyTemporaryBrightness -> {
                    if (!command.ratio.isFinite()) continue
                    val preview = previews[dependencies.displayId]
                    if (preview != null && preview.ownerId == dependencies.ownerId &&
                        kotlin.math.abs(command.ratio - preview.ratio) < 0.0001f
                    ) continue
                    if (setTemporary(dependencies, command.ratio)) {
                        if (preview != null && preview.ownerId == dependencies.ownerId) {
                            preview.ratio = command.ratio
                        } else {
                            if (preview != null) displaced.add(preview.ownerId)
                            if (displaced.isNotEmpty()) displaced.remove(dependencies.ownerId)
                            previews[dependencies.displayId] = Preview(dependencies.ownerId, command.ratio)
                        }
                    }
                }
                is GestureCommand.CommitBrightness -> {
                    val preview = previews[dependencies.displayId]
                    if (preview != null && preview.ownerId != dependencies.ownerId) continue
                    if (preview == null && displaced.isNotEmpty() && dependencies.ownerId in displaced) continue
                    val committed = invokePrepared(
                        dependencies.setBrightnessMethod,
                        dependencies.displayManager,
                        dependencies.displayId,
                        command.ratio,
                    )
                    if (committed) previews.remove(dependencies.displayId)
                }
                is GestureCommand.AdjustVolume -> {
                    if (audioManager != null) {
                        val direction = if (command.raise) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER
                        @Suppress("WrongConstant")
                        audioManager.adjustVolume(direction, VOLUME_FLAGS)
                    }
                }
                is GestureCommand.TriggerDoubleTap -> {
                    val actionId = command.actionId
                    if (actionId > 1) {
                        val key = when (command.position) {
                            DoubleTapPosition.LEFT -> "system_statusbarcontrols_dt_left"
                            DoubleTapPosition.CENTER -> "system_statusbarcontrols_dt"
                            DoubleTapPosition.RIGHT -> "system_statusbarcontrols_dt_right"
                        }
                        actionLauncher.launch(ctx, key, actionId, false)
                    }
                }
                is GestureCommand.TriggerLongPress -> {
                    if (ctx != null && config.longPressVibrate) {
                        HookUtils.performStrongVibration(ctx, config.ignoreVibrateOff)
                    }
                    val actionId = command.actionId
                    if (actionId > 1) {
                        actionLauncher.launch(ctx, "system_statusbarcontrols_longpress", actionId, false)
                    }
                }
                GestureCommand.Reset -> {
                    if (displaced.isNotEmpty()) displaced.remove(dependencies.ownerId)
                    if (previews[dependencies.displayId]?.ownerId == dependencies.ownerId) {
                        // MiuiBrightnessController releases an unchanged preview with NaN.
                        previews.remove(dependencies.displayId)
                        setTemporary(dependencies, Float.NaN)
                    }
                }
                GestureCommand.BeginTracking, GestureCommand.PassThrough -> Unit
            }
        }
    }

    private fun setTemporary(deps: GestureDependencies, ratio: Float): Boolean =
        invokePrepared(deps.setTemporaryBrightnessMethod, deps.displayManager, deps.displayId, ratio)

    /**
     * Calls a pre-resolved [Method] and re-throws any fatal error, including fatal errors
     * wrapped in [InvocationTargetException]. Non-fatal reflection failures are logged and
     * treated as a no-op so the gesture session is not torn down by a ROM method that
     * throws a recoverable error.
     */
    private fun invokePrepared(method: Method?, receiver: Any?, vararg args: Any?): Boolean {
        if (method == null) return false
        return try {
            method.invoke(receiver, *args)
            true
        } catch (err: Throwable) {
            when (err) {
                is OutOfMemoryError, is ThreadDeath, is VirtualMachineError -> throw err
                is InvocationTargetException -> when (val cause = err.targetException) {
                    is OutOfMemoryError, is ThreadDeath, is VirtualMachineError -> throw cause
                    else -> {
                        Log.e(TAG, "invokePrepared failed", err)
                        false
                    }
                }
                else -> {
                    Log.e(TAG, "invokePrepared failed", err)
                    false
                }
            }
        }
    }
}
