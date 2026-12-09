package tech.dukedigital.linewise.model

@kotlinx.serialization.Serializable
enum class HighlightColor { YELLOW, GREEN, BLUE, PINK, ORANGE }

/**
 * Marked text on an item: a character range of its text, with the text itself so the mark can be
 * found again after the line's wording changes ([Annotations.place]).
 */
@kotlinx.serialization.Serializable
data class Highlight(val item: ItemId, val start: Int, val end: Int, val color: HighlightColor, val quote: String)

/** The user's note on an item; one per item. */
@kotlinx.serialization.Serializable
data class Note(val item: ItemId, val text: String, val updatedMillis: Long = 0)

enum class AudioSource { GENERATED, RECORDING }

/**
 * Cache key for one generated clip. Speed is deliberately absent: it is applied at playback
 *, so changing speed never regenerates audio.
 */
data class AudioCacheKey(
    val normalisedText: String,
    val voiceId: String,
    val pitchOffset: Float,
    val pronunciationVersion: Int,
    val engineVersion: String,
)

data class AudioClip(
    val item: ItemId,
    val character: CharacterId?,
    val source: AudioSource,
    val filePath: String,
    val durationMillis: Long,
    val cacheKey: AudioCacheKey?,
)

data class Pronunciation(val written: String, val spoken: String, val engine: String?)

enum class PracticeResult { FIRST_TRY, NEEDED_HINT, NEEDED_REPEAT }

data class Progress(val item: ItemId, val attempts: Int, val lastResult: PracticeResult?, val lastPracticedMillis: Long?)

data class Revision(val number: Int, val dateMillis: Long, val source: RevisionSource, val summary: String)

enum class RevisionSource { IMPORT, PACKAGE, MANUAL }
