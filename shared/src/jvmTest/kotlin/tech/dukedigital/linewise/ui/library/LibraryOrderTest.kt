package tech.dukedigital.linewise.ui.library

import tech.dukedigital.linewise.data.LibraryEntry
import tech.dukedigital.linewise.model.PackageScriptId
import tech.dukedigital.linewise.model.Script
import tech.dukedigital.linewise.model.ScriptFormat
import tech.dukedigital.linewise.model.ScriptId
import kotlinx.coroutines.flow.first
import kotlin.test.Test
import kotlin.test.assertEquals

class LibraryOrderTest {
    private fun entry(id: String, title: String, added: Long, opened: Long, pinned: Boolean = false, archived: Boolean = false) =
        LibraryEntry(Script(ScriptId(id), title, ScriptFormat.PLAY, "en-US", null, 0, PackageScriptId("p$id"), archived, added, updatedAtMillis = 0, pinned = pinned, openedAtMillis = opened), 1, 1, 0)

    private val man = entry("1", "The Man from Earth", added = 1, opened = 50)
    private val frog = entry("2", "A Year with Frog and Toad", added = 3, opened = 10)
    private val les = entry("3", "Les Misérables", added = 2, opened = 30, pinned = true)
    private val music = entry("4", "The Music Man", added = 4, opened = 40, archived = true)
    private val all = listOf(man, frog, les, music)

    private fun titles(l: List<LibraryEntry>) = l.map { it.script.title }

    @Test fun pinnedFirstInEveryOrder() {
        assertEquals(listOf("Les Misérables", "The Man from Earth", "The Music Man", "A Year with Frog and Toad"), titles(LibraryOrder.sorted(all, LibrarySort.LAST_OPENED)))
        assertEquals(listOf("Les Misérables", "The Music Man", "A Year with Frog and Toad", "The Man from Earth"), titles(LibraryOrder.sorted(all, LibrarySort.DATE_ADDED)))
        // Filed without "The" and "A": Man, Music, Year.
        assertEquals(listOf("Les Misérables", "The Man from Earth", "The Music Man", "A Year with Frog and Toad"), titles(LibraryOrder.sorted(all, LibrarySort.TITLE)))
    }

    /** "Last opened" means opened, not edited: opening a script puts it first. */
    @Test fun openingAScriptPutsItFirst() = kotlinx.coroutines.runBlocking {
        val driver = app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver(app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver.IN_MEMORY)
        tech.dukedigital.linewise.db.LinewiseDatabase.Schema.create(driver)
        val scripts = tech.dukedigital.linewise.data.ScriptRepository(tech.dukedigital.linewise.data.createDatabase(driver), kotlinx.coroutines.Dispatchers.Unconfined)
        val first = scripts.create("First", ScriptFormat.PLAY, "en-US", null)
        Thread.sleep(5)
        scripts.create("Second", ScriptFormat.PLAY, "en-US", null)
        suspend fun order() = titles(LibraryOrder.sorted(scripts.library.first(), LibrarySort.LAST_OPENED))
        assertEquals(listOf("Second", "First"), order())
        Thread.sleep(5)
        scripts.markOpened(first)
        assertEquals(listOf("First", "Second"), order())
    }

    @Test fun searchFindsTitlesAndCastIgnoringCaseAndAccents() {
        val cast = mapOf(ScriptId("1") to listOf("JOHN", "EDITH"), ScriptId("4") to listOf("HAROLD HILL", "MARIAN"), ScriptId("3") to listOf("VALJEAN"))
        assertEquals(listOf("Les Misérables"), titles(LibraryOrder.search(all, "miserables", cast, LibrarySort.TITLE)))
        assertEquals(listOf("The Music Man"), titles(LibraryOrder.search(all, "marian", cast, LibrarySort.TITLE)))
        // Every word must match, in the title or the cast.
        assertEquals(listOf("The Man from Earth", "The Music Man"), titles(LibraryOrder.search(all, "man", cast, LibrarySort.TITLE)))
        assertEquals(listOf("The Man from Earth"), titles(LibraryOrder.search(all, "man edith", cast, LibrarySort.TITLE)))
        assertEquals(emptyList(), LibraryOrder.search(all, "   ", cast, LibrarySort.TITLE))
    }
}
