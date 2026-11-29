package tv.withaibuild.customiuizer.mods.networkspeed

import android.content.res.Resources
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import tv.withaibuild.customiuizer.MainModule
import tv.withaibuild.customiuizer.mods.utils.ModuleHelper
import tv.withaibuild.customiuizer.utils.PrefMap

/** Stored values of the network speed style choice in the settings catalog. */
internal object NetworkSpeedMode {
    const val NATIVE = 1
    const val UPLOAD_AND_DOWNLOAD = 2
    const val SINGLE_ROW = 3

    const val KEY = "system_detailednetspeed_style"
    fun read(prefs: PrefMap): Int = prefs.getStringAsInt(KEY, NATIVE)
}

internal const val DEFAULT_NETWORK_SPEED_FONT_SIZE = 13

/**
 * Immutable snapshot of the network-speed text-style configuration.
 *
 * Stores logical (dp/sp/enum) values, not physical px, so density, fontScale and configuration
 * changes do not require snapshot reconstruction; the hot path converts to px on demand using the
 * current View resources.  The [id] is a per-process monotonic value used by each NetworkSpeedView
 * to skip redundant style setters when the same snapshot is applied repeatedly.
 */
internal data class NetSpeedTextStyleSnapshot(
    val id: Long,
    val speedStyle: Int,
    val bold: Boolean,
    val fontSize: Int,
    val fixedWidth: Int,
    val leftMargin: Int,
    val rightMargin: Int,
    val verticalOffset: Int,
    val align: Int,
    val adjustment: Int,
)

/**
 * Immutable snapshot of the detailed network-speed text-format configuration.
 *
 * Contains only the logical format flags used by the native updateText callback; the module
 * resource unit strings are read from the provided [Resources] each tick because they may depend
 * on the current configuration. The snapshot itself holds no View, Context or controller.
 */
internal data class DetailedNetSpeedFormatSnapshot(
    val id: Long,
    val hideLow: Boolean,
    val lowLevelBytes: Int,
    val speedStyle: Int,
    val icons: Int,
    val hideSecUnit: Boolean,
)

internal object NetworkSpeedPreferences {
    /** Created by the first installed sampling or text-style hook. */
    private var netSpeedRuntimeState: NetSpeedRuntimeState? = null

    private class NetSpeedStyleRuntimeState {
        /** Process-scoped, atomically published snapshot for the network-speed text-style hot path. */
        val currentSnapshot = AtomicReference<NetSpeedTextStyleSnapshot?>(null)

        /** Monotonic id generator for [NetSpeedTextStyleSnapshot]. */
        val idGenerator = AtomicLong(0L)

        /** Keys whose changes require the network-speed style snapshot to be rebuilt. */
        val relevantKeys = setOf(
            NetworkSpeedMode.KEY,
            "system_netspeed_boldfont",
            "system_netspeed_fontsize",
            "system_netspeed_fixedcontent_width",
            "system_netspeed_leftmargin",
            "system_netspeed_rightmargin",
            "system_netspeed_verticaloffset",
            "system_detailednetspeed_align",
            "system_netspeed_rowspacing",
        )
    }

    private class DetailedNetSpeedRuntimeState {
        /** Process-scoped, atomically published snapshot for the detailed network-speed text hot path. */
        val currentSnapshot = AtomicReference<DetailedNetSpeedFormatSnapshot?>(null)

        /** Monotonic id generator for [DetailedNetSpeedFormatSnapshot]. */
        val idGenerator = AtomicLong(0L)

        /** Keys whose changes require the detailed network-speed format snapshot to be rebuilt. */
        val relevantKeys = setOf(
            "system_detailednetspeed_low",
            "system_detailednetspeed_lowlevel",
            NetworkSpeedMode.KEY,
            "system_detailednetspeed_icon",
            "system_detailednetspeed_secunit",
        )
    }

    /** One observer per process, with independent activation of style and sampling. */
    private class NetSpeedRuntimeState {
        var styleState: NetSpeedStyleRuntimeState? = null

        var detailedState: DetailedNetSpeedRuntimeState? = null

        val observer = object : ModuleHelper.PreferenceObserver {
            override fun onChange(key: String?) {
                if (key != null) {
                    styleState?.takeIf { key in it.relevantKeys }?.let {
                        it.currentSnapshot.set(buildNetSpeedTextStyleSnapshot(MainModule.mPrefs))
                    }
                    detailedState?.takeIf { key in it.relevantKeys }?.let {
                        it.currentSnapshot.set(null)
                    }
                } else {
                    styleState?.let { it.currentSnapshot.set(buildNetSpeedTextStyleSnapshot(MainModule.mPrefs)) }
                    detailedState?.currentSnapshot?.set(null)
                }
            }
        }
    }

    private fun ensureNetSpeedRuntimeState(): NetSpeedRuntimeState {
        return netSpeedRuntimeState ?: NetSpeedRuntimeState().also { created ->
            netSpeedRuntimeState = created
            ModuleHelper.observePreferenceChange(created.observer, NetworkSpeedPreferences)
        }
    }

    val styleEnabled: Boolean get() = netSpeedRuntimeState?.styleState != null

    fun installStyle() {
        val state = ensureNetSpeedRuntimeState()
        if (state.styleState == null) state.styleState = NetSpeedStyleRuntimeState()
    }

    fun installDetailed() {
        val state = ensureNetSpeedRuntimeState()
        if (state.detailedState == null) state.detailedState = DetailedNetSpeedRuntimeState()
    }

    /**
     * Builds an immutable [NetSpeedTextStyleSnapshot] from [prefs].
     *
     * This is the only place these preference keys are read for the per-second network speed
     * styling hot path. The snapshot is published atomically, so hot-path readers never see a
     * partially-constructed snapshot.
     */
    internal fun buildNetSpeedTextStyleSnapshot(prefs: PrefMap): NetSpeedTextStyleSnapshot {
        val state = netSpeedRuntimeState?.styleState ?: error("Net speed style state not installed")
        return NetSpeedTextStyleSnapshot(
            id = state.idGenerator.incrementAndGet(),
            speedStyle = NetworkSpeedMode.read(prefs),
            bold = prefs.getBoolean("system_netspeed_boldfont"),
            fontSize = prefs.getInt("system_netspeed_fontsize", DEFAULT_NETWORK_SPEED_FONT_SIZE),
            fixedWidth = prefs.getInt("system_netspeed_fixedcontent_width", 10),
            leftMargin = prefs.getInt("system_netspeed_leftmargin", 0),
            rightMargin = prefs.getInt("system_netspeed_rightmargin", 0),
            verticalOffset = prefs.getInt("system_netspeed_verticaloffset", 8),
            align = prefs.getStringAsInt("system_detailednetspeed_align", 1),
            adjustment = prefs.getInt("system_netspeed_rowspacing", 100),
        )
    }

    /** Returns the current snapshot, building it from [MainModule.mPrefs] if it does not yet exist. */
    fun styleSnapshot(): NetSpeedTextStyleSnapshot {
        val state = netSpeedRuntimeState?.styleState ?: error("Net speed style state not installed")
        val existing = state.currentSnapshot.get()
        if (existing != null) return existing

        val built = buildNetSpeedTextStyleSnapshot(MainModule.mPrefs)
        state.currentSnapshot.set(built)
        return built
    }

    /**
     * Builds an immutable [DetailedNetSpeedFormatSnapshot] from [prefs].
     *
     * This is the only place these preference keys are read for the per-second detailed network
     * speed text hot path.  The [lowLevelBytes] value is pre-multiplied by 1024 to match the
     * threshold used in [updateText].
     */
    internal fun buildDetailedNetSpeedFormatSnapshot(prefs: PrefMap): DetailedNetSpeedFormatSnapshot {
        val state = netSpeedRuntimeState?.detailedState ?: error("Detailed net speed state not installed")
        return DetailedNetSpeedFormatSnapshot(
            id = state.idGenerator.incrementAndGet(),
            hideLow = prefs.getBoolean("system_detailednetspeed_low"),
            lowLevelBytes = prefs.getInt("system_detailednetspeed_lowlevel", 1) * 1024,
            speedStyle = NetworkSpeedMode.read(prefs),
            icons = prefs.getStringAsInt("system_detailednetspeed_icon", 2),
            hideSecUnit = prefs.getBoolean("system_detailednetspeed_secunit"),
        )
    }

    /** Returns the current snapshot, building it from [MainModule.mPrefs] if it does not yet exist. */
    fun formatSnapshot(): DetailedNetSpeedFormatSnapshot {
        val state = netSpeedRuntimeState?.detailedState ?: error("Detailed net speed state not installed")
        val existing = state.currentSnapshot.get()
        if (existing != null) return existing

        val built = buildDetailedNetSpeedFormatSnapshot(MainModule.mPrefs)
        state.currentSnapshot.set(built)
        return built
    }
}
