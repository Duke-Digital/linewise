package tech.dukedigital.linewise.speech

import kotlinx.serialization.Serializable

/**
 * Which microphone voice detection uses while sound plays to a Bluetooth device (a headset's
 * microphone is poor while it plays media). Remembered per output device, as a device preference.
 */
@Serializable
enum class MicChoice {
    /** The phone's own microphone; the headset keeps playing at full quality. The default. */
    PHONE,

    /** The headset's microphone; the headset drops to its call profile, so everything sounds like a phone call. */
    HEADSET,

    /** No microphone: timed waits. */
    NONE,
}

/** Where sound is going now. [id] is stable for one device and never leaves the phone. */
data class AudioOutput(val id: String, val name: String, val bluetooth: Boolean)

/** The platform's view of audio outputs. */
interface AudioRoutes {
    /** The device media sound goes to now, or null when it is the phone itself (or unknown). */
    fun current(): AudioOutput?

    /** The headset microphone can be used on this phone (Android 12 and later). */
    val headsetMicSupported: Boolean
}
