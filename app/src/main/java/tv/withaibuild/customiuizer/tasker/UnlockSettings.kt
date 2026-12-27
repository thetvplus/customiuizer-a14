package tv.withaibuild.customiuizer.tasker

import android.app.Activity
import androidx.activity.compose.setContent
import androidx.compose.runtime.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import tv.withaibuild.customiuizer.ui.SettingsRadio
import tv.withaibuild.customiuizer.ui.SettingsButton
import tv.withaibuild.customiuizer.ui.LocalVintage
import tv.withaibuild.customiuizer.ui.SettingsTheme
import tv.withaibuild.customiuizer.ui.vintageSelected
import tv.withaibuild.customiuizer.ui.vintagePalette
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import tv.withaibuild.customiuizer.R

class UnlockSettings : AppCompatActivity() {

    private var hostSummary by mutableStateOf("")
    private var selectedState by mutableIntStateOf(-1)
    private val provider = UnlockTokenProvider()
    private var hostInfo: UnlockTokenProvider.HostInfo? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        setContent { SettingsTheme(remember { if (vintageSelected) vintagePalette() else null }) {
            Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(24.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    Text(stringResource(R.string.system_noscreenlock_scr_title), style = MaterialTheme.typography.headlineSmall)
                    SelectionContainer { Text(hostSummary, Modifier.testTag("unlock_host_info")) }
                    Column(Modifier.selectableGroup()) {
                        for ((value, label) in listOf(0 to R.string.system_noscreenlock_force_locked,
                            1 to R.string.system_noscreenlock_force_unlocked, -1 to R.string.system_noscreenlock_force_off)) {
                            Row(Modifier.fillMaxWidth().selectable(selectedState == value, role = Role.RadioButton,
                                onClick = { selectedState = value }).heightIn(min = 48.dp).padding(vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                SettingsRadio(selectedState == value)
                                Text(stringResource(label), Modifier.padding(start = 12.dp))
                            }
                        }
                    }
                    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        SettingsButton(onClick = { setResult(Activity.RESULT_CANCELED); finish() }) { Text(stringResource(android.R.string.cancel)) }
                        val confirm = Modifier.testTag("unlock_confirm")
                        val ok = stringResource(android.R.string.ok)
                        if (LocalVintage.current == null) Button(::onConfirm, confirm) { Text(ok) }
                        else SettingsButton(::onConfirm, confirm) { Text(ok) }
                    }
                }
            }
        } }
        val callingPackage = callingPackage

        if (callingPackage == null) {
            hostSummary = getString(R.string.unlock_host_missing)
            setResult(Activity.RESULT_CANCELED)
            finish()
            return
        }

        this.hostInfo = provider.getHostInfo(this, callingPackage)
        val info = this.hostInfo
        if (info == null) {
            hostSummary = getString(R.string.unlock_host_untrusted, callingPackage)
            setResult(Activity.RESULT_CANCELED)
            finish()
            return
        }

        // Read-only: do not create or update any binding here.
        when (provider.prepare(this, info)) {
            is UnlockTokenProvider.HostBindingStatus.NewHost -> {
                hostSummary = getString(
                    R.string.unlock_host_first,
                    formatHostSummary(info)
                )
            }
            is UnlockTokenProvider.HostBindingStatus.Reuse -> {
                hostSummary = getString(
                    R.string.unlock_host_reuse,
                    formatHostSummary(info)
                )
            }
            UnlockTokenProvider.HostBindingStatus.Mismatch -> {
                hostSummary = getString(
                    R.string.unlock_host_cert_mismatch,
                    info.applicationLabel,
                    info.packageName,
                    info.currentFingerprint ?: "?"
                )
                setResult(Activity.RESULT_CANCELED)
                finish()
                return
            }
        }

        val hasToken = try {
            val bundle = intent.getBundleExtra(Constants.EXTRA_BUNDLE)
            val state = savedInstanceState?.getInt("selected_lock_state", -1)
                ?: bundle?.getInt(Constants.EXTRA_LOCK_STATE, -1) ?: -1
            selectedState = if (state in -1..1) state else -1
            bundle?.containsKey(UnlockTokenProvider.BUNDLE_KEY_TOKEN) == true
        } catch (_: RuntimeException) {
            setResult(Activity.RESULT_CANCELED)
            finish()
            return
        }

        onBackPressedDispatcher.addCallback(this, object : androidx.activity.OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                setResult(Activity.RESULT_CANCELED)
                finish()
            }
        })

        if (!hasToken) {
            Toast.makeText(this, R.string.unlock_token_missing, Toast.LENGTH_LONG).show()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putInt("selected_lock_state", selectedState)
        super.onSaveInstanceState(outState)
    }

    private fun formatHostSummary(info: UnlockTokenProvider.HostInfo): String {
        return getString(
            R.string.unlock_host_summary,
            info.applicationLabel,
            info.packageName,
            info.currentFingerprint ?: "?",
            info.historySummary
        )
    }

    private fun onConfirm() {
        val info = hostInfo ?: run {
            setResult(Activity.RESULT_CANCELED)
            finish()
            return
        }

        // bind() is the only place that may write token or certificate state.
        val hostToken = provider.bind(this, info)
        if (hostToken == null) {
            setResult(Activity.RESULT_CANCELED)
            finish()
            return
        }

        val lockState = selectedState

        val stringRes = when (lockState) {
            1 -> R.string.system_noscreenlock_force_unlocked
            0 -> R.string.system_noscreenlock_force_locked
            else -> R.string.system_noscreenlock_force_off
        }

        val resultIntent = Intent().apply {
            putExtra(Constants.EXTRA_STRING_BLURB, getString(stringRes))
            val outBundle = Bundle().apply {
                putInt(Constants.EXTRA_LOCK_STATE, lockState)
                putString(UnlockTokenProvider.BUNDLE_KEY_TOKEN, hostToken.token)
                putString(UnlockTokenProvider.BUNDLE_KEY_HOST_PACKAGE, hostToken.hostPackage)
            }
            putExtra(Constants.EXTRA_BUNDLE, outBundle)
        }
        setResult(Activity.RESULT_OK, resultIntent)
        finish()
    }

}
