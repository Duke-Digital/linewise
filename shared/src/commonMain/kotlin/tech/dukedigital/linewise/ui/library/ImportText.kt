package tech.dukedigital.linewise.ui.library

import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import tech.dukedigital.linewise.importer.ImportFailure
import tech.dukedigital.linewise.importer.ImportState
import tech.dukedigital.linewise.resources.*

/** The words for an import's progress or result, shared by the library card and the platform notification. */
class ImportText(val title: String, val detail: String?)

/** Outside composition, for example a notification posted while the app is in the background. */
suspend fun importText(state: ImportState): ImportText = when (state) {
    is ImportState.Running -> ImportText(
        getString(if (state.reimport) Res.string.reimport_running else Res.string.import_running, state.fileName),
        when {
            state.processing -> getString(Res.string.import_processing)
            state.pages > 0 -> getString(Res.string.import_progress, state.page, state.pages)
            else -> getString(Res.string.import_starting)
        },
    )
    is ImportState.Done -> ImportText(
        getString(Res.string.import_done, state.fileName),
        getString(Res.string.import_done_detail, org.jetbrains.compose.resources.getPluralString(Res.plurals.cast_lines, state.lines, state.lines), state.toReview),
    )
    is ImportState.Reimported -> ImportText(
        getString(Res.string.reimport_done, state.fileName),
        getString(Res.string.reimport_done_detail, org.jetbrains.compose.resources.getPluralString(Res.plurals.cast_lines, state.lines, state.lines), state.keptEdits, state.toReview),
    )
    is ImportState.Failed -> ImportText(getString(Res.string.import_failed, state.fileName), getString(failureText(state.reason)))
}

internal fun failureText(reason: ImportFailure): StringResource = when (reason) {
    ImportFailure.PASSWORD_PROTECTED -> Res.string.import_failed_password
    ImportFailure.UNREADABLE -> Res.string.import_failed_unreadable
    ImportFailure.NO_TEXT -> Res.string.import_failed_no_text
    ImportFailure.NO_DIALOGUE -> Res.string.import_failed_no_dialogue
    ImportFailure.MUSIC_ONLY -> Res.string.import_failed_music_only
}

/** Labels for the import notification and its channel. */
suspend fun importChannelName(): String = getString(Res.string.import_channel)
suspend fun importCancelLabel(): String = getString(Res.string.action_cancel)
