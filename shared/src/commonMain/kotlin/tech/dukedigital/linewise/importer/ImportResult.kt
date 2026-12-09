package tech.dukedigital.linewise.importer

import kotlinx.serialization.Serializable
import tech.dukedigital.linewise.model.Character
import tech.dukedigital.linewise.model.CharacterId
import tech.dukedigital.linewise.model.Group
import tech.dukedigital.linewise.model.InfoBlock
import tech.dukedigital.linewise.model.Item
import tech.dukedigital.linewise.model.ItemId
import tech.dukedigital.linewise.model.ScriptFormat

/** Everything an import produces. Nothing is stored until the user has seen the review queue. */
data class ImportResult(
    val title: String,
    val format: ScriptFormat,
    val characters: List<Character>,
    val groups: List<Group>,
    val items: List<Item>,
    val infoBlocks: List<InfoBlock>,
    val review: List<ReviewEntry>,
    val report: ImportReport,
    /** Notes the source carries (Fountain's notes and synopses), saved as the user's notes on these items. */
    val notes: Map<ItemId, String> = emptyMap(),
)

/** One thing the user should decide after import. */
@Serializable
sealed interface ReviewEntry {
    /** A character seen too rarely to be sure it is real. */
    @Serializable
    data class ProvisionalCharacter(val character: CharacterId, val lineCount: Int, val firstItem: ItemId?) : ReviewEntry

    /** A cue matched to a character by close spelling rather than exactly. */
    @Serializable
    data class LowConfidenceCue(val item: ItemId, val printed: String, val resolvedTo: CharacterId) : ReviewEntry

    /** A collective cue ("GROUP", "ALL") resolved from a best guess about who is present. */
    @Serializable
    data class UnsureWhoSpeaks(val item: ItemId, val printed: String) : ReviewEntry

    /** Text inside the script body that could not be placed. Never played. */
    @Serializable
    data class UnplacedText(val item: ItemId) : ReviewEntry

    /** File order disagrees with printed page numbers, or numbers are missing. */
    @Serializable
    data class PageOrderIssue(val report: PageOrderReport) : ReviewEntry

    /** Pages with no readable text (images, or scans awaiting OCR). */
    @Serializable
    data class PagesWithoutText(val pages: List<String>) : ReviewEntry

    /** After a re-import: the user's edited or added item, which the new import had no match for. Kept as it was. */
    @Serializable
    data class KeptFromBefore(val item: ItemId) : ReviewEntry

    /** Sheet-music pages, kept as images and skipped for dialogue. */
    @Serializable
    data class MusicPagesSkipped(val pages: List<String>) : ReviewEntry
}

/** Numbers for the confidence report and the harness. */
data class ImportReport(
    val pages: Int,
    val pagesWithText: Int,
    val bodyPages: IntRange?,
    val cueStyles: Map<CueStyle, Int>,
    val boldCues: Boolean,
    val furnitureRemoved: Map<String, Int>,
)
