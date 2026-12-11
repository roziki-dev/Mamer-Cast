package com.mamercast.sender.data.audio

import android.content.Context
import android.media.AudioManager
import com.mamercast.sender.domain.model.AudioOutputMode

/**
 * Safely mutes the phone's media speaker when [AudioOutputMode.TV_ONLY] is active,
 * and restores the user's exact previous volume when casting ends.
 */
class PhoneAudioMuteController(context: Context) {
    private val audioManager = context.applicationContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    private var savedVolume: Int? = null
    private var wasMutedByUs: Boolean = false

    fun applyForMode(mode: AudioOutputMode) {
        if (mode != AudioOutputMode.TV_ONLY) {
            restore()
            return
        }
        if (wasMutedByUs) return

        runCatching {
            savedVolume = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
            audioManager.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_MUTE, 0)
            wasMutedByUs = true
        }
    }

    fun restore() {
        if (!wasMutedByUs) return
        wasMutedByUs = false
        val previous = savedVolume
        savedVolume = null

        runCatching {
            audioManager.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_UNMUTE, 0)
            if (previous != null) {
                audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, previous, 0)
            }
        }
    }
}
