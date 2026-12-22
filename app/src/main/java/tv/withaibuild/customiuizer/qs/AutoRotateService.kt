package tv.withaibuild.customiuizer.qs

import android.graphics.drawable.Icon
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import tv.withaibuild.customiuizer.R
import tv.withaibuild.customiuizer.utils.AppHelper

class AutoRotateService : TileService() {

    private companion object { const val STATE = "pref_key_qs_autorotate_state" }

    private fun tileState(): Int = try {
        AppHelper.appPrefs?.getInt(STATE, 0) ?: 0
    } catch (_: ClassCastException) {
        0
    }

    private fun updateTile(state: Int) {
        val tile = qsTile ?: return
        tile.icon = Icon.createWithResource(applicationContext, when (state) {
            1 -> R.drawable.ic_qs_autorotate_lock_portrait
            2 -> R.drawable.ic_qs_autorotate_lock_landscape
            else -> R.drawable.ic_qs_autorotate_disabled
        })
        tile.label = getString(when (state) {
            0 -> R.string.qs_toggle_autorotate_off
            1 -> R.string.qs_toggle_autorotate_portrait
            2 -> R.string.qs_toggle_autorotate_landscape
            else -> R.string.qs_toggle_autorotate
        })
        tile.state = when (state) {
            0 -> Tile.STATE_INACTIVE
            1, 2 -> Tile.STATE_ACTIVE
            else -> Tile.STATE_UNAVAILABLE
        }
        tile.updateTile()
    }

    override fun onClick() {
        val prefs = AppHelper.appPrefs ?: return
        val next = when (tileState()) {
            0 -> 1
            1 -> 2
            else -> 0
        }
        prefs.edit().putInt(STATE, next).apply()
        updateTile(next)
    }

    override fun onTileRemoved() {
        AppHelper.appPrefs?.edit()?.remove(STATE)?.apply()
    }

    override fun onTileAdded() = updateTile(tileState())

    override fun onStartListening() = updateTile(tileState())
}
