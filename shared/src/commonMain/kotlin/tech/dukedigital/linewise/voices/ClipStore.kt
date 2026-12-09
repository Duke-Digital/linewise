package tech.dukedigital.linewise.voices

import kotlinx.coroutines.flow.StateFlow
import tech.dukedigital.linewise.model.ScriptId

/**
 * Generated lines kept on the device, per script. A line
 * is found again by [ClipKey]: the same text in the same voice from the same model and pronunciations is the same
 * audio. Speed and pitch are applied at playback, so they are not part of it.
 */
interface ClipStore {
    suspend fun get(script: ScriptId, key: String): Clip?
    /** Whether the line is stored, without reading it. */
    suspend fun has(script: ScriptId, key: String): Boolean
    suspend fun put(script: ScriptId, key: String, clip: Clip)
    /** Bytes stored for each script that has any, kept up to date. */
    val sizes: StateFlow<Map<ScriptId, Long>>
    suspend fun clear(script: ScriptId)
    /**
     * Removes the script's stored lines whose keys are not in [keep]: lines edited, re-voiced or respelled since they
     * were made, and lines from an older model. Returns the bytes freed.
     */
    suspend fun retain(script: ScriptId, keep: Set<String>): Long
}

object ClipKey {
    /**
     * The key for [text] in voice [sid] from model [modelId] with pronunciation dictionary [pronunciations] (and its version).
     * The text is the prepared text, so a change that does not change what is said keeps the clip.
     * 64-bit FNV-1a of all four, as 16 hex digits: unique enough within one script's few thousand lines.
     */
    fun of(text: String, sid: Int, modelId: String, pronunciations: Int = 0): String {
        val s = "$modelId|$sid|$pronunciations|${SpeechText.prepare(text)}"
        var h = -0x340d631b7bdddcdbL // FNV offset basis
        for (b in s.encodeToByteArray()) {
            h = h xor (b.toLong() and 0xff)
            h *= 0x100000001b3L
        }
        return h.toULong().toString(16).padStart(16, '0')
    }
}
