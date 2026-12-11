package com.mamercast.tv.data.settings

import android.content.Context
import com.mamercast.tv.domain.model.TvSettings
import com.mamercast.tv.domain.port.TvSettingsRepository

class SharedPrefsTvSettingsRepository(context: Context) : TvSettingsRepository {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    override fun load(): TvSettings = TvSettings(
        autoStartOnBoot = prefs.getBoolean(KEY_AUTO_START, true),
        runInBackground = prefs.getBoolean(KEY_RUN_IN_BACKGROUND, true),
    )

    override fun save(settings: TvSettings) {
        prefs.edit()
            .putBoolean(KEY_AUTO_START, settings.autoStartOnBoot)
            .putBoolean(KEY_RUN_IN_BACKGROUND, settings.runInBackground)
            .apply()
    }

    companion object {
        private const val PREFS_NAME = "mamercast_tv_settings"
        private const val KEY_AUTO_START = "auto_start_on_boot"
        private const val KEY_RUN_IN_BACKGROUND = "run_in_background"
    }
}
