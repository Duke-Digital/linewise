package tech.dukedigital.linewise.model

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import tech.dukedigital.linewise.data.ReminderRepository
import tech.dukedigital.linewise.data.ScriptRepository
import tech.dukedigital.linewise.data.createDatabase
import tech.dukedigital.linewise.db.LinewiseDatabase
import tech.dukedigital.linewise.rehearsal.RehearsalScope
import java.util.Properties
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RemindersTest {
    // 2026-12-07 is a Monday.
    private val monday = java.time.LocalDate.of(2026, 12, 7).toEpochDay()
    private fun r(days: Int, minute: Int = 18 * 60, until: Long? = null, enabled: Boolean = true) =
        Reminder("r", ScriptId("s"), days, minute, untilDay = until, enabled = enabled)
    private val mon = 1; private val wed = 1 shl 2; private val sat = 1 shl 5

    @Test fun weekdaysCountFromMonday() {
        assertEquals(3, Reminders.weekday(0), "1970-01-01 was a Thursday")
        assertEquals(0, Reminders.weekday(monday))
        assertEquals(6, Reminders.weekday(monday - 1))
        assertEquals(6, Reminders.weekday(-4), "before 1970 too")
    }

    @Test fun nextIsTheFirstChosenDayStillAhead() {
        assertEquals(monday, Reminders.next(r(mon or wed), monday, 17 * 60), "later today")
        assertEquals(monday + 2, Reminders.next(r(mon or wed), monday, 18 * 60), "at the minute it went off: the next one")
        assertEquals(monday + 5, Reminders.next(r(sat), monday, 0))
        assertEquals(monday + 7, Reminders.next(r(mon), monday, 23 * 60), "a week on")
        assertNull(Reminders.next(r(0), monday, 0), "no days")
        assertNull(Reminders.next(r(Reminders.EVERY_DAY, enabled = false), monday, 0), "switched off")
    }

    @Test fun untilOffBookStopsAfterThatDay() {
        val daily = r(Reminders.EVERY_DAY, until = monday + 1)
        assertEquals(monday + 1, Reminders.next(daily, monday, 19 * 60))
        assertNull(Reminders.next(daily, monday + 1, 19 * 60))
        assertTrue(Reminders.finished(daily, monday + 2))
        assertEquals(false, Reminders.finished(daily, monday + 1))
    }

    @Test fun quietOnADayAlreadyPractised() {
        assertEquals(false, Reminders.alreadyPractised(9))
        assertTrue(Reminders.alreadyPractised(10))
    }

    @Test fun keptPerScriptAndGoneWithIt() = runTest {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY, Properties().apply { put("foreign_keys", "true") })
        LinewiseDatabase.Schema.create(driver)
        val db = createDatabase(driver)
        val io = Dispatchers.Unconfined
        val id = ScriptRepository(db, io, IdGenerator.sequential("s")).create("Play", ScriptFormat.PLAY, "en-US", null)
        val repo = ReminderRepository(db, io)
        val heading = RehearsalScope.FromHeading(ItemId("h1"))
        val saved = Reminder("a", id, mon or wed, 19 * 60 + 30, heading, "Act 2", untilDay = monday + 30)
        repo.save(saved)
        assertEquals(listOf(saved), repo.forScript(id).first())
        repo.setEnabled("a", false)
        assertEquals(false, repo.load("a")!!.enabled)
        db.scriptQueries.deleteById(id.value)
        assertTrue(repo.all.first().isEmpty())
    }
}
