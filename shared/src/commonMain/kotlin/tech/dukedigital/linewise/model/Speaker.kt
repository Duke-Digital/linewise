package tech.dukedigital.linewise.model

import kotlinx.serialization.Serializable
/**
 * How a printed cue resolves to people. The printed label is always kept,
 * so a line can be re-resolved when the cast or on-stage set changes.
 */
@Serializable
data class SpeakerRef(
    /** The label exactly as printed, for example "FARMER, WIFE". */
    val printed: String,
    val resolution: Resolution,
    /** Members the resolution produced, at import time or the last re-resolve. */
    val members: Set<CharacterId>,
    /** 0..1. Low values put the line in the review queue. */
    val confidence: Float = 1f,
) {
    @Serializable
    sealed interface Resolution {
        @Serializable data class Single(val character: CharacterId) : Resolution
        @Serializable data class ListOf(val characters: List<CharacterId>) : Resolution
        @Serializable data class NamedGroup(val group: GroupId) : Resolution
        /** "ALL", "EVERYONE": whoever the on-stage tracker says is present. */
        @Serializable data object OnStage : Resolution
        /** "ALL" when the tracker has no confident answer: everyone who appears in the scene. */
        @Serializable data object InScene : Resolution
        /** "BOTH", "ALL THREE". */
        @Serializable data class Counted(val count: Int) : Resolution
        /** Cue not matched yet. */
        @Serializable data object Unresolved : Resolution
    }

    val isShared: Boolean get() = members.size > 1

    /** A line is "mine" when its member set contains any of the user's characters. */
    fun isMine(myCharacters: Set<CharacterId>): Boolean = members.any { it in myCharacters }

    /** Mine and nobody else speaks it. */
    fun isSolelyMine(myCharacters: Set<CharacterId>): Boolean =
        members.isNotEmpty() && members.all { it in myCharacters }

    companion object {
        fun single(printed: String, character: CharacterId) =
            SpeakerRef(printed, Resolution.Single(character), setOf(character))
    }
}
