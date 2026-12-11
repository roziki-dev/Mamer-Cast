package com.mamercast.tv.domain.port

import com.mamercast.tv.domain.model.TvSettings

interface TvSettingsRepository {
    fun load(): TvSettings
    fun save(settings: TvSettings)
}
