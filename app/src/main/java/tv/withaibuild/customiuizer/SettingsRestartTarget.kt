package tv.withaibuild.customiuizer

private const val PROCESS_NOT_RUNNING = 64

internal enum class SettingsRestartTarget(val command: String, val success: Int, val failure: Int) {
    LAUNCHER("am force-stop com.miui.home", R.string.restart_launcher_done, R.string.restart_launcher_failed),
    SYSTEM_UI(
        // pidof supplies the arguments inside the same shell. su diagnostics never become PID arguments.
        "pids=\$(pidof com.android.systemui) && [ -n \"\$pids\" ] || exit $PROCESS_NOT_RUNNING\nkill -9 \$pids",
        R.string.restart_systemui_done,
        R.string.restart_systemui_failed
    ),
    SECURITY_CENTER("am force-stop com.miui.securitycenter", R.string.restart_securitycenter_done, R.string.restart_securitycenter_failed);

    fun missingProcess(exitCode: Int): Boolean = this == SYSTEM_UI && exitCode == PROCESS_NOT_RUNNING
}
