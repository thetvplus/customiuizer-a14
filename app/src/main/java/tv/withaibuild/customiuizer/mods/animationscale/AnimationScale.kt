package tv.withaibuild.customiuizer.mods.animationscale

import android.provider.Settings

/** The explicit IDs are part of the ordered-broadcast contract. */
internal enum class AnimationScale(val wireId: Int, val setting: String, val preference: String) {
    WINDOW(0, Settings.Global.WINDOW_ANIMATION_SCALE, "pref_key_system_animationscale_window"),
    TRANSITION(1, Settings.Global.TRANSITION_ANIMATION_SCALE, "pref_key_system_animationscale_transition"),
    ANIMATOR(2, Settings.Global.ANIMATOR_DURATION_SCALE, "pref_key_system_animationscale_animator");

    companion object {
        fun fromWireId(id: Int): AnimationScale? = entries.firstOrNull { it.wireId == id }
    }
}
