package tv.withaibuild.customiuizer.subs

import android.content.res.Resources
import android.hardware.display.DisplayManager
import android.util.TypedValue
import android.view.Display
import androidx.preference.Preference
import androidx.preference.TwoStatePreference
import tv.withaibuild.customiuizer.R
import tv.withaibuild.customiuizer.mods.DualStatusBarHeight
import tv.withaibuild.customiuizer.mods.utils.StatusBarContentGeometry
import tv.withaibuild.customiuizer.mods.utils.StatusBarHeightConfig
import tv.withaibuild.customiuizer.prefs.SeekBarPreference
import tv.withaibuild.customiuizer.utils.AppHelper
import tv.withaibuild.customiuizer.utils.PrefMap
import kotlin.math.ceil
import kotlin.math.roundToInt

internal fun System.configureStatusBarHeights() {
    val preferences = AppHelper.appPrefs ?: return
    val mode = findPreference<TwoStatePreference>("pref_key_" + StatusBarContentGeometry.DUAL_ROWS_PREF) ?: return
    val single = findPreference<SeekBarPreference>("pref_key_" + StatusBarHeightConfig.PREF_KEY) ?: return
    val customSingle = findPreference<TwoStatePreference>("pref_key_system_statusbarheight_custom") ?: return
    val total = findPreference<SeekBarPreference>("pref_key_" + DualStatusBarHeight.COMMON_PREF) ?: return
    val upper = findPreference<SeekBarPreference>("pref_key_" + DualStatusBarHeight.UPPER_PREF) ?: return
    val lower = findPreference<SeekBarPreference>("pref_key_" + DualStatusBarHeight.LOWER_PREF) ?: return
    val gap = findPreference<SeekBarPreference>("pref_key_" + DualStatusBarHeight.GAP_PREF) ?: return
    val reset = findPreference<Preference>("pref_key_system_statusbar_dualrows_reset_height") ?: return
    val layout = findPreference<Preference>("pref_key_system_statusbar_dualrows_layout_options")
    val dualOffset = findPreference<SeekBarPreference>("pref_key_" + StatusBarContentGeometry.DUAL_OFFSET_PREF) ?: return
    val singleOffset = findPreference<SeekBarPreference>("pref_key_" + StatusBarContentGeometry.PREF_KEY) ?: return
    val dualGroup = listOf(total, upper, lower, gap, reset, dualOffset)
    // Seed the previously shared adjustment before either mode can update its own value.
    if (!preferences.contains(dualOffset.key)) {
        val previous = singleOffset.getValue()
        preferences.edit().putInt(dualOffset.key, previous).apply()
        dualOffset.setValue(previous)
    }

    val metrics = resources.displayMetrics
    val display = requireContext().getSystemService(DisplayManager::class.java)?.getDisplay(Display.DEFAULT_DISPLAY)
    val safeTop = display?.cutout?.safeInsetTop ?: 0
    val minimum = maxOf(DualStatusBarHeight.MIN_ROW_DP, ceil(safeTop / metrics.density).toInt())
        .coerceAtMost(DualStatusBarHeight.MAX_UPPER_DP)
    val native = Resources.getSystem().let { stock ->
        val id = stock.getIdentifier("status_bar_height_default", "dimen", "android")
        if (id == 0) (StatusBarHeightConfig.DEFAULT_DP * metrics.density).roundToInt()
        else TypedValue().also { stock.getValue(id, it, true) }.let {
            TypedValue.complexToDimensionPixelSize(it.data, metrics)
        }
    }.coerceAtLeast(safeTop)

    val snapshot = PrefMap().apply { replaceSnapshot(preferences.all) }
    val config = DualStatusBarHeight.read(snapshot)
    val resolved = config.resolve(native, metrics.density, safeTop)
    var nativeUpper = config.usesNativeUpper()
    var saved = DualStatusBarHeight.Rows(
        (resolved.upper / metrics.density).roundToInt().coerceIn(minimum, DualStatusBarHeight.MAX_UPPER_DP),
        (resolved.lower / metrics.density).roundToInt(),
        (resolved.gap / metrics.density).roundToInt(),
    )
    val nativeDp = (native / metrics.density).roundToInt().coerceIn(minimum, DualStatusBarHeight.MAX_UPPER_DP)
    upper.setValueRange(minimum, DualStatusBarHeight.MAX_UPPER_DP)
    upper.setDefaultValue(nativeDp)
    lower.setDefaultValue(DualStatusBarHeight.LOWER_ROW_DP)

    fun show(rows: DualStatusBarHeight.Rows) {
        total.setValueRange(minimum + DualStatusBarHeight.MIN_ROW_DP + rows.gap,
            DualStatusBarHeight.MAX_UPPER_DP + DualStatusBarHeight.MAX_LOWER_DP + rows.gap)
        total.setDefaultValue(nativeDp + DualStatusBarHeight.LOWER_ROW_DP + rows.gap)
        total.setValue(rows.total)
        total.summary = getString(R.string.system_statusbar_dualrows_equation, rows.upper, rows.lower, rows.gap)
        upper.setValue(rows.upper)
        lower.setValue(rows.lower)
        gap.setValue(rows.gap)
    }

    fun save(rows: DualStatusBarHeight.Rows, useNative: Boolean) {
        saved = rows
        nativeUpper = useNative
        preferences.edit().putString("pref_key_" + DualStatusBarHeight.DIMENSIONS_PREF,
            DualStatusBarHeight.Dimensions(if (useNative) 0 else rows.upper, rows.lower, rows.gap).encode()).apply()
        show(rows)
    }

    fun bind(slider: SeekBarPreference, adjust: (Int) -> DualStatusBarHeight.Rows) {
        slider.setOnValueChangeListener(
            preview = { show(adjust(it)) },
            commit = { value ->
                val rows = adjust(value)
                save(rows, nativeUpper && rows.upper == saved.upper)
            },
        )
    }
    bind(total) { saved.withTotal(it, minimum) }
    bind(upper) { saved.copy(upper = it) }
    bind(lower) { saved.copy(lower = it) }
    bind(gap) { saved.copy(gap = it) }
    reset.setOnPreferenceClickListener {
        save(DualStatusBarHeight.Rows(nativeDp, DualStatusBarHeight.LOWER_ROW_DP, 0), true)
        true
    }

    fun showMode(dual: Boolean) {
        customSingle.isVisible = !dual
        single.isVisible = !dual && customSingle.isChecked
        singleOffset.isVisible = !dual
        layout?.isVisible = dual
        dualGroup.forEach { it.isVisible = dual }
    }
    val singleKey = single.key
    val savedSingleKey = "pref_key_system_statusbarheight_saved"
    val minimumSingle = StatusBarHeightConfig.DEFAULT_SENTINEL + 1
    val configuredSingle = snapshot.getInt(StatusBarHeightConfig.PREF_KEY, StatusBarHeightConfig.DEFAULT_SENTINEL)
    customSingle.isChecked = configuredSingle >= minimumSingle
    customSingle.setOnPreferenceChangeListener { _, value ->
        val enabled = value == true
        val edit = preferences.edit()
        if (enabled) {
            val restored = snapshot.getInt(savedSingleKey, StatusBarHeightConfig.DEFAULT_DP)
                .coerceIn(minimumSingle, single.getMaxValue())
            single.setValue(restored)
            edit.putInt(singleKey, restored)
        } else {
            val current = single.getValue()
            snapshot.put(savedSingleKey, current)
            edit.putInt(savedSingleKey, current).putInt(singleKey, StatusBarHeightConfig.DEFAULT_SENTINEL)
        }
        edit.apply()
        single.isVisible = enabled
        true
    }
    mode.setOnPreferenceChangeListener { _, value ->
        showMode(value == true)
        true
    }
    show(saved)
    showMode(mode.isChecked)
    val searchKey = arguments?.getString("mod")
    if (searchKey == single.key && !single.isVisible) {
        redirectPreferenceHighlight(single.key, if (mode.isChecked) mode.key else customSingle.key)
    } else if ((!mode.isChecked && searchKey?.startsWith(mode.key + "_") == true) ||
        (mode.isChecked && searchKey == singleOffset.key)) {
        redirectPreferenceHighlight(searchKey, mode.key)
    }
}
