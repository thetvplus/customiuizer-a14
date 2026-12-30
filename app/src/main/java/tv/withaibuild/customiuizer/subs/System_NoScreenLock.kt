package tv.withaibuild.customiuizer.subs

import android.Manifest
import android.os.Bundle
import android.content.pm.PackageManager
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
    private val wifiPermission = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        afterPermission(Manifest.permission.ACCESS_FINE_LOCATION, ::openWifiNetworks)
    }
    private val bluetoothPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        afterPermission(Manifest.permission.BLUETOOTH_CONNECT, ::openBtNetworks)
    }

    private fun afterPermission(permission: String, open: () -> Unit) {
        if (!isAdded || view == null || parentFragmentManager.isStateSaved) return
        if (requireContext().checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED) open()
        else Toast.makeText(requireContext(), if (shouldShowRequestPermissionRationale(permission))
            R.string.permission_scan else R.string.permission_permanent, Toast.LENGTH_LONG).show()
    }

    override fun onViewCreated(view: android.view.View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        val noScreenLock = AppHelper.getStringOfAppPrefs("pref_key_system_noscreenlock", "1")
        findPreference<Preference>("pref_key_system_noscreenlock_wifi")?.isEnabled = noScreenLock == "3"
        findPreference<Preference>("pref_key_system_noscreenlock_bt")?.isEnabled = noScreenLock == "3"
        findPreference<Preference>("pref_key_system_noscreenlock")?.setOnPreferenceChangeListener { preference, newValue ->
            val selected = syncPendingListSelection(preference, newValue)
            findPreference<Preference>("pref_key_system_noscreenlock_wifi")?.isEnabled = selected == "3"
            findPreference<Preference>("pref_key_system_noscreenlock_bt")?.isEnabled = selected == "3"
            true
        }

        findPreference<Preference>("pref_key_system_noscreenlock_wifi")?.setOnPreferenceClickListener {
            if (!WifiNetworkAccess.canReadCurrent(requireContext())) {
                wifiPermission.launch(WifiNetworkAccess.foregroundPermissions())
                return@setOnPreferenceClickListener true
            }
            openWifiNetworks()
            true
        }

        findPreference<Preference>("pref_key_system_noscreenlock_bt")?.setOnPreferenceClickListener {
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
        val args = Bundle().apply { putString("key", "pref_key_system_noscreenlock_wifi") }
        openSubFragment(WiFiList(), args, AppHelper.SettingsType.Edit, AppHelper.ActionBarType.HomeUp, R.string.wifi_networks, R.id.prefs_wifi_networks)
    }

    private fun openBtNetworks() {
        val args = Bundle().apply { putString("key", "pref_key_system_noscreenlock_bt") }
        openSubFragment(BTList(), args, AppHelper.SettingsType.Edit, AppHelper.ActionBarType.HomeUp, R.string.bt_devices, R.id.prefs_bt_networks)
    }
}
