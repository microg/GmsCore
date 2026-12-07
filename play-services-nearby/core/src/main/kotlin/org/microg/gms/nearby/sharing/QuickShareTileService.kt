/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.nearby.sharing

import android.annotation.TargetApi
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import org.microg.gms.nearby.core.R

@TargetApi(Build.VERSION_CODES.N)
class QuickShareTileService : TileService() {

    private val prefs by lazy { QuickSharePreferences(this) }

    override fun onStartListening() {
        super.onStartListening()
        updateTile()
    }

    override fun onClick() {
        super.onClick()
        val nextEnabled = !prefs.isEnabled
        prefs.isEnabled = nextEnabled
        if (nextEnabled) {
            QuickShareReceiveService.start(this)
        } else {
            QuickShareReceiveService.stop(this)
        }
        updateTile()
    }

    private fun updateTile() {
        val tile = qsTile ?: return
        val enabled = prefs.isEnabled
        tile.label = getString(R.string.quick_share_title)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = if (enabled) {
                getString(R.string.quick_share_visibility_everyone)
            } else {
                getString(R.string.quick_share_tile_off)
            }
        }
        tile.state = if (enabled) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.updateTile()
    }
}
