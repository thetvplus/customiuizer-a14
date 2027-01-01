package tv.withaibuild.customiuizer.subs

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import android.util.Pair
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import tv.withaibuild.customiuizer.ui.NetworkSelectionRow
import tv.withaibuild.customiuizer.ui.SettingsNetworkList
import tv.withaibuild.customiuizer.ui.networkSelectionRows
import tv.withaibuild.customiuizer.ui.settingsView
import android.widget.Toast
import android.bluetooth.BluetoothManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import tv.withaibuild.customiuizer.R
import tv.withaibuild.customiuizer.SubFragment
import tv.withaibuild.customiuizer.mods.GlobalActions
import tv.withaibuild.customiuizer.mods.utils.ModuleHelper
import tv.withaibuild.customiuizer.utils.AppHelper

class BTList : SubFragment() {

    private var key: String? = null
    private var rows by mutableStateOf<List<NetworkSelectionRow>>(emptyList())
    private var loading by mutableStateOf(false)
    private var addresses: MutableSet<String> = mutableSetOf()
    private var paired = emptyMap<String, Pair<String, String>>()
    private var deviceRead: Job? = null
    private var pendingDevices: List<BluetoothDevice>? = null

    private val handler = Handler(Looper.getMainLooper())
    private var receiverRegistered = false
    private val timeout = Runnable { loading = false }

    private fun canReadDevices() =
        requireContext().checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

    @SuppressLint("MissingPermission")
    private fun enabledAdapter(): BluetoothAdapter? = if (canReadDevices())
        requireContext().getSystemService(BluetoothManager::class.java)?.adapter?.takeIf { it.isEnabled }
    else null

    private val devicesReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (!receiverRegistered) return
            if (intent.action != GlobalActions.EVENT_PREFIX + "CACHEDDEVICESUPDATE") {
                refreshDevices()
                return
            }
            if (!ModuleHelper.isTrustedBroadcast(this, "com.android.systemui", rejectionResultCode = GlobalActions.ACTION_FAILED)) return
            val deviceList = intent.getParcelableArrayListExtra("device_list", BluetoothDevice::class.java)
            stopWaiting()
            refreshDevices(deviceList.orEmpty())
            if (isOrderedBroadcast) setResultCode(GlobalActions.ACTION_HANDLED)
        }
    }

    override fun onViewCreated(view: android.view.View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        key = requireArguments().getString("key")
        addresses = AppHelper.getStringSetOfAppPrefs(key, emptySet())

        if (enabledAdapter() == null && canReadDevices()) {
            Toast.makeText(requireActivity(), R.string.request_bt, Toast.LENGTH_SHORT).show()
        }
    }

    @SuppressLint("MissingPermission")
    private fun refreshDevices(devices: List<BluetoothDevice>? = null, manual: Boolean = false) {
        if (!receiverRegistered) return
        val adapter = enabledAdapter()
        if (adapter == null) {
            clearDevices()
            if (manual) {
                val message = if (canReadDevices()) R.string.request_bt else R.string.permission_permanent
                Toast.makeText(requireContext(), message, Toast.LENGTH_LONG).show()
            }
            return
        }
        if (devices != null) {
            pendingDevices = devices
        } else {
            val now = SystemClock.elapsedRealtime()
            if (!loading && lastRequest?.let { now - it in 0 until 10_000L } != true) {
                lastRequest = now
                val intent = Intent(GlobalActions.ACTION_PREFIX + "FetchCachedDevices").setPackage("com.android.systemui")
                loading = true
                handler.postDelayed(timeout, 12_000L)
                ModuleHelper.sendBroadcastWithIdentity(getValidContext(), intent)
            } else if (manual) return
        }

        // A bond event can arrive while the SystemUI reply is being read. Keep that reply until committed.
        val incoming = pendingDevices
        val cached = if (incoming == null) btList.toList() else emptyList()
        val previous = if (manual) emptyMap() else paired
        deviceRead?.cancel()
        deviceRead = viewLifecycleOwner.lifecycleScope.launch {
            val snapshot = withContext(deviceIo) {
                try {
                    val names = incoming?.map {
                        ensureActive()
                        Pair(it.address, it.name.orEmpty())
                    } ?: cached
                    val byAddress = names.associateBy { it.first.lowercase() }
                    ensureActive()
                    val bonds = adapter.bondedDevices.orEmpty().associate {
                        ensureActive()
                        val id = it.address.lowercase()
                        id to (byAddress[id] ?: previous[id] ?: Pair(it.address, it.name.orEmpty()))
                    }
                    names to bonds
                } catch (_: SecurityException) {
                    null
                }
            }
            if (snapshot == null || enabledAdapter() == null) {
                clearDevices()
                return@launch
            }
            if (incoming != null) {
                btList.clear()
                btList.addAll(snapshot.first)
                pendingDevices = null
            }
            paired = snapshot.second
            refreshRows()
        }
    }

    private fun cancelRead() {
        deviceRead?.cancel()
        deviceRead = null
        pendingDevices = null
        paired = emptyMap()
    }

    private fun clearDevices() {
        cancelRead()
        btList.clear()
        lastRequest = null
        stopWaiting()
        refreshRows()
    }

    private fun stopWaiting() {
        handler.removeCallbacks(timeout)
        loading = false
    }

    override fun onPause() {
        cancelRead()
        if (receiverRegistered) {
            receiverRegistered = false
            requireContext().unregisterReceiver(devicesReceiver)
        }
        stopWaiting()
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        if (!receiverRegistered) {
            val filter = IntentFilter(GlobalActions.EVENT_PREFIX + "CACHEDDEVICESUPDATE").apply {
                addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
                addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED)
                addAction(BluetoothDevice.ACTION_ACL_CONNECTED)
                addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED)
            }
            // The module response comes from SystemUI, guarded by sender identity;
            // Bluetooth state broadcasts are protected system actions.
            requireContext().registerReceiver(devicesReceiver, filter, Context.RECEIVER_EXPORTED)
            receiverRegistered = true
        }
        refreshDevices()
        refreshRows()
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View = settingsView {
        SettingsNetworkList(getString(R.string.bt_fetch_devices_title),
            getString(R.string.bt_fetch_devices_summ), { refreshDevices(manual = true) },
            getString(R.string.bt_category1), getString(R.string.bt_category2), rows, loading, ::toggleNetwork)
    }

    private fun refreshRows() {
        rows = networkSelectionRows(addresses, btList + paired.values, { it.first }, { it.second.orEmpty() }, paired::containsKey)
    }

    companion object {
        // A14's synchronous Bluetooth calls can only be abandoned between service replies.
        private val deviceIo = Dispatchers.IO.limitedParallelism(1)
        private var lastRequest: Long? = null
        // Reuse the last system cache response during cross-page cooldown. One
        // snapshot of address/name values only; no device, Context or View owners.
        private val btList = mutableListOf<Pair<String, String>>()
    }

    private fun toggleNetwork(row: NetworkSelectionRow) {
        addresses = AppHelper.getStringSetOfAppPrefs(key, emptySet())
        if (row.selected) AppHelper.removeStringPair(addresses, row.id)
        else AppHelper.addStringPair(addresses, row.id, row.name)
        AppHelper.appPrefs?.edit()?.putStringSet(key, addresses.takeIf { it.isNotEmpty() })?.apply()
        refreshRows()
    }
}
