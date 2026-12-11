package com.mamercast.tv.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.content.ContextCompat
import com.mamercast.tv.data.settings.SharedPrefsTvSettingsRepository

class BootCompletedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action != Intent.ACTION_BOOT_COMPLETED && action != ACTION_QUICKBOOT_POWERON) return

        val settings = SharedPrefsTvSettingsRepository(context).load()
        if (!settings.autoStartOnBoot) {
            Log.i(TAG, "Auto-start on boot is disabled; skipping")
            return
        }

        Log.i(TAG, "TV booted — starting MamerCast TV background service")
        val serviceIntent = Intent(context, CastReceiverService::class.java).apply {
            this.action = CastReceiverService.ACTION_START
        }
        runCatching { ContextCompat.startForegroundService(context, serviceIntent) }
            .onFailure { Log.e(TAG, "Failed to start CastReceiverService on boot", it) }
    }

    companion object {
        private const val TAG = "BootCompletedReceiver"
        private const val ACTION_QUICKBOOT_POWERON = "android.intent.action.QUICKBOOT_POWERON"
    }
}
