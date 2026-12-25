package tv.withaibuild.customiuizer.subs

import android.os.Bundle
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.lifecycleScope
import androidx.preference.ListPreference
import androidx.preference.Preference
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import tv.withaibuild.customiuizer.R
import tv.withaibuild.customiuizer.SubFragment
import tv.withaibuild.customiuizer.utils.AppHelper
import tv.withaibuild.customiuizer.utils.GetPathUtils

class System_ScreenshotConfig : SubFragment() {

    private val chooseDirectory = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri == null) return@registerForActivityResult
        val app = requireContext().applicationContext
        lifecycleScope.launch {
            val directory = withContext(Dispatchers.IO) {
                GetPathUtils.getDirectoryPathFromUri(app, uri)?.takeIf { GetPathUtils.imageLocation(app, it) != null }
            }
            if (!isAdded) return@launch
            if (directory == null) {
                Toast.makeText(app, R.string.screenshot_directory_invalid, Toast.LENGTH_LONG).show()
            } else {
                AppHelper.appPrefs?.edit()?.putString("pref_key_system_screenshot_mypath", directory)?.apply()
                findPreference<Preference>("pref_key_system_screenshot_mypath")?.summary = directory
            }
        }
    }

    override fun onViewCreated(view: android.view.View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        val format = findPreference<ListPreference>("pref_key_system_screenshot_format")
        val quality = findPreference<Preference>("pref_key_system_screenshot_quality")
        fun updateQuality(value: String?) {
            quality?.isEnabled = value == "2" || value == "4"
        }
        updateQuality(format?.value)
        format?.setOnPreferenceChangeListener { preference, newValue ->
            updateQuality(syncPendingListSelection(preference, newValue))
            true
        }

        val path = findPreference<ListPreference>("pref_key_system_screenshot_path")
        val directory = findPreference<Preference>("pref_key_system_screenshot_mypath")
        directory?.isEnabled = path?.value == "4"
        directory?.summary = AppHelper.getStringOfAppPrefs("pref_key_system_screenshot_mypath", "")
        path?.setOnPreferenceChangeListener { preference, newValue ->
            directory?.isEnabled = syncPendingListSelection(preference, newValue) == "4"
            true
        }
        directory?.setOnPreferenceClickListener {
            chooseDirectory.launch(null)
            true
        }
    }
}
