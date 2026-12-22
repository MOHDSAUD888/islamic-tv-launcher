package com.gathin.friendglobe.launcher

import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.util.Log
import android.widget.Toast
import com.gathin.friendglobe.R

/**
 * Quick Settings tile allowing users to hide or restore Friend Globe's launcher icon.
 */
class IconToggleTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        refreshTile()
    }

    override fun onClick() {
        super.onClick()
        val result = LauncherIconManager.toggleWithStatus(this)
        if (result.success) {
            val messageRes = when {
                !result.nowHidden -> R.string.icon_restored_toast
                result.notificationPosted -> R.string.icon_hidden_toast
                else -> R.string.icon_hidden_no_notif_toast
            }
            try {
                Toast.makeText(applicationContext, getString(messageRes), Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                Log.w(TAG, "Could not show tile status toast", e)
            }
        } else {
            Log.e(TAG, "Failed to toggle launcher icon from Quick Settings tile")
            try {
                Toast.makeText(
                    applicationContext,
                    getString(R.string.icon_toggle_error),
                    Toast.LENGTH_SHORT
                ).show()
            } catch (e: Exception) {
                Log.w(TAG, "Could not show tile error toast", e)
            }
        }
        refreshTile()
    }

    private fun refreshTile() {
        val tile = qsTile ?: return
        try {
            val hidden = LauncherIconManager.isHidden(this)
            tile.state = if (hidden) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
            tile.label = getString(R.string.tile_toggle_icon_label)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                tile.subtitle = getString(
                    if (hidden) R.string.tile_subtitle_hidden else R.string.tile_subtitle_visible
                )
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                tile.stateDescription = getString(
                    if (hidden) R.string.tile_subtitle_hidden else R.string.tile_subtitle_visible
                )
            }
            tile.updateTile()
        } catch (e: Exception) {
            Log.e(TAG, "Failed to update Quick Settings tile", e)
        }
    }

    companion object {
        private const val TAG = "IconToggleTileService"
    }
}
