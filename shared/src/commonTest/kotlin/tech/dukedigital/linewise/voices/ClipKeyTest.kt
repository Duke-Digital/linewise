package tech.dukedigital.linewise.voices

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

class ClipKeyTest {
    private val m = "supertonic-3-int8-2026-05-11"

    @Test fun sameLineSameVoiceSameKey() {
        assertEquals(ClipKey.of("Ten minutes.", 0, m), ClipKey.of("Ten minutes.", 0, m))
        assertEquals(16, ClipKey.of("Ten minutes.", 0, m).length)
    }

    @Test fun anythingThatChangesTheSoundChangesTheKey() {
        val k = ClipKey.of("Ten minutes.", 0, m)
        assertNotEquals(k, ClipKey.of("Ten minutes!", 0, m))
        assertNotEquals(k, ClipKey.of("Ten minutes.", 5, m))
        assertNotEquals(k, ClipKey.of("Ten minutes.", 0, "another-model"))
        assertNotEquals(k, ClipKey.of("Ten minutes.", 0, m, pronunciations = 1))
    }

    @Test fun aChangeThatSoundsTheSameKeepsTheKey() {
        // Curly and straight apostrophes are said alike, so an edit between them reuses the clip.
        assertEquals(ClipKey.of("It’s ten.", 0, m), ClipKey.of("It's ten.", 0, m))
    }
}
