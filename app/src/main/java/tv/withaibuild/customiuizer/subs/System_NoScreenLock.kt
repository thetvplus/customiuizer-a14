package tv.withaibuild.customiuizer.subs

import android.Manifest
import android.content.pm.PackageManager
import android.location.LocationManager
import android.os.Bundle
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.preference.Preference
import tv.withaibuild.customiuizer.R
import tv.withaibuild.customiuizer.SubFragment
import tv.withaibuild.customiuizer.prefs.ListPreferenceEx
import tv.withaibuild.customiuizer.utils.AppHelper
import tv.withaibuild.customiuizer.utils.Helpers
import tv.withaibuild.customiuizer.utils.WifiNetworkAccess

class System_NoScreenLock : SubFragment() {
    private val wifiKey = "pref_key_system_noscreenlock_wifi"
    private val bluetoothKey = "pref_key_system_noscreenlock_bt"
    private val wifiPermission = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        afterPermission(wifiKey, ::openWifiNetworks)
    }
    private val bluetoothPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        afterPermission(bluetoothKey, ::openBtNetworks)
    }

    private fun afterPermission(key: String, open: () -> Unit) {
        if (!isAdded || view == null || parentFragmentManager.isStateSaved) return
        val context = requireContext()
        val missing = when {
            key == wifiKey -> WifiNetworkAccess.missingCurrentPermission(context)
            context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED ->
                Manifest.permission.BLUETOOTH_CONNECT
            else -> null
        }
        // Saved trust stays removable. Precise location alone also permits scans with Location on.
        if (missing == null || AppHelper.getStringSetOfAppPrefs(key, emptySet()).isNotEmpty() ||
            (missing == Manifest.permission.NEARBY_WIFI_DEVICES && context.getSystemService(LocationManager::class.java).isLocationEnabled)
        ) return open()
        Toast.makeText(context, if (shouldShowRequestPermissionRationale(missing))
            R.string.permission_scan else R.string.permission_permanent, Toast.LENGTH_LONG).show()
    }

    override fun onViewCreated(view: android.view.View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        val noScreenLock = AppHelper.getStringOfAppPrefs("pref_key_system_noscreenlock", "1")
        findPreference<Preference>(wifiKey)?.isEnabled = noScreenLock == "3"
        findPreference<Preference>(bluetoothKey)?.isEnabled = noScreenLock == "3"
        findPreference<Preference>("pref_key_system_noscreenlock")?.setOnPreferenceChangeListener { preference, newValue ->
            val selected = syncPendingListSelection(preference, newValue)
            findPreference<Preference>(wifiKey)?.isEnabled = selected == "3"
            findPreference<Preference>(bluetoothKey)?.isEnabled = selected == "3"
            true
        }

        findPreference<Preference>(wifiKey)?.setOnPreferenceClickListener {
            if (!WifiNetworkAccess.canReadCurrent(requireContext())) {
                wifiPermission.launch(WifiNetworkAccess.foregroundPermissions())
                return@setOnPreferenceClickListener true
            }
            openWifiNetworks()
            true
        }

        findPreference<Preference>(bluetoothKey)?.setOnPreferenceClickListener {
            if (requireContext().checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
                bluetoothPermission.launch(Manifest.permission.BLUETOOTH_CONNECT)
                return@setOnPreferenceClickListener true
            }
            openBtNetworks()
            true
        }

        if (Helpers.isDeviceEncrypted(context)) {
            val req = findPreference<ListPreferenceEx>("pref_key_system_noscreenlock_req")
            req?.setValue("3")
            req?.isEnabled = false
        }
    }

    private fun openWifiNetworks() {
        val args = Bundle().apply { putString("key", wifiKey) }
        openSubFragment(WiFiList(), args, AppHelper.SettingsType.Edit, AppHelper.ActionBarType.HomeUp, R.string.wifi_networks, R.id.prefs_wifi_networks)
    }

    private fun openBtNetworks() {
        val args = Bundle().apply { putString("key", bluetoothKey) }
        openSubFragment(BTList(), args, AppHelper.SettingsType.Edit, AppHelper.ActionBarType.HomeUp, R.string.bt_devices, R.id.prefs_bt_networks)
    }
}
