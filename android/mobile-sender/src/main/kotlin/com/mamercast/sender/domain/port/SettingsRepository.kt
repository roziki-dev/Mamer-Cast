package com.mamercast.sender.domain.port

import com.mamercast.sender.domain.model.CastSettings
import com.mamercast.sender.domain.model.DiscoveredTv

interface SettingsRepository {
    fun load(): CastSettings
    fun save(settings: CastSettings)
    fun reset(): CastSettings
    fun loadLastTv(): DiscoveredTv?
    fun saveLastTv(tv: DiscoveredTv)
}
