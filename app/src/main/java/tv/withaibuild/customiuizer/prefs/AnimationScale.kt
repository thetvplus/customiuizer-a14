package tv.withaibuild.customiuizer.prefs

import android.provider.Settings

/** The type IDs are part of the settings app's broadcast protocol with system_server. */
internal enum class AnimationScale(val typeId: Int, val setting: String, val preferenceKey: String) {
    WINDOW(0, Settings.Global.WINDOW_ANIMATION_SCALE, "pref_key_system_animationscale_window"),
    TRANSITION(1, Settings.Global.TRANSITION_ANIMATION_SCALE, "pref_key_system_animationscale_transition"),
    ANIMATOR(2, Settings.Global.ANIMATOR_DURATION_SCALE, "pref_key_system_animationscale_animator");

    companion object {
        fun fromTypeId(id: Int): AnimationScale? = entries.firstOrNull { it.typeId == id }
    }
}
