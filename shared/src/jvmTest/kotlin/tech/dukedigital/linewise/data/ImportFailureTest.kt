package tech.dukedigital.linewise.data

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import tech.dukedigital.linewise.db.LinewiseDatabase
import tech.dukedigital.linewise.importer.DocumentWords
import tech.dukedigital.linewise.importer.ImportController
import tech.dukedigital.linewise.importer.ImportFailure
import tech.dukedigital.linewise.importer.ImportState
import tech.dukedigital.linewise.importer.PageKind
import tech.dukedigital.linewise.importer.PageWords
import tech.dukedigital.linewise.importer.Word
import java.util.Properties
import kotlin.test.Test
import kotlin.test.assertEquals

class ImportFailureTest {
    private fun controller(scope: kotlinx.coroutines.CoroutineScope): ImportController {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY, Properties())
        LinewiseDatabase.Schema.create(driver)
        return ImportController(scope, ScriptRepository(createDatabase(driver), Dispatchers.Unconfined), Dispatchers.Unconfined)
    }

    private fun page(n: Int, kind: PageKind, words: List<String> = emptyList()) = PageWords(
        "$n", n - 1, kind, 0.77f, words.mapIndexed { i, t -> Word(t, 100f + i * 80, 100f, 170f + i * 80, 115f) },
    )

    private suspend fun failure(doc: DocumentWords, scope: kotlinx.coroutines.CoroutineScope): ImportFailure? {
        val c = controller(scope)
        c.start("x.pdf", { doc })
        return (c.state.first { it is ImportState.Failed || it is ImportState.Done } as? ImportState.Failed)?.reason
    }

    @Test fun aScoreBookSaysItIsMusic() = runTest {
        // A title page, then sheet music: no dialogue to rehearse.
        val score = DocumentWords("score.pdf", listOf(page(1, PageKind.OCR, listOf("PIANO", "CONDUCTOR"))) + (2..9).map { page(it, PageKind.MUSIC) })
        assertEquals(ImportFailure.MUSIC_ONLY, failure(score, backgroundScope))
    }

    @Test fun aPdfWithNoTextSaysSo() = runTest {
        val blank = DocumentWords("blank.pdf", (1..3).map { page(it, PageKind.BLANK) })
        assertEquals(ImportFailure.NO_TEXT, failure(blank, backgroundScope))
    }
}
