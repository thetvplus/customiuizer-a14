package tv.withaibuild.customiuizer.subs

import android.app.UiModeManager
import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.database.ContentObserver
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.InputType
import android.util.DisplayMetrics
import android.view.Display
import android.widget.EditText
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.preference.Preference
import tv.withaibuild.customiuizer.R
import tv.withaibuild.customiuizer.mods.GlobalActions
import tv.withaibuild.customiuizer.mods.utils.ModuleHelper
import tv.withaibuild.customiuizer.prefs.CheckBoxPreferenceEx
import tv.withaibuild.customiuizer.prefs.ScreenDisplay
import kotlin.math.roundToInt

private const val WIDTH = "pref_key_system_smallest_width"
private const val CONTRAST = "pref_key_system_contrast"
private const val SPEED = "pref_key_system_show_network_speed"

// The module can be open in a floating window or on another display. The setting
// always describes the full built-in default display, as does the density write.
@Suppress("DEPRECATION") // Read the logical display independently of the settings window.
private fun defaultDisplaySize(context: Context): Pair<Int, Int> {
    val display = context.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)
    val metrics = DisplayMetrics()
    display.getRealMetrics(metrics)
    return minOf(metrics.widthPixels, metrics.heightPixels) to metrics.densityDpi
}

internal fun System.refreshScreenDisplay() {
    val context = requireContext()
    val (size, dpi) = defaultDisplaySize(context)
    findPreference<Preference>(WIDTH)?.summary = getString(R.string.system_smallest_width_value, ScreenDisplay.widthDp(size, dpi), dpi)
    val contrast = context.getSystemService(UiModeManager::class.java).contrast
    val labels = resources.getStringArray(R.array.system_contrast_levels)
    findPreference<Preference>(CONTRAST)?.summary = labels[(contrast.coerceIn(0f, 1f) * 2).roundToInt()]
}

internal fun System.bindScreenDisplay() {
    findPreference<Preference>(WIDTH)?.setOnPreferenceClickListener {
        val (size, dpi) = defaultDisplaySize(requireContext())
        val current = ScreenDisplay.widthDp(size, dpi)
        val input = EditText(requireContext()).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            setSingleLine()
            setText(current.toString())
            selectAll()
        }
        val dialog = AlertDialog.Builder(requireContext()).setTitle(it.title).setView(input)
            .setPositiveButton(android.R.string.ok, null)
            .setNegativeButton(android.R.string.cancel, null)
            .setNeutralButton(R.string.array_default) { _, _ ->
                writeDisplaySetting(ScreenDisplay.SET_WIDTH, ScreenDisplay.RESET_WIDTH)
            }.show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val width = input.text.toString().toIntOrNull()
            val range = ScreenDisplay.allowedWidths(size)
            if (width == null || width !in range) {
                input.error = getString(R.string.system_smallest_width_range, range.first, range.last)
            } else {
                dialog.dismiss()
                if (width != current) writeDisplaySetting(ScreenDisplay.SET_WIDTH, width)
            }
        }
        true
    }
    findPreference<Preference>(CONTRAST)?.setOnPreferenceClickListener {
        try {
            startActivity(Intent(ScreenDisplay.SHOW_CONTRAST).setPackage("com.android.systemui"))
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(requireContext(), R.string.system_contrast_unavailable, Toast.LENGTH_LONG).show()
        }
        true
    }
}

internal fun System.bindNetworkSpeedSwitch() {
    val switch = findPreference<CheckBoxPreferenceEx>(SPEED) ?: return
    val resolver = requireContext().contentResolver
    fun refresh() {
        switch.isChecked = Settings.System.getInt(resolver, ScreenDisplay.NETWORK_SPEED, 0) != 0
    }
    viewLifecycleOwner.lifecycle.addObserver(object : DefaultLifecycleObserver {
        private val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) = refresh()
        }

        override fun onStart(owner: LifecycleOwner) {
            resolver.registerContentObserver(Settings.System.getUriFor(ScreenDisplay.NETWORK_SPEED), false, observer)
            refresh()
        }

        override fun onStop(owner: LifecycleOwner) = resolver.unregisterContentObserver(observer)
    })
    switch.setOnPreferenceChangeListener { pref, checked ->
        pref.isEnabled = false
        writeDisplaySetting(ScreenDisplay.SET_NETWORK_SPEED, if (checked == true) 1 else 0) {
            pref.isEnabled = true
            refresh()
        }
        false // Only the ROM's confirmed value drives this switch.
    }
}

private fun System.writeDisplaySetting(action: String, value: Int, onResult: () -> Unit = {}) {
    val context = requireContext()
    val intent = Intent(action).setPackage("android").putExtra(ScreenDisplay.VALUE, value)
    fun finish(code: Int) {
        if (code != GlobalActions.ACTION_HANDLED) {
            val message = if (code == GlobalActions.ACTION_UNHANDLED) R.string.animation_scale_bridge_unavailable
                else R.string.system_display_write_failed
            Toast.makeText(context, message, Toast.LENGTH_LONG).show()
        }
        if (view != null) onResult()
    }
    val result = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent?) = finish(resultCode)
    }
    try {
        ModuleHelper.sendOrderedBroadcastWithIdentity(context, intent, null, result, null, GlobalActions.ACTION_UNHANDLED)
    } catch (_: SecurityException) {
        finish(GlobalActions.ACTION_FAILED)
    }
}
