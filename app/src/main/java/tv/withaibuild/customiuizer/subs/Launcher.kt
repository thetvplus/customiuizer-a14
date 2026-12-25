package tv.withaibuild.customiuizer.subs

import android.os.Bundle
import androidx.preference.Preference
import androidx.preference.ListPreference
import androidx.preference.TwoStatePreference
import tv.withaibuild.customiuizer.R
import tv.withaibuild.customiuizer.SubFragment
import tv.withaibuild.customiuizer.prefs.SeekBarPreference
import tv.withaibuild.customiuizer.utils.AppHelper

class Launcher : SubFragment() {

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        super.onCreatePreferences(savedInstanceState, rootKey)
        selectSub()
    }

    override fun onViewCreated(view: android.view.View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        when (sub) {
            "pref_key_launcher_cat_dock" -> {
                val fullWidth = findPreference<TwoStatePreference>("pref_key_launcher_dock_background_full_width")
                fun updateDockStyle(full: Boolean) {
                    for (suffix in listOf("radius", "inset", "shrink"))
                        findPreference<Preference>("pref_key_launcher_dock_background_$suffix")?.isVisible = !full
                }
                updateDockStyle(fullWidth?.isChecked == true)
                fullWidth?.setOnPreferenceChangeListener { _, value -> updateDockStyle(value == true); true }
                findPreference<ListPreference>("pref_key_launcher_dock_background_material")?.let { material ->
                    if (material.value !in material.entryValues) material.value = "0"
                }
            }
            "pref_key_launcher_cat_folders" -> {
                val folderCols = findPreference<SeekBarPreference>("pref_key_launcher_folder_cols")
                findPreference<Preference>("pref_key_launcher_folderwidth")?.isEnabled = AppHelper.getIntOfAppPrefs("pref_key_launcher_folder_cols", 1) > 1
                findPreference<Preference>("pref_key_launcher_folderspace")?.isEnabled = AppHelper.getIntOfAppPrefs("pref_key_launcher_folder_cols", 1) > 3
                folderCols?.setOnValueChangeListener(commit = { value ->
                    findPreference<Preference>("pref_key_launcher_folderwidth")?.isEnabled = value > 1
                    findPreference<Preference>("pref_key_launcher_folderspace")?.isEnabled = value > 3
                })
            }
            "pref_key_launcher_cat_gestures" -> {
                findPreference<Preference>("pref_key_launcher_swipedown")?.setOnPreferenceClickListener(openLauncherActions)
                findPreference<Preference>("pref_key_launcher_swipedown2")?.setOnPreferenceClickListener(openLauncherActions)
                findPreference<Preference>("pref_key_launcher_swipeup")?.setOnPreferenceClickListener(openLauncherActions)
                findPreference<Preference>("pref_key_launcher_swipeup2")?.setOnPreferenceClickListener(openLauncherActions)
                findPreference<Preference>("pref_key_launcher_swiperight")?.setOnPreferenceClickListener(openLauncherActions)
                findPreference<Preference>("pref_key_launcher_swipeleft")?.setOnPreferenceClickListener(openLauncherActions)
                findPreference<Preference>("pref_key_launcher_shake")?.setOnPreferenceClickListener(openLauncherActions)
                findPreference<Preference>("pref_key_launcher_doubletap")?.setOnPreferenceClickListener(openLauncherActions)
                findPreference<Preference>("pref_key_launcher_pinch")?.setOnPreferenceClickListener(openLauncherActions)
                findPreference<Preference>("pref_key_launcher_spread")?.setOnPreferenceClickListener(openLauncherActions)
            }
            "pref_key_launcher_cat_privacyapps" -> findPreference<Preference>("pref_key_launcher_privacyapps_list")?.setOnPreferenceClickListener {
                openAppSelector(Bundle().apply { putBoolean("privacy", true) })
            }
            "pref_key_launcher_cat_titles" -> findPreference<Preference>("pref_key_launcher_renameapps_list")?.setOnPreferenceClickListener { pref ->
                openAppSelector(Bundle().apply {
                    putString("key", pref.key)
                    putBoolean("custom_titles", true)
                }, R.string.launcher_renameapps_list_title)
            }
        }
    }
}
