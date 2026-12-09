package tech.dukedigital.linewise.importer

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SongHeadingsTest {
    private val vocab = mapOf(
        "tacet" to 14, "facet" to 3, "part" to 12, "toad" to 400, "frog" to 380, "rescue" to 2, "christmas" to 3,
        "hill" to 1, "will" to 60, "he'll" to 12, "never" to 20, "know" to 30, "cookies" to 3, "seeds" to 6,
    )
    private val headingWords = mapOf("tacet" to 9, "facet" to 2, "part" to 10, "toad" to 4, "frog" to 3)
    private val names = setOf("frog", "toad")
    private fun clean(t: String) = SongHeadings.clean(t, vocab, headingWords, names)

    @Test fun punctuationAndNumbers() {
        assertEquals("2. Spring Part 1", clean("2. Spring Part]"))
        assertEquals("26. Shivers Part 1", clean("26. Shivers Part1"))
        assertEquals("30. Shivers Part 5 (Tacet)", clean("30. Shivers Part S (Tacet)"))
        assertEquals("14. Underwater Ballet (Tacet)", clean("14, Underwater Ballet (Tacet)"))
        assertEquals("22. Leaves: A Year With Frog and Toad", clean("22. Leaves: A Year With Frog and: Toad"))
        assertEquals("24. He'll Never Know (Reprise)", clean("24. He'll Never Know' (Reprise)"))
        assertEquals("40. Toad To the Rescue", clean("40. Toad To. the Rescue"))
        assertEquals("1. Opening (Tacet) – A Year", clean("1. Opening (Tacet)A Year"))
        assertEquals("1. Opening (Tacet) – A Year", clean("1. Opening (Tacet) = A Year"))
        assertEquals("41. Clock Music (Tacet)", clean("41. Clock Music (Tacet)’*"))
        assertEquals("38. I'm Coming Out", clean("38. l'm Coming Out"))
        assertEquals("12. Goin' Home", clean("12. Goin' Home"))
        assertEquals("38. I'm Coming Out", clean("38. T'm Coming Out"))
        assertEquals("41. Clock Music (Tacet)", clean("41. Clock Music(Tacet)"))
        assertEquals("30. Shivers Part 5 (Tacet)", clean("30. Shivers Part 5. (Tacet)"))
        assertEquals("23. He'll Never Know", clean("23. He'U Never Know"))
        assertEquals("24. He'll Never Know (Reprise)", clean("24. He'l Never Know (Reprise)"))
        assertEquals("7. Into Seeds (Tacet) – Seeds Part 1", clean("7. Into Seeds (Tacet) -Seeds Part 1"))
        assertEquals("1. Opening (Tacet) – A Year", clean("1: Opening (Tacet) -A Year"))
    }

    @Test fun misreadWords() {
        assertEquals("8. Seeds Part 2 (Tacet)", clean("8. Séeds Part 2 (Facet)"))
        assertEquals("18. Cookies", clean("18. CoOkies"))
        assertEquals("32. Letter Part 1", clean("32. Letter Pait 1"))
        assertEquals("40. Toad To the Rescue", clean("40. Toid To the Resciue"))
        assertEquals("39. Christmas Underscore", clean("39. Christinas Underscore"))
        // A short rare word is never turned into a common one.
        assertEquals("34. Down the Hill", clean("34. Down the Hill"))
        // A common word that only two titles share is no source of corrections.
        val hw = headingWords + ("know" to 2)
        assertEquals("31. Snow Ballet", SongHeadings.clean("31. Snow Ballet", vocab + ("know" to 30), hw, names))
        assertEquals("5. McNeil Waltz", clean("5. McNeil Waltz"))
    }

    @Test fun garbledNumbersFollowTheSequence() {
        assertEquals(5 to "5. Spring Scene Change (Tacet)", SongHeadings.recover("S. Spring Scene Change (Tacet)", 4))
        assertEquals(6 to "6. Planting Underscore (Tacet)", SongHeadings.recover("6:. Planting Underscore (Tacet)", 5))
        assertEquals(11 to "11. The Letter #1", SongHeadings.recover("Ll. The Letter #1", 10))
        assertEquals(12 to "12A. Reprise", SongHeadings.recover("12A. Reprise", 12))
        // Out of sequence, or a sentence: not a heading.
        assertNull(SongHeadings.recover("S. Spring Scene Change", 9))
        assertNull(SongHeadings.recover("5. Then he left.", 4))
        assertNull(SongHeadings.recover("I. don't know", 0))
    }

    @Test fun nearCopiesAgree() {
        val v = vocab + ("he" to 40)
        assertEquals(
            listOf("23. He'll Never Know", "24. He'll Never Know (Reprise)"),
            SongHeadings.agree(listOf("23. He' Never Know", "24. He'll Never Know (Reprise)"), v),
        )
    }

    @Test fun numberedTitlesAreNotContentsEntries() {
        assertEquals(false, Contents.isEntry("3. Spring Part 2"))
        assertEquals(true, Contents.isEntry("3. Spring Song 12"))
    }

    @Test fun hashNumberedHeadings() {
        val v = vocab + mapOf("ice" to 9, "lce" to 2, "eulalie" to 30)
        val n = names + "eulalie"
        assertEquals("12. Seventy-Six Trombones – Ballet", SongHeadings.clean("# 12 – Seventy-Six Trombones – Ballet", v, headingWords, n))
        assertEquals("41. Ice Cream Sociable", SongHeadings.clean("# 41 - lce Cream Sociable", v, headingWords, n))
        assertEquals("27. Eulalie's Ballet", SongHeadings.clean("# 27 - Eulalie's Ballet", v, headingWords, n))
        assertEquals(11 to "", SongHeadings.number("# 11 Seventy-Six Trombones"))
    }
}
