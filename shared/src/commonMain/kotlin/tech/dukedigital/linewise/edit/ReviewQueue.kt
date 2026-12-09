package tech.dukedigital.linewise.edit

import tech.dukedigital.linewise.importer.ReviewEntry
import tech.dukedigital.linewise.model.CharacterStatus
import tech.dukedigital.linewise.model.ImportFlag
import tech.dukedigital.linewise.model.Item

/**
 * Which review entries still need a decision. Entries about lines and
 * characters close when the script no longer has the doubt (the user set the speaker, kept or merged the
 * character), and reopen if that edit is undone. Page-level notices close only when dismissed.
 */
object ReviewQueue {
    fun isOpen(e: ReviewEntry, doc: ScriptDocument): Boolean = when (e) {
        is ReviewEntry.ProvisionalCharacter -> doc.character(e.character)?.status == CharacterStatus.PROVISIONAL
        is ReviewEntry.LowConfidenceCue -> doc.item(e.item)?.import?.flags?.contains(ImportFlag.LOW_CONFIDENCE_CUE) == true
        is ReviewEntry.UnsureWhoSpeaks -> doc.item(e.item)?.import?.flags?.contains(ImportFlag.UNSURE_ON_STAGE) == true
        is ReviewEntry.UnplacedText -> doc.item(e.item) is Item.Unclassified
        // Open until dismissed, or until the user deletes the item.
        is ReviewEntry.KeptFromBefore -> doc.item(e.item) != null
        is ReviewEntry.PageOrderIssue, is ReviewEntry.PagesWithoutText, is ReviewEntry.MusicPagesSkipped -> true
    }

    /** Open entries, with dismissed page-level notices left out. */
    fun open(state: SessionState) = state.review.filter { !it.dismissed && isOpen(it.entry, state.doc) }
}
