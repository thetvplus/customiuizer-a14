package tv.withaibuild.customiuizer.mods.volume

import android.content.res.ColorStateList
import tv.withaibuild.customiuizer.MainModule
import tv.withaibuild.customiuizer.mods.utils.ModuleHelper

private const val VOLUME_MODE_BUTTON_COLORS_ENABLED_KEY =
    "system_volume_mode_button_colors"
private const val VOLUME_MODE_BUTTON_BACKGROUND_COLOR_KEY =
    "system_volume_mode_button_background_color"
private const val VOLUME_MODE_BUTTON_ICON_COLOR_KEY =
    "system_volume_mode_button_icon_color"

private const val VOLUME_MODE_BUTTON_HIDE_MUTE_KEY =
    "system_volume_hide_mute_shortcut"
private const val VOLUME_MODE_BUTTON_HIDE_DND_KEY =
    "system_volume_hide_dnd_shortcut"

internal fun volumeModeButtonsEnabled(): Boolean =
    MainModule.mPrefs.getBoolean(VOLUME_MODE_BUTTON_COLORS_ENABLED_KEY) ||
        MainModule.mPrefs.getBoolean(VOLUME_MODE_BUTTON_HIDE_MUTE_KEY) ||
        MainModule.mPrefs.getBoolean(VOLUME_MODE_BUTTON_HIDE_DND_KEY)

private const val ROM_BLEND_SRC_OVER = 3

internal data class VolumeModeButtonColorSnapshot(
    val enabled: Boolean,
    val backgroundColor: Int,
    val iconColor: Int
) {
    // The target ROM's selected blends are (ARGB, SRC_OVER), prepared off the update path.
    val backgroundBlendColors = intArrayOf(backgroundColor, ROM_BLEND_SRC_OVER)
    val iconBlendColors = intArrayOf(iconColor, ROM_BLEND_SRC_OVER)
    val backgroundColors: ColorStateList? = ColorStateList.valueOf(backgroundColor)
}

internal data class VolumeModeButtonVisibilitySnapshot(
    val hideMute: Boolean,
    val hideDnd: Boolean
)

internal object VolumeModeButtonPreferences : ModuleHelper.PreferenceObserver {
    private val CLASSIC_VISIBILITY = VolumeModeButtonVisibilitySnapshot(hideMute = false, hideDnd = false)

    @Volatile
    var colors: VolumeModeButtonColorSnapshot? = null
        private set

    @Volatile
    private var visibility: VolumeModeButtonVisibilitySnapshot? = null

    fun install() {
        refresh(null)
        ModuleHelper.observePreferenceChange(this)
    }

    override fun onChange(key: String?) = ModuleHelper.guarded { refresh(key) }

    fun visibilitySnapshot(classicVolumeInstalled: Boolean): VolumeModeButtonVisibilitySnapshot? =
        if (classicVolumeInstalled) CLASSIC_VISIBILITY else visibility

    fun affectsVisibility(key: String?): Boolean =
        key == null || key == VOLUME_MODE_BUTTON_HIDE_MUTE_KEY || key == VOLUME_MODE_BUTTON_HIDE_DND_KEY

    private fun refresh(key: String?) {
        val prefs = MainModule.mPrefs
        if (key == null || key == VOLUME_MODE_BUTTON_COLORS_ENABLED_KEY ||
            key == VOLUME_MODE_BUTTON_BACKGROUND_COLOR_KEY || key == VOLUME_MODE_BUTTON_ICON_COLOR_KEY
        ) {
            colors = VolumeModeButtonColorSnapshot(
                enabled = prefs.getBoolean(VOLUME_MODE_BUTTON_COLORS_ENABLED_KEY, false),
                backgroundColor = prefs.getInt(VOLUME_MODE_BUTTON_BACKGROUND_COLOR_KEY, android.graphics.Color.WHITE),
                iconColor = prefs.getInt(VOLUME_MODE_BUTTON_ICON_COLOR_KEY, 0xff277af7.toInt()),
            )
        }
        if (affectsVisibility(key)) {
            visibility = VolumeModeButtonVisibilitySnapshot(
                hideMute = prefs.getBoolean(VOLUME_MODE_BUTTON_HIDE_MUTE_KEY, false),
                hideDnd = prefs.getBoolean(VOLUME_MODE_BUTTON_HIDE_DND_KEY, false),
            )
        }
    }
}
