package tech.dukedigital.linewise.importer

import tech.dukedigital.linewise.model.HeadingLevel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class StructureTest {
    @Test fun musicCuesAreSongHeadings() {
        for (t in listOf(
            "Music 8: Snow", "Music 4A: Let Yourself Go (playoff)", "MUSIC 2: Happy Holiday - 1944",
            "Music 13, A-C: Blue Skies", "Music 18: Love You Didn’t Do Right By Me / How Deep is the Ocean?",
        )) assertEquals(HeadingLevel.SONG, Structure.headingLevel(t), t)
    }

    @Test fun speechMentioningMusicIsNot() {
        assertNull(Structure.headingLevel("Music is what I live for."))
        assertNull(Structure.headingLevel("Music, maestro!"))
    }

    @Test fun hashNumberedSongsAreHeadings() {
        for (t in listOf(
            "# 12 – Seventy-Six Trombones– Ballet (Orchestra)", "#7- Piano Lesson", "# 11 Seventy-Six Trombones (Harold, Townspeople)",
            "# 40 – Goodnight, My Someone & Seventy-Six Trombones (Double Reprise) (Marian, Harold)", "# 41 - lce Cream Sociable (Orchestra)",
        )) assertEquals(HeadingLevel.SONG, Structure.headingLevel(t), t)
        assertNull(Structure.headingLevel("#1 in the charts, they said."))
    }
}
