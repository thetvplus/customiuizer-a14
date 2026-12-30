package tv.withaibuild.customiuizer.subs

import android.app.BroadcastOptions
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.VpnService
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS
import android.text.InputType
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.lifecycle.lifecycleScope
import androidx.preference.ListPreference
import androidx.preference.MultiSelectListPreference
import androidx.preference.Preference
import androidx.preference.PreferenceCategory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import tv.withaibuild.customiuizer.MainActivity
import tv.withaibuild.customiuizer.R
import tv.withaibuild.customiuizer.SubFragment
import tv.withaibuild.customiuizer.mods.utils.FatalErrors
import tv.withaibuild.customiuizer.prefs.PreferenceEx
import tv.withaibuild.customiuizer.utils.AppHelper
import tv.withaibuild.customiuizer.utils.WifiAutomaticSettings
import tv.withaibuild.customiuizer.utils.WifiAutomaticSettings.Identity
import tv.withaibuild.customiuizer.utils.WifiNetworkAccess
import tv.withaibuild.customiuizer.utils.VpnAutoSwitchSettings as Settings
import java.lang.ref.WeakReference
import java.util.Locale

class System_VpnAutoSwitch : SubFragment() {
    private val handler = Handler(Looper.getMainLooper())
    private var generation = 0
    private var timeout: Runnable? = null
    private var wifiDialog: AlertDialog? = null
    private val currentWifi = CurrentWifiRequest()
    private val wifiPermission = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (isAdded && view != null && !parentFragmentManager.isStateSaved) addCurrentWifi()
    }

    override fun onViewCreated(view: android.view.View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        for (key in listOf("client", "profile")) findPreference<ListPreference>("pref_key_system_vpnauto_$key")?.apply {
            entries = emptyArray<CharSequence>()
            entryValues = emptyArray<CharSequence>()
            isEnabled = false
        }
        findPreference<Preference>("pref_key_system_vpnauto_apps")?.onPreferenceClickListener = openAppsEdit
        findPreference<Preference>("pref_key_system_vpnauto_current")?.setOnPreferenceClickListener {
            if (WifiNetworkAccess.canReadCurrent(requireContext())) addCurrentWifi()
            else wifiPermission.launch(WifiNetworkAccess.foregroundPermissions())
            true
        }
        findPreference<Preference>("pref_key_system_vpnauto_add")?.setOnPreferenceClickListener { editWifi(); true }
        findPreference<Preference>("pref_key_system_vpnauto_location")?.setOnPreferenceClickListener {
            startActivity(Intent(ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + requireContext().packageName)))
            true
        }
        showNetworks()
        findPreference<Preference>("pref_key_system_vpnauto_kind")?.setOnPreferenceChangeListener { preference, value ->
            visibility(syncPendingListSelection(preference, value))
            true
        }
        visibility(AppHelper.getStringOfAppPrefs("pref_key_system_vpnauto_kind", "app"))
        val ctx = requireContext().applicationContext
        viewLifecycleOwner.lifecycleScope.launch {
            val clients = withContext(Dispatchers.IO) {
                try {
                    val pm = ctx.packageManager
                    pm.queryIntentServices(Intent(VpnService.SERVICE_INTERFACE), PackageManager.GET_META_DATA)
                    .mapNotNull { it.serviceInfo }.filter { it.enabled && it.permission == "android.permission.BIND_VPN_SERVICE" }
                    .distinctBy { it.packageName }.take(128)
                    .map { it.packageName to it.applicationInfo.loadLabel(pm).toString().take(120) }
                        .sortedBy { it.second.lowercase() }
                } catch (error: Throwable) {
                    FatalErrors.unwrapAndRethrowIfFatal(error)
                    if (error is CancellationException) throw error
                    error.printStackTrace()
                    emptyList()
                }
            }
            val labelCounts = clients.groupingBy { it.second }.eachCount()
            findPreference<ListPreference>("pref_key_system_vpnauto_client")?.apply {
                entryValues = clients.map { it.first }.toTypedArray()
                entries = clients.map { (pkg, label) -> if (labelCounts[label] == 1) label else "$label ($pkg)" }.toTypedArray()
                isEnabled = clients.isNotEmpty()
            }
        }
    }

    override fun onResume() {
        super.onResume()
        requestOptions()
    }

    override fun onPause() {
        currentWifi.cancel()
        generation++
        timeout?.let(handler::removeCallbacks)
        timeout = null
        super.onPause()
    }

    private fun visibility(kind: String?) {
        findPreference<Preference>("pref_key_system_vpnauto_client")?.isVisible = kind != "system"
        findPreference<Preference>("pref_key_system_vpnauto_profile")?.isVisible = kind == "system"
    }

    private val savedNetworks get() = requireNotNull(
        findPreference<MultiSelectListPreference>("pref_key_system_vpnauto_exclude_networks"))

    private fun Identity.displayName() = if (binary) getString(R.string.system_vpnauto_hex_ssid, ssid) else ssid

    private fun showNetworks() {
        val networks = Settings.NetworkRules.decode(savedNetworks.values)
        val list = requireNotNull(findPreference<PreferenceCategory>("pref_key_system_vpnauto_wifi_list"))
        list.removeAll()
        list.isVisible = networks.isNotEmpty()
        for (network in networks.sortedWith(compareBy({ it.ssid }, { it.bssid }))) {
            list.addPreference(PreferenceEx(requireContext(), null).apply {
                isPersistent = false
                title = network.displayName()
                summary = network.bssid
                setOnPreferenceClickListener { editWifi(existing = network); true }
            })
        }
        for (key in listOf("add", "current")) findPreference<Preference>("pref_key_system_vpnauto_$key")?.isEnabled =
            networks.size < WifiAutomaticSettings.MAX_RULES
    }

    private fun saveWifi(existing: Identity?, replacement: Identity?) {
        val networks = Settings.NetworkRules.decode(savedNetworks.values).toMutableSet()
        if (existing != null) networks.remove(existing)
        if (replacement != null) networks.add(replacement)
        if (networks.size > WifiAutomaticSettings.MAX_RULES) return
        savedNetworks.values = networks.mapTo(mutableSetOf(), Settings.NetworkRules::encode)
        showNetworks()
    }

    private fun addCurrentWifi() {
        currentWifi.read(requireContext()) { current ->
            if (current != null) editWifi(current = current)
            else wifiDialog = AlertDialog.Builder(requireContext()).setMessage(R.string.wifiauto_unavailable)
                .setPositiveButton(android.R.string.ok, null).show()
        }
    }

    private fun editWifi(existing: Identity? = null, current: Identity? = null) {
        currentWifi.cancel()
        val builder = AlertDialog.Builder(requireContext())
        val ctx = if ((activity as? MainActivity)?.vintage == true) builder.context else requireContext()
        val layout = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (20 * resources.displayMetrics.density).toInt()
            setPadding(pad, pad / 2, pad, pad)
        }
        fun field(label: Int, value: String?, name: String): EditText {
            layout.addView(TextView(ctx).apply { setText(label) })
            return EditText(ctx).apply {
                tag = name
                setSingleLine(true)
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                setText(value)
                layout.addView(this)
            }
        }
        val network = existing ?: current
        val binary = network?.binary == true
        val ssid = field(R.string.wifiauto_ssid, network?.displayName(), "ssid").apply { isEnabled = !binary }
        val bssid = field(R.string.wifiauto_bssid, existing?.bssid, "bssid")
        current?.bssid?.let { address ->
            layout.addView(Button(ctx).apply { text = address; setOnClickListener { bssid.setText(address) } })
        }
        builder.setTitle(R.string.wifiauto_edit).setMessage(R.string.system_vpnauto_wifi_summary)
            .setView(ScrollView(ctx).apply { addView(layout) })
            .setNegativeButton(android.R.string.cancel, null).setPositiveButton(android.R.string.ok, null)
        if (existing != null) builder.setNeutralButton(R.string.wifiauto_delete) { _, _ -> saveWifi(existing, null) }
        wifiDialog?.dismiss()
        wifiDialog = builder.create().also { dialog ->
            dialog.setOnShowListener {
                dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                    val name = if (binary) network.ssid else ssid.text.toString()
                    val address = bssid.text.toString().trim().lowercase(Locale.ROOT).ifEmpty { null }
                    when {
                        !binary && !WifiAutomaticSettings.validSsid(name) -> ssid.error = getString(R.string.wifiauto_invalid)
                        address != null && !WifiAutomaticSettings.validBssid(address) -> bssid.error = getString(R.string.wifiauto_invalid)
                        else -> {
                            saveWifi(existing, Identity(name, address, binary))
                            dialog.dismiss()
                        }
                    }
                }
            }
            dialog.show()
        }
    }

    private fun requestOptions() {
        val ctx = context ?: return
        val expected = ++generation
        timeout?.let(handler::removeCallbacks)
        val weak = WeakReference(this)
        timeout = Runnable { weak.get()?.takeIf { it.generation == expected && it.view != null }?.showStatus("UNAVAILABLE") }
            .also { handler.postDelayed(it, 4_000) }
        val result = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                val fragment = weak.get()?.takeIf { it.generation == expected && it.view != null } ?: return
                fragment.timeout?.let(fragment.handler::removeCallbacks)
                fragment.timeout = null
                if (resultCode != -1) { fragment.showStatus("UNAVAILABLE"); return }
                val data = getResultExtras(false)
                val keys = data?.getStringArrayList("keys").orEmpty().take(128)
                val names = data?.getStringArrayList("names").orEmpty().take(128)
                fragment.findPreference<ListPreference>("pref_key_system_vpnauto_profile")?.apply {
                    entryValues = keys.toTypedArray()
                    entries = keys.indices.map { names.getOrElse(it) { keys[it] } }.toTypedArray()
                    isEnabled = keys.isNotEmpty()
                    summary = fragment.getString(if (keys.isEmpty()) R.string.system_vpnauto_no_profiles else R.string.system_vpnauto_profile_summary)
                }
                fragment.showStatus(data?.getString("status") ?: "UNAVAILABLE")
            }
        }
        val identity = BroadcastOptions.makeBasic().setShareIdentityEnabled(true).toBundle()
        try {
            ctx.sendOrderedBroadcast(Intent(Settings.OPTIONS).setPackage("android"), null, identity, result, handler, 0, null, null)
        } catch (error: Throwable) {
            FatalErrors.unwrapAndRethrowIfFatal(error)
            error.printStackTrace()
            timeout?.let(handler::removeCallbacks)
            timeout = null
            showStatus("UNAVAILABLE")
        }
    }

    private fun showStatus(value: String) {
        val resource = when (value) {
            "READY" -> R.string.system_vpnauto_ready
            "CONNECTING" -> R.string.system_vpnauto_connecting
            "OWNED" -> R.string.system_vpnauto_owned
            "EXISTING" -> R.string.system_vpnauto_existing
            "PROTECTED" -> R.string.system_vpnauto_protected
            "PAUSED" -> R.string.system_vpnauto_paused
            "EXCLUDED" -> R.string.system_vpnauto_excluded
            "WAITING_NETWORK" -> R.string.system_vpnauto_waiting_network
            "FAILED" -> R.string.system_vpnauto_failed
            "DISABLED" -> R.string.system_vpnauto_disabled
            "CONFIGURE" -> R.string.system_vpnauto_configure
            else -> R.string.system_vpnauto_unavailable
        }
        findPreference<Preference>("pref_key_system_vpnauto_status")?.setSummary(resource)
    }

    override fun onDestroyView() {
        currentWifi.cancel()
        wifiDialog?.dismiss()
        wifiDialog = null
        generation++
        timeout?.let(handler::removeCallbacks)
        timeout = null
        super.onDestroyView()
    }
}
