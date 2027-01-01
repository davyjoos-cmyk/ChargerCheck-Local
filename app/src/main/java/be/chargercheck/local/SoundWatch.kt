package be.chargercheck.local

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.AudioPlaybackConfiguration
import android.os.Build
import android.os.Handler

/**
 * Of er geluid speelt en of dat via Bluetooth gaat. Geen app, titel of toestelnaam, en geen extra recht.
 * Android meldt zelf wanneer er iets start, stopt of van uitgang wisselt.
 */
class SoundWatch(context: Context) {
    private val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    fun now(): Sound = when {
        !audio.isMusicActive -> Sound.SILENT
        outputs().any { it in BLUETOOTH } -> Sound.BLUETOOTH
        else -> Sound.DEVICE
    }

    /** Vanaf Android 13 de uitgang die echt gebruikt wordt, daarvoor alle verbonden uitgangen. */
    private fun outputs(): List<Int> = if (Build.VERSION.SDK_INT >= 33) {
        audio.getAudioDevicesForAttributes(MEDIA).map { it.type }
    } else {
        audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).map { it.type }
    }

    /** Roept [onChange] aan kort na elke wijziging; de stilte tussen twee nummers telt zo niet als stoppen. */
    fun start(handler: Handler, onChange: () -> Unit): () -> Unit {
        val check = Runnable(onChange)
        fun changed() {
            handler.removeCallbacks(check)
            handler.postDelayed(check, SETTLE_MS)
        }
        val playback = object : AudioManager.AudioPlaybackCallback() {
            override fun onPlaybackConfigChanged(configs: MutableList<AudioPlaybackConfiguration>?) = changed()
        }
        val devices = object : AudioDeviceCallback() {
            override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>?) = changed()
            override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>?) = changed()
        }
        audio.registerAudioPlaybackCallback(playback, handler)
        audio.registerAudioDeviceCallback(devices, handler)
        return {
            handler.removeCallbacks(check)
            audio.unregisterAudioPlaybackCallback(playback)
            audio.unregisterAudioDeviceCallback(devices)
        }
    }

    private companion object {
        const val SETTLE_MS = 3_000L
        val MEDIA: AudioAttributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build()
        val BLUETOOTH = setOf(
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLE_HEADSET,
            AudioDeviceInfo.TYPE_BLE_SPEAKER, AudioDeviceInfo.TYPE_BLE_BROADCAST
        )
    }
}
