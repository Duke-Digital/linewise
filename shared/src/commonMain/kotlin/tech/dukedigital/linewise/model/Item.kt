package tech.dukedigital.linewise.model

import kotlinx.serialization.Serializable

/** Where an item came from in the source document, for the review and source views. */
@Serializable
data class SourceRef(
    /** Page index in the source document, after spread splitting (for example "12" or "12L"). */
    val page: String,
    /** Bounding box in the 0..1000 normalised page space. */
    val box: Box,
    /** For OCR pages, the scan's tilt in degrees: [box] fits the page straightened by this much. */
    val skew: Float = 0f,
)

@Serializable
data class Box(val x0: Float, val y0: Float, val x1: Float, val y1: Float)

/** Import confidence and the reasons an item was flagged for review. */
@Serializable
data class ImportInfo(
    val confidence: Float = 1f,
    val flags: Set<ImportFlag> = emptySet(),
    val source: List<SourceRef> = emptyList(),
)

@Serializable
enum class ImportFlag {
    LOW_CONFIDENCE_CUE, PROVISIONAL_SPEAKER, UNSURE_ON_STAGE, COUNT_MISMATCH, UNALIGNED_LANES, EDITED,
}

@Serializable
enum class SungState { SUNG, SPOKEN, UNKNOWN }

/** An inline parenthetical such as "(smiles)" kept inside a line, as a character range of [Item.Line.text]. */
@Serializable
data class Span(val start: Int, val end: Int)

@Serializable
enum class HeadingLevel { ACT, SCENE, SONG }

/** One entry in script order. Every item, including lines inside lanes, has a stable ID. */
@Serializable
sealed interface Item {
    val id: ItemId
    val import: ImportInfo

    @Serializable
    data class Line(
        override val id: ItemId,
        val speaker: SpeakerRef,
        val text: String,
        val sung: SungState = SungState.UNKNOWN,
        val parentheticals: List<Span> = emptyList(),
        /** The text and label as imported, so a bad edit can be reverted. Null for user-created lines. */
        val original: Original? = null,
        override val import: ImportInfo = ImportInfo(),
        /** Left out of rehearsals (for example lyrics, for someone who runs songs separately). */
        val skipped: Boolean = false,
        /**
         * Said by several characters at once, each saying a different sentence of it over the others:
         * a crowd's lines printed as one speech. Otherwise they all say the same words.
         */
        val split: Boolean = false,
    ) : Item

    @Serializable
    data class Direction(
        override val id: ItemId,
        val text: String,
        /** Characters the direction names, which feed the on-stage tracker. */
        val mentions: Set<CharacterId> = emptySet(),
        val original: Original? = null,
        override val import: ImportInfo = ImportInfo(),
    ) : Item

    @Serializable
    data class Heading(
        override val id: ItemId,
        val level: HeadingLevel,
        val title: String,
        override val import: ImportInfo = ImportInfo(),
    ) : Item

    /** Two to four lanes shown and played side by side. */
    @Serializable
    data class ParallelBlock(
        override val id: ItemId,
        val lanes: List<Lane>,
        override val import: ImportInfo = ImportInfo(),
    ) : Item {
        init {
            require(lanes.size in 2..MAX_LANES) { "A parallel block has 2 to $MAX_LANES lanes, got ${lanes.size}" }
        }

        companion object { const val MAX_LANES = 4 }
    }

    /** Text the importer could not place. Shown in the review queue, never played. */
    @Serializable
    data class Unclassified(
        override val id: ItemId,
        val text: String,
        override val import: ImportInfo = ImportInfo(),
    ) : Item

    @Serializable
    data class Original(val text: String, val label: String?)
}

@Serializable
data class Lane(
    /** Printed lane label, for example "WOMEN" from a header row. */
    val label: String?,
    val lines: List<Item.Line>,
    /** Line ID to printed row index, so lines in different lanes on the same row play together. */
    val rowOf: Map<ItemId, Int> = emptyMap(),
)

/**
 * The block's lines in printed-row order: each row across the lanes, left to right. Lanes without row numbers
 * (made or edited by hand) come lane after lane.
 */
fun Item.ParallelBlock.linesInRowOrder(lanes: List<Lane> = this.lanes): List<Item.Line> {
    if (lanes.size < 2 || lanes.any { lane -> lane.lines.any { it.id !in lane.rowOf } }) return lanes.flatMap { it.lines }
    return lanes.flatMapIndexed { k, lane -> lane.lines.map { Triple(lane.rowOf.getValue(it.id), k, it) } }
        .sortedWith(compareBy({ it.first }, { it.second })).map { it.third }
}

/** Every line in the item list, including lines inside parallel lanes, in script order. */
fun List<Item>.allLines(): Sequence<Item.Line> = asSequence().flatMap { item ->
    when (item) {
        is Item.Line -> sequenceOf(item)
        is Item.ParallelBlock -> item.lanes.asSequence().flatMap { it.lines }
        else -> emptySequence()
    }
}
