package tech.dukedigital.linewise.importer

import tech.dukedigital.linewise.model.CharacterId
import kotlin.test.Test
import kotlin.test.assertEquals

class OnStageTest {
    private val bob = CharacterId("bob")
    private val phil = CharacterId("phil")
    private val martha = CharacterId("martha")
    private val names = mapOf("BOB" to bob, "PHIL" to phil, "MARTHA" to martha)
    private fun mentions(t: String) = names.filterKeys { it in t }.values.toSet()

    @Test fun speakingEnteringAndLeaving() {
        val s = OnStage()
        s.spoke(listOf(bob, phil))
        s.direction("(MARTHA enters with the mail.)", ::mentions)
        assertEquals(setOf(bob, phil, martha), s.now)
        s.direction("(BOB exits.)", ::mentions)
        assertEquals(setOf(phil, martha), s.now)
    }

    @Test fun oneDirectionCanSendSomeOffAndBringOthersOn() {
        val s = OnStage()
        s.spoke(listOf(bob))
        s.direction("(BOB leaves as MARTHA comes in.)", ::mentions)
        assertEquals(setOf(martha), s.now)
    }

    @Test fun everyoneOffAndSceneChangesClear() {
        val s = OnStage()
        s.spoke(listOf(bob, phil))
        s.direction("(They exit, grumbling.)", ::mentions)
        assertEquals(emptySet(), s.now)
        s.spoke(listOf(martha))
        s.clear()
        assertEquals(emptySet(), s.now)
    }

    @Test fun aMentionWithoutMovementChangesNothing() {
        val s = OnStage()
        s.spoke(listOf(bob))
        s.direction("(PHIL is heard offstage, singing.)", ::mentions)
        assertEquals(setOf(bob), s.now)
    }
}
