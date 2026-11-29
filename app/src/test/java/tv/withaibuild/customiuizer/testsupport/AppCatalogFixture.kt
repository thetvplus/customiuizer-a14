package tv.withaibuild.customiuizer.testsupport

import tv.withaibuild.customiuizer.ui.apps.AppCatalog
import tv.withaibuild.customiuizer.ui.apps.AppCatalogResult
import tv.withaibuild.customiuizer.utils.AppData

internal fun AppCatalog.seedRows(rows: List<AppData>) {
    rows.forEach { it.prepareForList() }
    val snapshot = AppCatalog::class.java.getDeclaredField("snapshot")
    snapshot.isAccessible = true
    snapshot.set(this, lazyOf(AppCatalogResult(rows)))
}
