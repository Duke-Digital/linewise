package tech.dukedigital.linewise.rehearsal

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import tech.dukedigital.linewise.model.CharacterId
import tech.dukedigital.linewise.model.ItemId
import tech.dukedigital.linewise.speech.Heard
import tech.dukedigital.linewise.speech.HeardWord
import tech.dukedigital.linewise.speech.ListenFailure
import tech.dukedigital.linewise.speech.SpeechListener
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class VoiceDetectionTest {
    private val me = CharacterId("me")
    private val partner = CharacterId("partner")
    private fun line(id: String, text: String, mine: Boolean, cutShort: Boolean = false) =
        Cue(ItemId(id), Cue.Kind.LINE, text, listOf(if (mine) me else partner), if (mine) setOf(me) else emptySet(), sung = false, cutShort = cutShort)

    /** Takes a second over anything, and records it. */
    private class SilentVoice : Voice {
        val said = mutableListOf<String>()
        override suspend fun speak(text: String, speaker: CharacterId?, speed: Float, onWord: (IntRange) -> Unit) { said += text; delay(1_000) }
        override fun stop() {}
    }

    /** Says each turn's words one every [gap] ms, from a script per turn; counts how often the mic is open. */
    private class ScriptedListener(
        private val turns: List<List<String>>,
        private val gap: Long = 300,
        private val fail: ListenFailure? = null,
        /** How long the microphone takes to deliver audio, like a headset switching to its call profile. */
        private val liveAfter: Long = 0,
    ) : SpeechListener {
        var opened = 0
        var open = 0
        override suspend fun prepare() {}
        override fun listen(): Flow<Heard> = flow {
            fail?.let { throw it }
            val turn = turns.getOrElse(opened) { emptyList() }
            opened++; open++
            try {
                if (liveAfter > 0) delay(liveAfter)
                emit(Heard.Nothing) // The microphone is live.
                val words = ArrayList<HeardWord>()
                for (w in turn) {
                    delay(gap)
                    words += HeardWord(w, words.size * gap)
                    emit(Heard(words.toList()))
                }
                awaitCancellation()
            } finally {
                open--
            }
        }
    }

    private val made = mutableListOf<RehearsalEngine>()

    /** runTest, then stops every engine made: a turn still listening never goes idle, and runTest waits for idle. */
    private fun voiceTest(body: suspend TestScope.() -> Unit): kotlinx.coroutines.test.TestResult = runTest {
        try { body() } finally { made.forEach { it.stop() }; made.clear() }
    }

    private var voice = SilentVoice()

    private fun TestScope.engine(cues: List<Cue>, listener: SpeechListener, settings: RehearsalSettings = RehearsalSettings()): RehearsalEngine {
        voice = SilentVoice()
        return RehearsalEngine(CoroutineScope(StandardTestDispatcher(testScheduler)), voice, listener).apply { load(cues, settings); made += this }
    }

    @Test fun movesOnOnceTheLineIsHeard(): kotlinx.coroutines.test.TestResult = voiceTest {
        val listener = ScriptedListener(listOf("WHERE WERE YOU LAST NIGHT".split(' ')))
        val e = engine(listOf(line("a", "Where were you last night?", mine = true), line("b", "Out.", mine = false)), listener)
        e.play(); runCurrent()
        assertTrue(e.state.value.listening)
        advanceTimeBy(900); runCurrent()
        // Three words in: the line has not filled in to its end yet, and the turn goes on.
        assertEquals(0, e.state.value.index)
        advanceTimeBy(1_000); runCurrent()
        assertEquals(1, e.state.value.index)
        assertEquals(0, listener.open)
    }

    @Test fun theTurnStartsWhenTheMicIsLive(): kotlinx.coroutines.test.TestResult = voiceTest {
        // A headset mic that takes 3.5 s to come up: no "Listening", and no hint, until 4 s after it does.
        val e = engine(listOf(line("a", "Where were you last night?", mine = true)), ScriptedListener(listOf(emptyList()), liveAfter = 3_500))
        e.play(); advanceTimeBy(3_000); runCurrent()
        assertEquals(Phase.WAITING, e.state.value.phase)
        assertFalse(e.state.value.listening)
        advanceTimeBy(1_000); runCurrent()
        assertTrue(e.state.value.listening)
        advanceTimeBy(3_300); runCurrent()
        assertEquals(0, e.state.value.hint)
        advanceTimeBy(400); runCurrent()
        assertEquals(1, e.state.value.hint)
    }

    @Test fun waitsAsLongAsNothingIsHeard(): kotlinx.coroutines.test.TestResult = voiceTest {
        val e = engine(listOf(line("a", "Where were you last night?", mine = true), line("b", "Out.", mine = false)), ScriptedListener(listOf(emptyList())))
        e.play(); advanceTimeBy(60_000); runCurrent()
        assertEquals(0, e.state.value.index)
        assertEquals(Phase.WAITING, e.state.value.phase)
    }

    @Test fun anEndingNeverRecognisedPassesWhenTheUserStops(): kotlinx.coroutines.test.TestResult = voiceTest {
        // The last word is never heard as itself; most of the line is, then quiet.
        val listener = ScriptedListener(listOf("TELL HIM I WILL MEET HIM AT THE".split(' ')))
        val e = engine(listOf(line("a", "Tell him I will meet him at the Zanzibar.", mine = true), line("b", "Fine.", mine = false)), listener)
        e.play(); runCurrent()
        advanceTimeBy(8 * 300 + 1_000); runCurrent()
        assertEquals(0, e.state.value.index)
        advanceTimeBy(700); runCurrent()
        assertEquals(1, e.state.value.index)
    }

    @Test fun musicNearTheMicDoesNotHoldBackTheHint(): kotlinx.coroutines.test.TestResult = voiceTest {
        // Lyrics turned into words all along; only "TONIGHT" (0.9 s in) passes for one of the line's words, "night".
        // The hint still comes 4 s after that, and starts from the line's first word, not after "night".
        val lyrics = List(40) { listOf("LA", "BABY", "TONIGHT", "OH")[it % 4] }
        val e = engine(listOf(line("a", "Where were you last night?", mine = true)), ScriptedListener(listOf(lyrics)))
        e.play(); runCurrent()
        advanceTimeBy(4_700); runCurrent()
        assertEquals(0, e.state.value.hint)
        advanceTimeBy(400); runCurrent()
        assertEquals(1, e.state.value.hint)
        assertEquals("Where were you".length - 1, e.state.value.hintThrough)
    }

    @Test fun musicNearTheMicDoesNotHoldBackAPassOnQuiet(): kotlinx.coroutines.test.TestResult = voiceTest {
        // Most of the line, its last word never heard, and lyrics carrying on: it passes once the line stops moving.
        val words = "TELL HIM I WILL MEET HIM AT THE".split(' ') + List(30) { "LA" + it }
        val e = engine(
            listOf(line("a", "Tell him I will meet him at the Zanzibar.", mine = true), line("b", "Fine.", mine = false)),
            ScriptedListener(listOf(words)),
        )
        e.play(); runCurrent()
        advanceTimeBy(8 * 300 + 1_000); runCurrent()
        assertEquals(0, e.state.value.index)
        advanceTimeBy(700); runCurrent()
        assertEquals(1, e.state.value.index)
    }

    @Test fun theMicIsClosedWhilePartnersSpeak(): kotlinx.coroutines.test.TestResult = voiceTest {
        val listener = ScriptedListener(listOf(listOf("GO"), listOf("STAY")))
        val e = engine(
            listOf(line("a", "Go.", mine = true), line("b", "Why?", mine = false), line("c", "Stay.", mine = true)),
            listener,
        )
        e.play(); runCurrent()
        advanceTimeBy(800); runCurrent()
        assertEquals(1, e.state.value.index)
        assertEquals(0, listener.open)
        advanceUntilIdle()
        assertEquals(2, listener.opened)
        assertEquals(Phase.DONE, e.state.value.phase)
    }

    @Test fun aCutOffLineLetsThePartnerInAtOnce(): kotlinx.coroutines.test.TestResult = voiceTest {
        val listener = ScriptedListener(listOf("I NEVER SAID".split(' ')))
        val e = engine(listOf(line("a", "I never said—", mine = true, cutShort = true), line("b", "You did.", mine = false)), listener)
        e.play(); runCurrent()
        advanceTimeBy(1_000); runCurrent()
        assertEquals(1, e.state.value.index)
    }

    @Test fun theLineFillsInAsItIsHeard(): kotlinx.coroutines.test.TestResult = voiceTest {
        val text = "Not now, not ever, not for you."
        val e = engine(listOf(line("a", text, mine = true)), ScriptedListener(listOf("NOT NOW NOT EVER".split(' '))))
        e.play(); runCurrent()
        advanceTimeBy(1_400); runCurrent()
        assertEquals("Not now, not ever", e.state.value.said?.let { text.substring(it) })
    }

    @Test fun aMicProblemFallsBackToTheTimer(): kotlinx.coroutines.test.TestResult = voiceTest {
        val e = engine(
            listOf(line("a", "Where were you last night?", mine = true), line("b", "Out.", mine = false)),
            ScriptedListener(emptyList(), fail = ListenFailure(ListenFailure.Reason.NO_PERMISSION)),
        )
        e.play(); runCurrent()
        assertFalse(e.state.value.listening)
        assertEquals(ListenFailure.Reason.NO_PERMISSION, e.state.value.listenProblem)
        assertTrue(e.state.value.waitTotalMillis > 0)
    }

    @Test fun voiceDetectionOffIsTimed(): kotlinx.coroutines.test.TestResult = voiceTest {
        val listener = ScriptedListener(listOf(listOf("X")))
        val e = engine(listOf(line("a", "Where were you last night?", mine = true)), listener, RehearsalSettings(voiceDetection = false))
        e.play(); runCurrent()
        assertEquals(0, listener.opened)
        assertNull(e.state.value.said)
        assertTrue(e.state.value.waitTotalMillis > 0)
    }

    @Test fun aStallBringsTheNextWordsThenTheWholeLine(): kotlinx.coroutines.test.TestResult = voiceTest {
        val text = "I came here tonight to tell you the truth about the money."
        // First turn: two words, then nothing. After the spoken hint the mic reopens and hears nothing more.
        val listener = ScriptedListener(listOf("I CAME".split(' '), emptyList(), emptyList()))
        val e = engine(listOf(line("a", text, mine = true)), listener)
        e.play(); runCurrent()
        advanceTimeBy(600 + RehearsalEngine.HINT_AFTER + 100); runCurrent()
        assertEquals(1, e.state.value.hint)
        assertEquals("I came here tonight to", e.state.value.hintThrough?.let { text.substring(0, it + 1) })
        // The hint is spoken with the mic closed, then the mic opens again.
        assertEquals(listOf("here tonight to"), voice.said)
        assertEquals(0, listener.open)
        advanceTimeBy(1_000); runCurrent()
        assertEquals(1, listener.open)
        // What was said before the hint still counts.
        assertEquals("I came", e.state.value.said?.let { text.substring(it) })
        advanceTimeBy(RehearsalEngine.HINT_AFTER + 100); runCurrent()
        assertEquals(2, e.state.value.hint)
        assertEquals(text.length - 2, e.state.value.hintThrough) // Through "money", before the full stop.
        assertEquals("here tonight to tell you the truth about the money", voice.said.last())
    }

    @Test fun silentHintsKeepTheMicOpen(): kotlinx.coroutines.test.TestResult = voiceTest {
        val listener = ScriptedListener(listOf(emptyList()))
        val e = engine(listOf(line("a", "Where were you last night?", mine = true)), listener, RehearsalSettings(speakHints = false))
        e.play(); runCurrent()
        advanceTimeBy(RehearsalEngine.HINT_AFTER + 200); runCurrent()
        assertEquals(1, e.state.value.hint)
        assertEquals(1, listener.opened)
        assertTrue(voice.said.isEmpty())
    }

    @Test fun hintsOff(): kotlinx.coroutines.test.TestResult = voiceTest {
        val e = engine(listOf(line("a", "Where were you last night?", mine = true)), ScriptedListener(listOf(emptyList())), RehearsalSettings(hints = false))
        e.play(); runCurrent()
        advanceTimeBy(3 * RehearsalEngine.HINT_AFTER); runCurrent()
        assertEquals(0, e.state.value.hint)
    }

    @Test fun aFinishedLineWithWordsMisheardPassesOnQuiet(): kotlinx.coroutines.test.TestResult = voiceTest {
        // The Man from Earth, p23: it filled in to the end but never moved on. Two words
        // misheard put a short line under the word-for-word threshold.
        val text = "Hi, Linda. Is Art as tough as I hear?"
        val listener = ScriptedListener(listOf("HI LINDA IS ARC IS TOUGH AS I HEAR".split(' ')))
        val e = engine(listOf(line("a", text, mine = true), line("b", "Archeology's tough.", mine = false)), listener,
            RehearsalSettings(strictness = tech.dukedigital.linewise.speech.Strictness.STRICT))
        e.play(); runCurrent()
        advanceTimeBy(9 * 300 + 100); runCurrent()
        assertEquals(0, e.state.value.index)
        // The misheard words show as missed.
        assertEquals(listOf("Art", "as"), e.state.value.missed.map { text.substring(it) })
        advanceTimeBy(RehearsalEngine.QUIET_PASS + 200); runCurrent()
        assertEquals(1, e.state.value.index)
    }

    @Test fun stoppingEarlyStillWaits(): kotlinx.coroutines.test.TestResult = voiceTest {
        val listener = ScriptedListener(listOf("HI LINDA".split(' ')))
        val e = engine(listOf(line("a", "Hi, Linda. Is Art as tough as I hear?", mine = true), line("b", "Yes.", mine = false)), listener,
            RehearsalSettings(hints = false))
        e.play(); runCurrent()
        advanceTimeBy(10_000); runCurrent()
        assertEquals(0, e.state.value.index)
    }

    // Knowledge tracker: how each listened-for line went.

    private fun TestScope.outcomesOf(e: RehearsalEngine): MutableList<Pair<String, tech.dukedigital.linewise.knowledge.LineOutcome>> {
        val got = mutableListOf<Pair<String, tech.dukedigital.linewise.knowledge.LineOutcome>>()
        backgroundScope.launch(StandardTestDispatcher(testScheduler)) { e.outcomes.collect { got += it.item.value to it.outcome } }
        runCurrent()
        return got
    }

    private val two = listOf(line("a", "Where were you last night?", mine = true), line("b", "Out.", mine = false))

    @Test fun aLineSaidStraightOffIsAFirstTry(): kotlinx.coroutines.test.TestResult = voiceTest {
        val e = engine(two, ScriptedListener(listOf("WHERE WERE YOU LAST NIGHT".split(' '))))
        val got = outcomesOf(e)
        e.play(); advanceTimeBy(3_000); runCurrent()
        assertEquals(listOf("a" to tech.dukedigital.linewise.knowledge.LineOutcome.FIRST_TRY), got)
    }

    @Test fun aHintIsRecorded(): kotlinx.coroutines.test.TestResult = voiceTest {
        // Nothing said until the first hint has played; then the line.
        val e = engine(two, ScriptedListener(listOf(emptyList(), "WHERE WERE YOU LAST NIGHT".split(' '))))
        val got = outcomesOf(e)
        e.play(); advanceTimeBy(9_000); runCurrent()
        assertEquals(listOf("a" to tech.dukedigital.linewise.knowledge.LineOutcome.HINT), got)
    }

    @Test fun anAttemptKeepsWhatWasHeard(): kotlinx.coroutines.test.TestResult = voiceTest {
        val e = engine(two, ScriptedListener(listOf(emptyList(), "WHERE WERE YOU LAST NIGHT".split(' '))))
        val got = mutableListOf<tech.dukedigital.linewise.rehearsal.LineResult>()
        backgroundScope.launch(StandardTestDispatcher(testScheduler)) { e.outcomes.collect { got += it } }
        e.play(); advanceTimeBy(9_000); runCurrent()
        assertEquals("WHERE WERE YOU LAST NIGHT", got.single().heard)
    }

    @Test fun startingTheLineOverIsARepeat(): kotlinx.coroutines.test.TestResult = voiceTest {
        val e = engine(two, ScriptedListener(listOf(listOf("WHERE"), "WHERE WERE YOU LAST NIGHT".split(' '))))
        val got = outcomesOf(e)
        e.play(); advanceTimeBy(500); runCurrent()
        e.restartLine(); advanceTimeBy(3_000); runCurrent()
        assertEquals(listOf("a" to tech.dukedigital.linewise.knowledge.LineOutcome.REPEATED), got)
    }

    @Test fun tappingPastAListenedLineIsASkip(): kotlinx.coroutines.test.TestResult = voiceTest {
        val e = engine(two, ScriptedListener(listOf(emptyList())))
        val got = outcomesOf(e)
        e.play(); advanceTimeBy(1_000); runCurrent()
        e.skipWait(); runCurrent()
        assertEquals(listOf("a" to tech.dukedigital.linewise.knowledge.LineOutcome.SKIPPED), got)
    }

    @Test fun aTimedWaitRecordsNothing(): kotlinx.coroutines.test.TestResult = voiceTest {
        val e = engine(two, ScriptedListener(listOf("WHERE WERE YOU LAST NIGHT".split(' '))), RehearsalSettings(voiceDetection = false))
        val got = outcomesOf(e)
        e.play(); advanceTimeBy(10_000); runCurrent()
        assertTrue(got.isEmpty())
    }
}
