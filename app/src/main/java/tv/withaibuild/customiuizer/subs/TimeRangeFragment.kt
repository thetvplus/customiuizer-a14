package tv.withaibuild.customiuizer.subs

import android.app.TimePickerDialog
import android.os.Bundle
import android.text.format.DateFormat
import android.view.View
import tv.withaibuild.customiuizer.MainActivity
import tv.withaibuild.customiuizer.R
import tv.withaibuild.customiuizer.SubFragment
import tv.withaibuild.customiuizer.prefs.PreferenceEx
import tv.withaibuild.customiuizer.utils.AppHelper
import java.util.Calendar

abstract class TimeRangeFragment(private val prefix: String) : SubFragment() {
    private var picker: TimePickerDialog? = null

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val format = DateFormat.getTimeFormat(view.context)
        val time = Calendar.getInstance()
        fun bind(key: String) {
            val row = findPreference<PreferenceEx>(key) ?: return
            // Both hooks use midnight for each unset endpoint. Opening the page must not persist it.
            var hour = AppHelper.getIntOfAppPrefs(key + "_hour", 0)
            var minute = AppHelper.getIntOfAppPrefs(key + "_minute", 0)
            fun updateSummary() {
                time.set(Calendar.HOUR_OF_DAY, hour)
                time.set(Calendar.MINUTE, minute)
                row.setCustomSummary(format.format(time.time))
            }
            updateSummary()
            row.setOnPreferenceClickListener {
                if (picker != null) return@setOnPreferenceClickListener true
                val context = requireContext()
                val style = if ((activity as? MainActivity)?.vintage == true) R.style.VintageDialog else 0
                val dialog = TimePickerDialog(context, style, { _, h, m ->
                    if (hour == h && minute == m) return@TimePickerDialog
                    val prefs = AppHelper.appPrefs ?: return@TimePickerDialog
                    prefs.edit().putInt(key + "_hour", h).putInt(key + "_minute", m).apply()
                    hour = h
                    minute = m
                    updateSummary()
                }, hour, minute, DateFormat.is24HourFormat(context))
                dialog.setOnDismissListener { if (picker === dialog) picker = null }
                picker = dialog
                dialog.show()
                true
            }
        }
        bind(prefix + "start")
        bind(prefix + "end")
    }

    override fun onDestroyView() {
        picker?.dismiss()
        picker = null
        super.onDestroyView()
    }
}
