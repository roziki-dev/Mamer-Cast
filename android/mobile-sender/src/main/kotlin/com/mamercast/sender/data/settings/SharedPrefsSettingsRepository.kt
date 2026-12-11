package com.mamercast.sender.data.settings

import android.content.Context
import android.os.Build
import com.mamercast.sender.domain.model.AudioOutputMode
import com.mamercast.sender.domain.model.CastSettings
import com.mamercast.sender.domain.model.DiscoveredTv
import com.mamercast.sender.domain.model.ResolutionPreset
import com.mamercast.sender.domain.model.VideoCodecOption
import com.mamercast.sender.domain.port.SettingsRepository

class SharedPrefsSettingsRepository(context: Context) : SettingsRepository {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    override fun load(): CastSettings {
        val defaultName = Build.MODEL.orEmpty().ifBlank { "Android" }
        return CastSettings(
            videoCodec = VideoCodecOption.fromNameOrDefault(prefs.getString(KEY_VIDEO_CODEC, null)),
            resolution = ResolutionPreset.fromNameOrDefault(prefs.getString(KEY_RESOLUTION, null)),
            fps = prefs.getInt(KEY_FPS, 60).takeIf { it in listOf(30, 60) } ?: 60,
            bitrateMbps = prefs.getInt(KEY_BITRATE_MBPS, 4).coerceIn(1, 20),
            iFrameIntervalSec = prefs.getInt(KEY_IFRAME_SEC, 2).coerceIn(1, 10),
            dropStaleFrames = prefs.getBoolean(KEY_DROP_STALE, true),
            adaptiveBitrate = prefs.getBoolean(KEY_ADAPTIVE_BITRATE, true),
            audioMode = AudioOutputMode.fromNameOrDefault(prefs.getString(KEY_AUDIO_MODE, null)),
            deviceName = prefs.getString(KEY_DEVICE_NAME, defaultName).orEmpty().ifBlank { defaultName },
        )
    }

    override fun save(settings: CastSettings) {
        prefs.edit()
            .putString(KEY_VIDEO_CODEC, settings.videoCodec.name)
            .putString(KEY_RESOLUTION, settings.resolution.name)
            .putInt(KEY_FPS, settings.fps)
            .putInt(KEY_BITRATE_MBPS, settings.bitrateMbps)
            .putInt(KEY_IFRAME_SEC, settings.iFrameIntervalSec)
            .putBoolean(KEY_DROP_STALE, settings.dropStaleFrames)
            .putBoolean(KEY_ADAPTIVE_BITRATE, settings.adaptiveBitrate)
            .putString(KEY_AUDIO_MODE, settings.audioMode.name)
            .putString(KEY_DEVICE_NAME, settings.deviceName.trim())
            .apply()
    }

    override fun reset(): CastSettings {
        val lastTv = loadLastTv()
        prefs.edit().clear().apply()
        lastTv?.let { saveLastTv(it) }
        return load()
    }

    override fun loadLastTv(): DiscoveredTv? {
        val host = prefs.getString(KEY_LAST_TV_HOST, null)?.trim().orEmpty()
        val port = prefs.getInt(KEY_LAST_TV_PORT, 0)
        if (host.isEmpty() || port !in 1..65535) return null
        val name = prefs.getString(KEY_LAST_TV_NAME, host).orEmpty().ifBlank { host }
        return DiscoveredTv(serviceName = name, host = host, port = port)
    }

    override fun saveLastTv(tv: DiscoveredTv) {
        prefs.edit()
            .putString(KEY_LAST_TV_HOST, tv.host)
            .putInt(KEY_LAST_TV_PORT, tv.port)
            .putString(KEY_LAST_TV_NAME, tv.serviceName)
            .apply()
    }

    companion object {
        private const val PREFS_NAME = "mamercast_settings"
        private const val KEY_VIDEO_CODEC = "video_codec"
        private const val KEY_RESOLUTION = "resolution"
        private const val KEY_FPS = "fps"
        private const val KEY_BITRATE_MBPS = "bitrate_mbps"
        private const val KEY_IFRAME_SEC = "iframe_sec"
        private const val KEY_DROP_STALE = "drop_stale_frames"
        private const val KEY_ADAPTIVE_BITRATE = "adaptive_bitrate"
        private const val KEY_AUDIO_MODE = "audio_mode"
        private const val KEY_DEVICE_NAME = "device_name"
        private const val KEY_LAST_TV_HOST = "last_tv_host"
        private const val KEY_LAST_TV_PORT = "last_tv_port"
        private const val KEY_LAST_TV_NAME = "last_tv_name"
    }
}
