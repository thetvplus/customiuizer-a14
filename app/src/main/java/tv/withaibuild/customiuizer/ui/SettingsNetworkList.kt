package tv.withaibuild.customiuizer.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import tv.withaibuild.customiuizer.R

data class NetworkSelectionRow(val id: String, val name: String, val selected: Boolean = false, val current: Boolean = false)

internal inline fun <T> networkSelectionRows(saved: Set<String>, available: List<T>,
    address: (T) -> String?, name: (T) -> String, current: (String) -> Boolean,
): List<NetworkSelectionRow> = buildList {
    // Compare MAC addresses the same way as keyguard. Preserve the displayed address and label.
    val known = HashSet<String>()
    for (entry in saved) {
        val id = entry.substringBefore('|')
        val addressKey = id.lowercase()
        if (known.add(addressKey)) add(NetworkSelectionRow(id, entry.substringAfter('|', ""), selected = true, current = current(addressKey)))
    }
    for (item in available) {
        val id = address(item) ?: continue
        val addressKey = id.lowercase()
        if (known.add(addressKey)) add(NetworkSelectionRow(id, name(item), current = current(addressKey)))
    }
}

@Composable
fun SettingsNetworkList(actionTitle: String, actionSummary: String, action: () -> Unit,
    selectedTitle: String, availableTitle: String, rows: List<NetworkSelectionRow>, loading: Boolean,
    toggle: (NetworkSelectionRow) -> Unit,
    refresh: (() -> Unit)? = null,
) {
    val (selected, available) = remember(rows) { rows.partition { it.selected } }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp)) {
        item { SettingsActionRow(actionTitle, actionSummary, onClick = action) }
        item { SettingsSection(selectedTitle) }
        items(selected, key = { "selected:" + it.id }) { row ->
            SettingsActionRow(row.name.ifBlank { row.id }, row.id, value = "−", tag = "network.selected:" + row.id, onClick = { toggle(row) })
        }
        item { SettingsSection(availableTitle) }
        if (refresh != null) item {
            SettingsButton(onClick = refresh, enabled = !loading, modifier = Modifier.testTag("network.refresh")) {
                Text(stringResource(R.string.wifi_refresh))
            }
        }
        if (loading) item { LinearProgressIndicator(Modifier.fillMaxWidth().testTag("network.loading")) }
        items(available, key = { "available:" + it.id }) { row ->
            SettingsActionRow(row.name.ifBlank { row.id }, row.id, value = if (row.current) "●" else "+", tag = "network.available:" + row.id,
                onClick = { toggle(row) })
        }
    }
}
