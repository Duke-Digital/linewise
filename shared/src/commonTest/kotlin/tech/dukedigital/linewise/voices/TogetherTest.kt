package tech.dukedigital.linewise.voices

import kotlin.test.Test
import kotlin.test.assertEquals

class TogetherTest {
    @Test fun sentencesAreDealtOutInTurn() {
        val text = "Where were you? We waited! \"Not again.\" Fine… Go home."
        assertEquals(listOf("Where were you?", "We waited!", "\"Not again.\"", "Fine…", "Go home."), Together.sentences(text))
        assertEquals(listOf("Where were you? \"Not again.\" Go home.", "We waited! Fine…"), Together.parts(text, 2))
        assertEquals(listOf("Where were you? Fine…", "We waited! Go home.", "\"Not again.\""), Together.parts(text, 3))
    }

    @Test fun fewerSentencesThanVoicesGiveFewerParts() {
        assertEquals(listOf("Yes.", "No."), Together.parts("Yes. No.", 3))
        assertEquals(listOf("Hooray for Mr. Smith"), Together.parts("Hooray for Mr. Smith", 3))
        assertEquals(listOf("Ask Dr. Jones. Now.", "Please."), Together.parts("Ask Dr. Jones. Please. Now.", 2))
    }
}
