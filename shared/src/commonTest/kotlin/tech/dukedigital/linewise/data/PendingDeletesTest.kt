package tech.dukedigital.linewise.data

import kotlinx.coroutines.test.runTest
import tech.dukedigital.linewise.model.ScriptId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PendingDeletesTest {
    private val a = ScriptId("a")
    private val b = ScriptId("b")

    @Test fun commitRemovesOnceAndUndoKeeps() = runTest {
        val removed = mutableListOf<ScriptId>()
        val p = PendingDeletes(this) { removed += it }
        p.add(a); p.add(b)
        assertEquals(setOf(a, b), p.ids.value)
        assertTrue(p.undo(b))
        p.commit(a); p.commit(a); p.commit(b)
        testScheduler.advanceUntilIdle()
        assertEquals(listOf(a), removed)
        assertTrue(p.ids.value.isEmpty())
    }

    @Test fun commitAllThenUndoIsTooLate() = runTest {
        val removed = mutableListOf<ScriptId>()
        val p = PendingDeletes(this) { removed += it }
        p.add(a)
        p.commitAll()
        testScheduler.advanceUntilIdle()
        assertFalse(p.undo(a))
        assertEquals(listOf(a), removed)
    }
}
