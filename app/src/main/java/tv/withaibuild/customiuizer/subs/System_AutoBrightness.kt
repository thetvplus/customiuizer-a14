package tv.withaibuild.customiuizer.subs

import android.os.Bundle
import tv.withaibuild.customiuizer.SubFragment
import tv.withaibuild.customiuizer.prefs.SeekBarPreference

class System_AutoBrightness : SubFragment() {

    override fun onViewCreated(view: android.view.View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val min = findPreference<SeekBarPreference>("pref_key_system_autobrightness_min") ?: return
        val max = findPreference<SeekBarPreference>("pref_key_system_autobrightness_max") ?: return
        bindBrightnessRange(min, max)
    }
}

internal fun bindBrightnessRange(min: SeekBarPreference, max: SeekBarPreference) {
    max.setMinValue(min.getValue() + 1)
    // Always preview from the last committed ceiling, even after crossing it and dragging back.
    var ceiling = max.getValue()
    max.setOnValueChangeListener(commit = { ceiling = it })
    min.setOnValueChangeListener(
        preview = { value -> max.setMinValue(value + 1, ceiling) },
        commit = { value ->
            if (ceiling <= value) {
                ceiling = value + 1
                max.setValue(ceiling, true)
            }
        },
    )
}
