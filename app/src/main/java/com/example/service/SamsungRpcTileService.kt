package com.example.service

import android.app.PendingIntent
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.example.MainActivity
import com.example.R
import com.example.SamRpcApp
import com.example.model.ConnectionState

/**
 * Quick Settings tile allowing instant one-tap toggling of Samsung Discord RPC from the shade.
 */
class SamsungRpcTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        refreshTile()
    }

    override fun onClick() {
        super.onClick()
        val controller = (application as SamRpcApp).rpcController
        if (!controller.config.value.hasToken) {
            openSettingsInApp()
            return
        }
        controller.toggleRpc()
        refreshTile()
    }

    private fun refreshTile() {
        val tile = qsTile ?: return
        val controller = (application as SamRpcApp).rpcController
        val runtime = controller.runtimeState.value
        val config = controller.config.value

        tile.label = getString(R.string.qs_tile_label)
        tile.icon = Icon.createWithResource(this, R.drawable.ic_tile_rpc)

        when {
            !config.hasToken -> {
                tile.state = Tile.STATE_INACTIVE
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    tile.subtitle = getString(R.string.qs_tile_setup_subtitle)
                }
            }

            runtime.connectionState is ConnectionState.Live -> {
                tile.state = Tile.STATE_ACTIVE
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val detected = if (config.autoDetectGames) runtime.detectedGame else null
                    val custom = config.customStatus.trim()
                    tile.subtitle = detected?.displayName
                        ?: custom.ifEmpty { getString(R.string.qs_tile_active_subtitle) }
                }
            }

            runtime.connectionState is ConnectionState.Connecting ||
                runtime.connectionState is ConnectionState.Reconnecting -> {
                tile.state = Tile.STATE_ACTIVE
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    tile.subtitle = getString(R.string.qs_tile_connecting_subtitle)
                }
            }

            else -> {
                tile.state = Tile.STATE_INACTIVE
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    tile.subtitle = getString(R.string.qs_tile_inactive_subtitle)
                }
            }
        }
        tile.updateTile()
    }

    private fun openSettingsInApp() {
        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(MainActivity.EXTRA_OPEN_SETTINGS, true)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val pendingIntent = PendingIntent.getActivity(
                this,
                42,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            startActivityAndCollapse(pendingIntent)
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }
}
