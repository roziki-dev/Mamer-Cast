package com.mamercast.sender.service

import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.mamercast.sender.data.settings.SharedPrefsSettingsRepository
import com.mamercast.sender.domain.model.CastState
import com.mamercast.sender.domain.usecase.CastSessionController
import com.mamercast.sender.presentation.MainActivity

/**
 * Quick Settings Tile in the Android status bar for 1-tap start/stop Mamer Cast.
 */
class CastQuickSettingsTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        refreshTile()
    }

    override fun onClick() {
        super.onClick()
        when (CastSessionController.state.value) {
            is CastState.Streaming,
            is CastState.Connecting -> {
                startService(
                    Intent(this, ScreenCastService::class.java).apply {
                        action = ScreenCastService.ACTION_STOP
                    },
                )
                refreshTile()
            }
            CastState.Idle,
            is CastState.Error -> {
                val launchIntent = Intent(this, MainActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    putExtra(MainActivity.EXTRA_QUICK_CAST_LAST_TV, true)
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    val pendingIntent = PendingIntent.getActivity(
                        this,
                        REQUEST_CODE_QS,
                        launchIntent,
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                    )
                    startActivityAndCollapse(pendingIntent)
                } else {
                    @Suppress("DEPRECATION")
                    startActivityAndCollapse(launchIntent)
                }
            }
        }
    }

    private fun refreshTile() {
        val tile = qsTile ?: return
        val lastTv = SharedPrefsSettingsRepository(this).loadLastTv()

        when (val state = CastSessionController.state.value) {
            is CastState.Streaming -> {
                tile.state = Tile.STATE_ACTIVE
                tile.label = "Mamer Cast"
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    tile.subtitle = state.target
                }
            }
            is CastState.Connecting -> {
                tile.state = Tile.STATE_ACTIVE
                tile.label = "Connecting..."
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    tile.subtitle = state.target
                }
            }
            CastState.Idle,
            is CastState.Error -> {
                tile.state = Tile.STATE_INACTIVE
                tile.label = "Mamer Cast"
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    tile.subtitle = lastTv?.serviceName ?: "Tap to cast"
                }
            }
        }
        tile.updateTile()
    }

    companion object {
        private const val REQUEST_CODE_QS = 3001

        fun requestTileUpdate(context: Context) {
            runCatching {
                requestListeningState(
                    context,
                    ComponentName(context, CastQuickSettingsTileService::class.java),
                )
            }
        }
    }
}
