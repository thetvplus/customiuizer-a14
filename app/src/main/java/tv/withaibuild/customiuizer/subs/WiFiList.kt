package tv.withaibuild.customiuizer.subs

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.location.LocationManager
import android.net.wifi.ScanResult
import android.net.wifi.WifiManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.Manifest
import android.content.pm.PackageManager
import android.provider.Settings
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import tv.withaibuild.customiuizer.ui.NetworkSelectionRow
import tv.withaibuild.customiuizer.ui.SettingsNetworkList
import tv.withaibuild.customiuizer.ui.networkSelectionRows
import tv.withaibuild.customiuizer.ui.settingsView
import android.widget.Toast
import tv.withaibuild.customiuizer.R
import tv.withaibuild.customiuizer.SubFragment
import tv.withaibuild.customiuizer.utils.AppHelper
import tv.withaibuild.customiuizer.utils.WifiAutomaticSettings.Identity
import tv.withaibuild.customiuizer.utils.WifiNetworkAccess

class WiFiList : SubFragment() {

    private var key: String? = null
    private var rows by mutableStateOf<List<NetworkSelectionRow>>(emptyList())
    private var loading by mutableStateOf(false)
    private lateinit var wifiManager: WifiManager
    private var wifiList: List<ScanResult> = emptyList()
    private var bssids: MutableSet<String> = mutableSetOf()
    private val currentWifi = CurrentWifiRequest()
    private var connected: Identity? = null
    private var radioEnabled = false
    private var resultsJob: Job? = null
    private var scanJob: Job? = null
    private var manualRefresh = false
    private enum class Refresh { AUTO, RESULTS, MANUAL }

    private val handler = Handler(Looper.getMainLooper())
    private var receiverRegistered = false
    private val scanTimeout = Runnable { loading = false }

    private val wifiReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (!receiverRegistered) return
            when (intent.action) {
                WifiManager.SCAN_RESULTS_AVAILABLE_ACTION -> {
                    stopWaiting()
                    readResults(Refresh.RESULTS)
                }
                WifiManager.NETWORK_STATE_CHANGED_ACTION -> {
                    if (!canScan(context)) {
                        wifiList = emptyList()
                        stopWaiting()
                    }
                    // An in-flight results read will request the new connection when it returns.
                    if (resultsJob?.isActive == true) refreshRows() else readCurrent()
                }
                WifiManager.WIFI_STATE_CHANGED_ACTION, LocationManager.MODE_CHANGED_ACTION -> {
                    // Cancel work queued behind a slow connection read before asking the service again.
                    val radioOff = intent.action == WifiManager.WIFI_STATE_CHANGED_ACTION &&
                        intent.getIntExtra(WifiManager.EXTRA_WIFI_STATE, WifiManager.WIFI_STATE_UNKNOWN) != WifiManager.WIFI_STATE_ENABLED
                    if (radioOff || !canScan(context)) stopWaiting()
                    readResults(Refresh.AUTO)
                }
            }
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        key = requireArguments().getString("key")
        bssids = AppHelper.getStringSetOfAppPrefs(key, emptySet())
        wifiManager = requireContext().applicationContext.getSystemService(WifiManager::class.java)
    }

    private fun canScan(context: Context): Boolean =
        context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED &&
            context.getSystemService(LocationManager::class.java).isLocationEnabled

    private fun hasRecentResults(): Boolean {
        val newest = wifiList.maxOfOrNull { it.timestamp } ?: return false
        return SystemClock.elapsedRealtime() - newest / 1000 in 0L..30_000L
    }

    @SuppressLint("MissingPermission") // Check scan access before the Binder call and again before rendering.
    private fun readResults(mode: Refresh) {
        if (!receiverRegistered || mode == Refresh.MANUAL && loading) return
        val app = requireContext().applicationContext
        val manager = wifiManager
        // An immediate launch can return a completed job after its body cleared the field.
        val reuse = if (mode == Refresh.MANUAL && resultsJob?.isActive != true) wifiList else null
        // A queued location or radio broadcast can replace the read before it returns.
        if (mode == Refresh.MANUAL) manualRefresh = true
        resultsJob?.cancel()
        currentWifi.cancel()
        connected = null
        if (mode == Refresh.AUTO || !canScan(app)) {
            wifiList = emptyList()
            refreshRows()
        }
        resultsJob = viewLifecycleOwner.lifecycleScope.launch {
            val results = withContext(wifiIo) {
                if (!manager.isWifiEnabled) return@withContext null
                ensureActive()
                if (!canScan(app)) return@withContext emptyList()
                reuse ?: try { manager.scanResults } catch (_: SecurityException) { emptyList() }
            }
            resultsJob = null
            val manual = manualRefresh
            manualRefresh = false
            radioEnabled = results != null
            val allowed = radioEnabled && canScan(app)
            wifiList = if (allowed) results.orEmpty() else emptyList()
            readCurrent()
            if (!allowed) {
                stopWaiting()
                if (manual) explainScanAccess(requireContext())
            } else if (mode != Refresh.RESULTS && (manual || !hasRecentResults())) {
                startScan(manual)
            }
        }
    }

    private fun explainScanAccess(context: Context) {
        val message = when {
            !radioEnabled -> R.string.request_wifi
            context.getSystemService(LocationManager::class.java).isLocationEnabled -> R.string.request_location
            !WifiNetworkAccess.canReadCurrent(context) -> R.string.permission_permanent
            else -> return
        }
        Toast.makeText(context, message, Toast.LENGTH_LONG).show()
    }

    private fun stopWaiting() {
        scanJob?.cancel()
        scanJob = null
        handler.removeCallbacks(scanTimeout)
        loading = false
    }

    @SuppressLint("MissingPermission")
    private fun startScan(manual: Boolean) {
        if (loading) return
        val app = requireContext().applicationContext
        val manager = wifiManager
        loading = true
        scanJob = viewLifecycleOwner.lifecycleScope.launch {
            val accepted = withContext(wifiIo) {
                val now = SystemClock.elapsedRealtime()
                val interval = if (manual) 10_000L else 30_000L
                val previous = lastScanAttempt
                if (previous != null && now - previous in 0 until interval) return@withContext null
                if (!canScan(app)) return@withContext null
                ensureActive()
                // Count actual attempts, even rejected ones, across page recreation.
                lastScanAttempt = now
                @Suppress("DEPRECATION")
                try { manager.startScan() } catch (_: SecurityException) { false }
            }
            scanJob = null
            loading = accepted == true
            if (loading) handler.postDelayed(scanTimeout, 12_000L)
            else if (accepted == false) Toast.makeText(requireContext(), R.string.wifi_scan_unavailable, Toast.LENGTH_SHORT).show()
        }
    }

    override fun onPause() {
        resultsJob?.cancel()
        resultsJob = null
        manualRefresh = false
        currentWifi.cancel()
        if (receiverRegistered) {
            receiverRegistered = false
            requireContext().unregisterReceiver(wifiReceiver)
        }
        stopWaiting()
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        if (!receiverRegistered) {
            val filter = IntentFilter().apply {
                addAction(WifiManager.SCAN_RESULTS_AVAILABLE_ACTION)
                addAction(WifiManager.NETWORK_STATE_CHANGED_ACTION)
                addAction(WifiManager.WIFI_STATE_CHANGED_ACTION)
                addAction(LocationManager.MODE_CHANGED_ACTION)
            }
            requireContext().registerReceiver(wifiReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
            receiverRegistered = true
        }
        readResults(Refresh.AUTO)
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View = settingsView {
        SettingsNetworkList(getString(R.string.wifi_location_title),
            getString(R.string.wifi_location_summ), { startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)) },
            getString(R.string.wifi_category1), getString(R.string.wifi_category2), rows, loading, ::toggleNetwork,
            refresh = ::requestScan)
    }

    private fun requestScan() = readResults(Refresh.MANUAL)

    private fun readCurrent() {
        connected = null
        if (!radioEnabled) {
            currentWifi.cancel()
            refreshRows()
            return
        }
        currentWifi.read(requireContext(), viewLifecycleOwner.lifecycleScope, requireBssid = true) {
            connected = it
            refreshRows()
        }
        if (currentWifi.waiting) refreshRows()
    }

    private fun refreshRows() {
        // Trust remains bound to the specific access point, including when scans are unavailable.
        val current = connected
        val address = current?.bssid
        val available = networkSelectionRows(bssids, wifiList, { it.BSSID },
            { it.wifiSsid?.toString().orEmpty().removeSurrounding("\"") }, { it == address })
        rows = if (address == null || available.any { it.current }) available
        else available + NetworkSelectionRow(address, current.ssid, current = true)
    }

    private fun toggleNetwork(row: NetworkSelectionRow) {
        bssids = AppHelper.getStringSetOfAppPrefs(key, emptySet())
        if (row.selected) AppHelper.removeStringPair(bssids, row.id)
        else AppHelper.addStringPair(bssids, row.id, row.name)
        AppHelper.appPrefs?.edit()?.putStringSet(key, bssids.takeIf { it.isNotEmpty() })?.apply()
        refreshRows()
    }

    companion object {
        private var lastScanAttempt: Long? = null
    }
}
