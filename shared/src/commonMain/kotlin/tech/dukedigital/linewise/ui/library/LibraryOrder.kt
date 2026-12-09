package tech.dukedigital.linewise.ui.library

import tech.dukedigital.linewise.data.LibraryEntry
import tech.dukedigital.linewise.model.ScriptId

/** How the library lists scripts; pinned scripts come first in every order. */
enum class LibrarySort { LAST_OPENED, TITLE, DATE_ADDED }

/** Library search and sort, kept apart from the screen so it can be tested. */
object LibraryOrder {
    /** [entries] in [sort] order, pinned first. */
    fun sorted(entries: List<LibraryEntry>, sort: LibrarySort): List<LibraryEntry> {
        val order = when (sort) {
            // A script that arrived and has not been opened since counts as opened when it arrived.
            LibrarySort.LAST_OPENED -> compareByDescending<LibraryEntry> { maxOf(it.script.openedAtMillis ?: 0L, it.script.createdAtMillis) }
            LibrarySort.DATE_ADDED -> compareByDescending { it.script.createdAtMillis }
            LibrarySort.TITLE -> compareBy<LibraryEntry> { titleKey(it.script.title) }.thenBy { it.script.title }
        }
        return entries.sortedWith(compareByDescending<LibraryEntry> { it.script.pinned }.then(order))
    }

    /**
     * The scripts whose title or cast matches every word of [query], case and accents ignored, in [sort] order.
     * A blank query matches nothing (the screen then shows the library as usual).
     */
    fun search(entries: List<LibraryEntry>, query: String, castNames: Map<ScriptId, List<String>>, sort: LibrarySort): List<LibraryEntry> {
        val words = fold(query).split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (words.isEmpty()) return emptyList()
        return sorted(entries.filter { e ->
            val text = fold(e.script.title + " " + castNames[e.script.id].orEmpty().joinToString(" "))
            words.all { it in text }
        }, sort)
    }

    /** A title as it is filed: without case and without a leading "The", "A" or "An", as libraries file them. */
    fun titleKey(title: String): String {
        val t = fold(title).trim()
        return listOf("the ", "a ", "an ").firstOrNull { t.startsWith(it) && t.length > it.length }?.let { t.removePrefix(it) } ?: t
    }

    private fun fold(s: String): String = tech.dukedigital.linewise.ui.TextFold.of(s)
}
