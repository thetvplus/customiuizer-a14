package tv.withaibuild.customiuizer

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.annotation.StringRes
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import tv.withaibuild.customiuizer.ui.SettingsButton
import tv.withaibuild.customiuizer.ui.LocalVintage
import tv.withaibuild.customiuizer.ui.SettingsCheck
import tv.withaibuild.customiuizer.ui.bevel
import tv.withaibuild.customiuizer.ui.settingsView
import tv.withaibuild.customiuizer.ui.SettingsSearchField
import tv.withaibuild.customiuizer.utils.AppData
import tv.withaibuild.customiuizer.utils.AppIconCache
import tv.withaibuild.customiuizer.utils.AppIconLoader
import java.util.Locale

data class AppSelectionRow(val app: AppData, val summary: String = "", val selected: Boolean? = null,
    val state: String = "", val enabled: Boolean = true) {
    val id: String = "${app.pkgName}|${app.actName}|${app.user}"
}

internal enum class AppTypeFilter(@StringRes val title: Int) {
    ALL(R.string.a14_app_filter_all),
    SYSTEM(R.string.a14_app_filter_system),
    THIRD_PARTY(R.string.a14_app_filter_third_party)
}

/** Shared search/list presentation. Controllers retain ownership of persistence and trusted IPC. */
open class SubFragmentWithSearch : SubFragment() {
    protected var appRows by mutableStateOf<List<AppSelectionRow>>(emptyList())
    protected var loading by mutableStateOf(true)
    private var query by mutableStateOf("")
    private var appType by mutableStateOf(AppTypeFilter.ALL)
    protected open fun selectApp(row: AppSelectionRow) = Unit
    protected open fun longSelectApp(row: AppSelectionRow): Boolean = false
    protected open val activityRows = false
    protected open val showAppTypeFilter = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        query = savedInstanceState?.getString("selector.query").orEmpty()
        if (showAppTypeFilter) {
            val savedType = savedInstanceState?.getString("selector.appType")
            appType = AppTypeFilter.entries.firstOrNull { it.name == savedType } ?: AppTypeFilter.ALL
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("selector.query", query)
        if (showAppTypeFilter) outState.putString("selector.appType", appType.name)
        super.onSaveInstanceState(outState)
    }

    @OptIn(ExperimentalFoundationApi::class)
    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View = settingsView {
        val source = appRows
        val search = query
        val filter = remember(search) { search.trim().lowercase(Locale.ROOT) }
        val type = appType
        val rows = if (source.isEmpty() || filter.isEmpty() && type == AppTypeFilter.ALL) source else {
            // A selection refresh keeps the current list and scroll anchor. A new query clears its old results.
            var filtered by remember(filter, type) { mutableStateOf<List<AppSelectionRow>?>(null) }
            LaunchedEffect(source, filter, type) {
                filtered = withContext(Dispatchers.Default) {
                    filterAppSelectionRows(source, filter, activityRows, type)
                }
            }
            filtered
        }
        val listState = rememberLazyListState()
        Column(Modifier.fillMaxSize().widthIn(max = 720.dp)) {
            SettingsSearchField(search, { query = it },
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp).testTag("selector.search"))
            if (showAppTypeFilter) AppTypeFilters(type) { selected ->
                if (type != selected) {
                    appType = selected
                    listState.requestScrollToItem(0)
                }
            }
            if (loading) LinearProgressIndicator(Modifier.fillMaxWidth().testTag("selector.loading"))
            if (showAppTypeFilter && !loading && rows?.isEmpty() == true) {
                Text(stringResource(R.string.a14_app_filter_empty), Modifier.padding(16.dp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            LazyColumn(Modifier.fillMaxSize().testTag("selector.list"), state = listState,
                contentPadding = PaddingValues(bottom = 24.dp)) {
                items(rows.orEmpty(), key = { it.id }) { row ->
                    Row(Modifier.fillMaxWidth().bevel(LocalVintage.current, recessed = row.selected == true)
                        .combinedClickable(enabled = row.enabled,
                        onClick = { selectApp(row) }, onLongClick = { longSelectApp(row) })
                        .semantics { if (row.selected != null) selected = row.selected; if (row.state.isNotEmpty()) stateDescription = row.state }
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        if (!activityRows) AppSelectionIcon(row.app)
                        Column(Modifier.weight(1f)) {
                            Text(row.app.label, style = MaterialTheme.typography.bodyLarge,
                                color = if (row.enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
                            if (row.summary.isNotEmpty()) Text(row.summary, style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                            if (!row.app.enabled) Text(getString(R.string.app_disabled), style = MaterialTheme.typography.labelSmall)
                            if (row.app.user != 0) Text(getString(R.string.a14_secondary_user), style = MaterialTheme.typography.labelSmall)
                        }
                        if (row.selected != null) SettingsCheck(row.selected, enabled = row.enabled)
                        if (row.state.isNotEmpty()) Text(row.state, style = MaterialTheme.typography.labelMedium)
                    }
                    if (LocalVintage.current == null) HorizontalDivider(Modifier.padding(start = if (activityRows) 16.dp else 68.dp))
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AppTypeFilters(selected: AppTypeFilter, onSelect: (AppTypeFilter) -> Unit) {
    FlowRow(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp).selectableGroup().testTag("selector.appType"),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        for (type in AppTypeFilter.entries) {
            val label = stringResource(type.title)
            val active = selected == type
            if (LocalVintage.current == null) FilterChip(selected = active, onClick = { onSelect(type) },
                label = { Text(label) })
            else SettingsButton(onClick = { onSelect(type) }, selected = active) { Text(label) }
        }
    }
}

@Composable
private fun AppSelectionIcon(app: AppData) {
    val context = LocalContext.current.applicationContext
    val cached = AppIconCache[app.iconKey]
    val bitmap by produceState(cached, app.iconKey) {
        value = cached ?: withContext(AppIconLoader.dispatcher) { AppIconLoader.loadIcon(context, app) }
    }
    val image = bitmap
    if (image != null) Image(image.asImageBitmap(), null, Modifier.size(40.dp))
    else Spacer(Modifier.size(40.dp))
}

internal fun filterAppSelectionRows(
    source: List<AppSelectionRow>, filter: String, activities: Boolean, type: AppTypeFilter = AppTypeFilter.ALL
): List<AppSelectionRow> {
    if (filter.isEmpty() && type == AppTypeFilter.ALL) return source
    return source.filter { row ->
        val app = row.app
        val reset = app.pkgName.isEmpty() && app.actName.isEmpty()
        val matchesType = type == AppTypeFilter.ALL || app.isSystemApp == (type == AppTypeFilter.SYSTEM)
        reset || matchesType && (filter.isEmpty() || app.labelLower.contains(filter) ||
            (activities && app.actNameLower.contains(filter)) ||
            (!activities && app.pkgName.contains(filter, ignoreCase = true)))
    }
}
