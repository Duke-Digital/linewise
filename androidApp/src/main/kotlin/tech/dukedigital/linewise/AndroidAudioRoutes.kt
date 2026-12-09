package tech.dukedigital.linewise

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import tech.dukedigital.linewise.speech.AudioOutput
import tech.dukedigital.linewise.speech.AudioRoutes

/**
 * Audio outputs and the headset microphone.
 *
 * The headset microphone needs the headset in its call profile: Linewise makes it the communication device (Android
 * 12+) and keeps it there between the user's turns, releasing it [LINGER_MILLIS] after the last one, so the profile
 * does not switch back and forth around every partner line. While it is held, partner voices play through the call
 * profile too ([headsetHeld], read by [AndroidVoice]).
 */
class AndroidAudioRoutes(context: Context) : AudioRoutes {
    private val audio = context.getSystemService(AudioManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    private var holders = 0
    private val release = Runnable { if (holders == 0) dropHeadset() }

    @Volatile var headsetHeld = false
        private set

    override val headsetMicSupported: Boolean get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

    override fun current(): AudioOutput? {
        val device = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val media = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build()
            audio.getAudioDevicesForAttributes(media).firstOrNull()
        } else {
            audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).firstOrNull { it.type in BLUETOOTH_OUT }
                ?: audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).firstOrNull { it.type in WIRED_OUT }
        } ?: return null
        if (device.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER || device.type == AudioDeviceInfo.TYPE_BUILTIN_EARPIECE) return null
        val bluetooth = device.type in BLUETOOTH_OUT || device.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO
        val name = device.productName?.toString()?.takeIf { it.isNotBlank() } ?: "Headphones"
        val address = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) device.address.takeIf { it.isNotBlank() } else null
        return AudioOutput(id = (if (bluetooth) "bt:" else "out:") + (address ?: name), name = name, bluetooth = bluetooth)
    }

    /** The phone's own microphone, to pin recording to it. */
    fun builtInMic(): AudioDeviceInfo? = audio.getDevices(AudioManager.GET_DEVICES_INPUTS).firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_MIC }

    /**
     * Puts the Bluetooth headset in its call profile for its microphone; returns the headset's input, or null when
     * it cannot (no headset, or Android 11 and older). Pair with [releaseHeadset].
     */
    fun holdHeadset(): AudioDeviceInfo? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return null
        main.removeCallbacks(release)
        val target = audio.availableCommunicationDevices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BLE_HEADSET } // LE Audio first
            ?: audio.availableCommunicationDevices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO }
            ?: return null
        if (audio.communicationDevice?.id != target.id) {
            audio.mode = AudioManager.MODE_IN_COMMUNICATION
            if (!audio.setCommunicationDevice(target)) {
                audio.mode = AudioManager.MODE_NORMAL
                return null
            }
        }
        holders++
        headsetHeld = true
        return audio.getDevices(AudioManager.GET_DEVICES_INPUTS).firstOrNull { it.type == target.type && it.address == target.address }
            ?: audio.getDevices(AudioManager.GET_DEVICES_INPUTS).firstOrNull { it.type == target.type }
    }

    fun releaseHeadset() {
        holders = (holders - 1).coerceAtLeast(0)
        if (holders == 0) {
            main.removeCallbacks(release)
            main.postDelayed(release, LINGER_MILLIS)
        }
    }

    private fun dropHeadset() {
        if (!headsetHeld || Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        audio.clearCommunicationDevice()
        audio.mode = AudioManager.MODE_NORMAL
        headsetHeld = false
    }

    companion object {
        /** How long the headset stays in its call profile after a turn: longer than most runs of partner lines. */
        const val LINGER_MILLIS = 20_000L
        // Newer device types are plain numbers copied in at build time: on older Android nothing has them, which is right.
        @android.annotation.SuppressLint("InlinedApi")
        private val BLUETOOTH_OUT = setOf(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLE_HEADSET, AudioDeviceInfo.TYPE_BLE_SPEAKER, AudioDeviceInfo.TYPE_HEARING_AID)
        private val WIRED_OUT = setOf(AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_USB_HEADSET)
    }
}
