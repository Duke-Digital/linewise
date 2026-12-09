package tech.dukedigital.linewise.rehearsal

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import tech.dukedigital.linewise.model.CharacterId
import tech.dukedigital.linewise.model.ItemId
import tech.dukedigital.linewise.speech.Heard
import tech.dukedigital.linewise.speech.HeardWord
import tech.dukedigital.linewise.speech.SpeechListener
import tech.dukedigital.linewise.speech.VoiceCommand
import tech.dukedigital.linewise.speech.VoiceCommands
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Spoken commands: "line", "again", "skip", "back", "hold" and "go on". */
@OptIn(ExperimentalCoroutinesApi::class)
class VoiceCommandTest {
    private val me = CharacterId("me")
    private val partner = CharacterId("partner")
    private fun line(id: String, text: String, mine: Boolean) =
        Cue(ItemId(id), Cue.Kind.LINE, text, listOf(if (mine) me else partner), if (mine) setOf(me) else emptySet(), sung = false)

    private fun heard(vararg w: Pair<String, Long>) = Heard(w.map { HeardWord(it.first, it.second) })

    @Test fun aCommandIsSaidOnItsOwn() {
        assertEquals(VoiceCommand.HOLD, VoiceCommands.trailing(heard("HOLD" to 0))?.command)
        assertEquals(VoiceCommands.Found(VoiceCommand.GO, 2), VoiceCommands.trailing(heard("GO" to 0, "ON" to 300)))
        assertEquals(VoiceCommand.LINE, VoiceCommands.trailing(heard("LINE" to 0, "PLEASE" to 300))?.command)
        // The end of a sentence is not a command; after a pause it is.
        assertNull(VoiceCommands.trailing(heard("I" to 0, "SAID" to 300, "HOLD" to 600)))
        assertEquals(VoiceCommand.HOLD, VoiceCommands.trailing(heard("I" to 0, "SAID" to 300, "HOLD" to 1_200))?.command)
        // When the line goes on with the same word, it is the line.
        assertNull(VoiceCommands.trailing(heard("HOLD" to 0), line = listOf("hold")))
        assertNull(VoiceCommands.trailing(heard("HOLD" to 0), allowed = setOf(VoiceCommand.GO)))
    }

    /** Takes a second over anything; counts tones. */
    private class Voice1 : Voice {
        val said = mutableListOf<String>()
        var chimes = 0
        override suspend fun speak(text: String, speaker: CharacterId?, speed: Float, onWord: (IntRange) -> Unit) { said += text; delay(1_000) }
        override fun stop() {}
        override suspend fun chime() { chimes++ }
    }

    /** Each time the microphone opens, says the next list of (word, ms after opening). */
    private class Scripted(private val turns: List<List<Pair<String, Long>>>, override val hearsOnlyTheUser: Boolean = false) : SpeechListener {
        var opened = 0
        override suspend fun prepare() {}
        override fun listen(): Flow<Heard> = flow {
            val turn = turns.getOrElse(opened) { emptyList() }
            opened++
            emit(Heard.Nothing)
            val words = ArrayList<HeardWord>()
            var at = 0L
            for ((w, t) in turn) {
                delay(t - at); at = t
                words += HeardWord(w, t)
                emit(Heard(words.toList()))
            }
            awaitCancellation()
        }
    }

    private val made = mutableListOf<RehearsalEngine>()
    private fun commandTest(body: suspend TestScope.() -> Unit) = runTest { try { body() } finally { made.forEach { it.stop() } } }
    private lateinit var voice: Voice1

    private fun TestScope.engine(cues: List<Cue>, listener: SpeechListener, settings: RehearsalSettings = RehearsalSettings()): RehearsalEngine {
        voice = Voice1()
        return RehearsalEngine(CoroutineScope(StandardTestDispatcher(testScheduler)), voice, listener).apply { load(cues, settings); made += this }
    }

    @Test fun holdThenGoOn() = commandTest {
        val listener = Scripted(listOf(listOf("HOLD" to 300), listOf("GO" to 2_000, "ON" to 2_300), listOf("WHERE" to 300)))
        val e = engine(listOf(line("a", "Where were you last night?", mine = true), line("b", "Out.", mine = false)), listener)
        e.play(); advanceTimeBy(1_200); runCurrent()
        assertFalse(e.state.value.playing)
        assertTrue(e.state.value.heldByVoice)
        assertEquals(1, voice.chimes)
        advanceTimeBy(3_000); runCurrent()
        // Carries on with the same line, listening again.
        assertTrue(e.state.value.playing)
        assertFalse(e.state.value.heldByVoice)
        assertEquals(0, e.state.value.index)
        assertEquals(2, voice.chimes)
    }

    @Test fun holdStopsListeningAfterTenMinutes() = commandTest {
        val e = engine(listOf(line("a", "Where were you last night?", mine = true)), Scripted(listOf(listOf("PAUSE" to 300))))
        e.play(); advanceTimeBy(1_200); runCurrent()
        assertTrue(e.state.value.heldByVoice)
        advanceTimeBy(RehearsalEngine.RESUME_LISTEN_MILLIS); runCurrent()
        assertFalse(e.state.value.heldByVoice)
        assertFalse(e.state.value.playing)
    }

    @Test fun lineGivesTheNextWordsAndIsNotPartOfTheLine() = commandTest {
        val listener = Scripted(listOf(listOf("WHERE" to 300, "LINE" to 1_500)))
        val e = engine(listOf(line("a", "Where were you last night?", mine = true)), listener, RehearsalSettings(hints = false))
        e.play(); advanceTimeBy(2_300); runCurrent()
        assertEquals(1, e.state.value.hint)
        assertEquals(listOf("were you last"), voice.said)
        assertEquals(1, voice.chimes)
    }

    @Test fun aLineThatIsTheWordIsSaidNotObeyed() = commandTest {
        val e = engine(listOf(line("a", "Hold!", mine = true), line("b", "Why?", mine = false)), Scripted(listOf(listOf("HOLD" to 300))))
        e.play(); advanceTimeBy(1_800); runCurrent()
        // Passed as the line: on to the partner's, not held.
        assertTrue(e.state.value.playing)
        assertFalse(e.state.value.heldByVoice)
        assertEquals(1, e.state.value.index)
        assertEquals(0, voice.chimes)
    }

    @Test fun skipMovesPastTheUsersLine() = commandTest {
        val e = engine(listOf(line("a", "Where were you last night?", mine = true), line("b", "Out.", mine = false)), Scripted(listOf(listOf("SKIP" to 300))))
        e.play(); advanceTimeBy(1_200); runCurrent()
        assertEquals(1, e.state.value.index)
    }

    @Test fun duringPartnerLinesOnlyWithTheHeadsetMic() = commandTest {
        val cues = listOf(line("b", "A long speech that takes a while.", mine = false), line("a", "Where were you?", mine = true))
        // Phone microphone: closed while the partner speaks.
        val phone = Scripted(listOf(listOf("HOLD" to 100)))
        val e1 = engine(cues, phone)
        e1.play(); advanceTimeBy(500); runCurrent()
        assertEquals(0, phone.opened)
        e1.stop()
        // Headset microphone: "hold" mid-line pauses.
        val headset = Scripted(listOf(listOf("HOLD" to 100)), hearsOnlyTheUser = true)
        val e2 = engine(cues, headset)
        e2.play(); advanceTimeBy(800); runCurrent()
        assertFalse(e2.state.value.playing)
        assertTrue(e2.state.value.heldByVoice)
        assertEquals(0, e2.state.value.index)
    }

    @Test fun oneHeadsetListenerSpansPartnerLines() = commandTest {
        // Three partner lines of a second each (Voice1), then the user's. "Back" comes 1.6 s in, during the second line:
        // the microphone opened for the first is still the one listening, not a new one opened (and slow to wake).
        val cues = listOf(line("b", "Out.", mine = false), line("c", "Where?", mine = false), line("d", "Tell me.", mine = false), line("a", "Nowhere.", mine = true))
        val headset = Scripted(listOf(listOf("BACK" to 1_600)), hearsOnlyTheUser = true)
        val e = engine(cues, headset, RehearsalSettings(lineGapMillis = 0))
        e.play(); advanceTimeBy(1_300); runCurrent()
        assertEquals(1, e.state.value.index)
        assertEquals(1, headset.opened)
        advanceTimeBy(1_200); runCurrent()
        assertEquals(1, voice.chimes)
        // Heard at about 2.3 s, during the third line: back to the one before it.
        assertEquals(1, e.state.value.index)
        assertTrue(e.state.value.playing)
    }

    @Test fun theHeadsetListenerClosesForTheUsersTurn() = commandTest {
        val cues = listOf(line("b", "Out.", mine = false), line("a", "Nowhere at all.", mine = true))
        val headset = Scripted(listOf(emptyList(), listOf("NOWHERE" to 300)), hearsOnlyTheUser = true)
        val e = engine(cues, headset, RehearsalSettings(lineGapMillis = 0))
        e.play(); advanceTimeBy(1_500); runCurrent()
        // The partner's listener, then the user's turn's own: never two at once.
        assertEquals(2, headset.opened)
        assertEquals(1, e.state.value.index)
        assertTrue(e.state.value.listening)
    }

    @Test fun offInSettings() = commandTest {
        val e = engine(listOf(line("a", "Where were you last night?", mine = true)), Scripted(listOf(listOf("HOLD" to 300))), RehearsalSettings(voiceCommands = false))
        e.play(); advanceTimeBy(1_200); runCurrent()
        assertTrue(e.state.value.playing)
        assertFalse(e.state.value.heldByVoice)
    }
}
