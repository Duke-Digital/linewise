package tech.dukedigital.linewise.model

import kotlinx.serialization.Serializable

enum class ScriptFormat { SCREENPLAY, PLAY, MUSICAL }

/** One imported or created script. */
data class Script(
    val id: ScriptId,
    val title: String,
    val format: ScriptFormat,
    /** BCP 47 language tag. Picks the voice list and speech-recognition language. */
    val language: String,
    val sourceFileName: String?,
    val revisionNumber: Int,
    val packageScriptId: PackageScriptId,
    val archived: Boolean,
    val createdAtMillis: Long,
    val updatedAtMillis: Long,
    /** Kept at the top of the library. */
    val pinned: Boolean = false,
    /** A picture the user chose for the cover: when it was chosen, naming its kept file. Null: the generated cover. */
    val coverStamp: Long? = null,
    /** Last opened on this phone; null when never opened since it arrived. */
    val openedAtMillis: Long? = null,
    /** Which part of the chosen cover picture shows. */
    val coverCrop: CoverCrop = CoverCrop.CENTRE,
)

@Serializable
enum class CharacterStatus { CONFIRMED, PROVISIONAL }

@Serializable
data class Character(
    val id: CharacterId,
    val name: String,
    /** OCR variants, abbreviations and alternative printings ("Mrs. Paroo", "MARIAN'S MOTHER"). */
    val aliases: Set<String> = emptySet(),
    val description: String? = null,
    /**
     * ARGB seed chosen by the user, or null for the palette colour at the character's place in the cast.
     * Only the hue and colourfulness are kept: the lightness is set per theme so text stays readable
     * (see CharacterColors). Never the only signal: the name is always shown alongside it.
     */
    val color: Long? = null,
    /** A natural voice, or null to assign one automatically. */
    val voiceId: String? = null,
    /** Added to the partner speed for this character, -0.5..0.5. */
    val speedOffset: Float = 0f,
    /** Added to the voice's pitch for this character, -0.5..0.5. */
    val pitchOffset: Float = 0f,
    val languageOverride: String? = null,
    val status: CharacterStatus = CharacterStatus.CONFIRMED,
    /** The user plays this character. A user can play several. */
    val isMine: Boolean = false,
    /** Highlight this character's lines in the reader. Null until the user chooses: then it follows [isMine]. */
    val highlight: Boolean? = null,
    /**
     * A voice of the phone's own speech engine, or null to assign one automatically: used while natural voices are off,
     * and for a line not ready in time. Kept apart from [voiceId] so choosing one does not lose the other.
     */
    val phoneVoiceId: String? = null,
    /** The gender the user says the character is, for automatic natural voices; null: as the script states, if it does. */
    val gender: tech.dukedigital.linewise.voices.Gender? = null,
) {
    /** Whether the reader highlights this character's lines and marks their name in stage directions. */
    val highlighted: Boolean get() = highlight ?: isMine
}

@kotlinx.serialization.Serializable
/**
 * How a group's lines sound: one voice, or CHORUS, up to three members each in their own voice at
 * once. LAYERED is unused (an earlier name for the same idea).
 */
enum class GroupVoiceMode { SINGLE, LAYERED, CHORUS }

/**
 * A named set of characters, such as THREE BIRDS or ENSEMBLE. Lines cued with the group's name
 * or an alias belong to its members.
 */
@kotlinx.serialization.Serializable
data class Group(
    val id: GroupId,
    val name: String,
    val members: Set<CharacterId>,
    /** Other printed forms of the group's name, so a re-import finds it ("BIRDS" for "THREE BIRDS"). */
    val aliases: Set<String> = emptySet(),
    /** Scene heading item ID to membership for that scene, overriding [members]. */
    val sceneMembership: Map<ItemId, Set<CharacterId>> = emptyMap(),
    val voiceMode: GroupVoiceMode = GroupVoiceMode.SINGLE,
    /** A natural voice for the group's lines, or null for its first member's voice (not the user's). */
    val voiceId: String? = null,
) {
    fun membersIn(scene: ItemId?): Set<CharacterId> = scene?.let { sceneMembership[it] } ?: members
}

/** User correction to the on-stage set, effective from [at] until the next override or scene boundary. */
data class StageOverride(val at: ItemId, val present: Set<CharacterId>)

@kotlinx.serialization.Serializable
enum class InfoBlockKind {
    FRONT_MATTER, CAST_TABLE, CREDITS, LICENSING_NOTICE, CHARACTER_DESCRIPTION, SYNOPSIS, SETTING, OTHER,
}

/** Script metadata shown in the Script info screen, never mixed into the dialogue. */
@kotlinx.serialization.Serializable
data class InfoBlock(
    val kind: InfoBlockKind,
    val title: String?,
    val text: String,
    val sourcePages: List<Int>,
)
