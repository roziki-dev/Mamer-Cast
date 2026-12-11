package com.mamercast.sender.presentation

import android.os.Bundle
import android.view.View
import android.widget.EditText
import android.widget.RadioButton
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.switchmaterial.SwitchMaterial
import com.mamercast.sender.R
import com.mamercast.sender.data.settings.SharedPrefsSettingsRepository
import com.mamercast.sender.domain.model.CastSettings
import com.mamercast.sender.domain.model.ResolutionPreset
import com.mamercast.sender.domain.port.SettingsRepository

class SettingsActivity : AppCompatActivity() {

    private lateinit var repository: SettingsRepository

    private lateinit var rb480p: RadioButton
    private lateinit var rb720p: RadioButton
    private lateinit var rb1080p: RadioButton
    private lateinit var rb30fps: RadioButton
    private lateinit var rb60fps: RadioButton
    private lateinit var tvBitrateValue: TextView
    private lateinit var sbBitrate: SeekBar
    private lateinit var rbKf1s: RadioButton
    private lateinit var rbKf2s: RadioButton
    private lateinit var rbKf4s: RadioButton
    private lateinit var swDropStale: SwitchMaterial
    private lateinit var etDeviceName: EditText

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)

        repository = SharedPrefsSettingsRepository(this)

        rb480p = findViewById(R.id.rb480p)
        rb720p = findViewById(R.id.rb720p)
        rb1080p = findViewById(R.id.rb1080p)
        rb30fps = findViewById(R.id.rb30fps)
        rb60fps = findViewById(R.id.rb60fps)
        tvBitrateValue = findViewById(R.id.tvBitrateValue)
        sbBitrate = findViewById(R.id.sbBitrate)
        rbKf1s = findViewById(R.id.rbKf1s)
        rbKf2s = findViewById(R.id.rbKf2s)
        rbKf4s = findViewById(R.id.rbKf4s)
        swDropStale = findViewById(R.id.swDropStale)
        etDeviceName = findViewById(R.id.etDeviceName)

        sbBitrate.setOnSeekBarChangeListener(
            object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    val mbps = progress + MIN_BITRATE_MBPS
                    tvBitrateValue.text = "$mbps Mbps"
                }

                override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
                override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
            },
        )

        findViewById<View>(R.id.btnBack).setOnClickListener { finish() }

        findViewById<View>(R.id.btnSaveSettings).setOnClickListener {
            repository.save(collectFromUi())
            Toast.makeText(this, "Settings saved (applies on next cast)", Toast.LENGTH_SHORT).show()
            finish()
        }

        findViewById<View>(R.id.btnResetSettings).setOnClickListener {
            val defaults = repository.reset()
            bindToUi(defaults)
            Toast.makeText(this, "Settings reset to defaults", Toast.LENGTH_SHORT).show()
        }

        bindToUi(repository.load())
    }

    private fun bindToUi(settings: CastSettings) {
        when (settings.resolution) {
            ResolutionPreset.SD_480P -> rb480p.isChecked = true
            ResolutionPreset.HD_720P -> rb720p.isChecked = true
            ResolutionPreset.FHD_1080P -> rb1080p.isChecked = true
        }
        if (settings.fps <= 30) rb30fps.isChecked = true else rb60fps.isChecked = true

        val clampedMbps = settings.bitrateMbps.coerceIn(MIN_BITRATE_MBPS, MAX_BITRATE_MBPS)
        sbBitrate.progress = clampedMbps - MIN_BITRATE_MBPS
        tvBitrateValue.text = "$clampedMbps Mbps"

        when {
            settings.iFrameIntervalSec <= 1 -> rbKf1s.isChecked = true
            settings.iFrameIntervalSec >= 4 -> rbKf4s.isChecked = true
            else -> rbKf2s.isChecked = true
        }

        swDropStale.isChecked = settings.dropStaleFrames
        etDeviceName.setText(settings.deviceName)
    }

    private fun collectFromUi(): CastSettings {
        val resolution = when {
            rb480p.isChecked -> ResolutionPreset.SD_480P
            rb1080p.isChecked -> ResolutionPreset.FHD_1080P
            else -> ResolutionPreset.HD_720P
        }
        val fps = if (rb30fps.isChecked) 30 else 60
        val bitrateMbps = sbBitrate.progress + MIN_BITRATE_MBPS
        val keyframeSec = when {
            rbKf1s.isChecked -> 1
            rbKf4s.isChecked -> 4
            else -> 2
        }
        return CastSettings(
            resolution = resolution,
            fps = fps,
            bitrateMbps = bitrateMbps,
            iFrameIntervalSec = keyframeSec,
            dropStaleFrames = swDropStale.isChecked,
            deviceName = etDeviceName.text.toString().trim(),
        )
    }

    companion object {
        private const val MIN_BITRATE_MBPS = 1
        private const val MAX_BITRATE_MBPS = 12
    }
}
