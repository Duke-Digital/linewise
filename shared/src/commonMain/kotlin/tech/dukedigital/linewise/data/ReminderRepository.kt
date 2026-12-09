package tech.dukedigital.linewise.data

import app.cash.sqldelight.coroutines.asFlow
import app.cash.sqldelight.coroutines.mapToList
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import tech.dukedigital.linewise.db.LinewiseDatabase
import tech.dukedigital.linewise.model.Reminder
import tech.dukedigital.linewise.model.ScriptId
import tech.dukedigital.linewise.rehearsal.RehearsalScope

/** Practice reminders: kept on this phone, never in packages. */
class ReminderRepository(private val db: LinewiseDatabase, private val io: CoroutineDispatcher) {
    private val q get() = db.reminderQueries

    fun forScript(script: ScriptId): Flow<List<Reminder>> =
        q.selectForScript(script.value).asFlow().mapToList(io).map { rows -> rows.map { it.toReminder() } }

    /** Every reminder, for scheduling: emits again whenever one changes or a script is deleted. */
    val all: Flow<List<Reminder>> = q.selectAll().asFlow().mapToList(io).map { rows -> rows.map { it.toReminder() } }

    suspend fun load(id: String): Reminder? = withContext(io) { q.selectById(id).executeAsOneOrNull()?.toReminder() }

    suspend fun save(r: Reminder) = withContext(io) {
        q.upsert(r.id, r.script.value, r.days.toLong(), r.minute.toLong(), StoreJson.encodeToString(RehearsalScope.serializer(), r.scope),
            r.label, r.untilDay, if (r.enabled) 1L else 0L)
    }

    suspend fun setEnabled(id: String, on: Boolean) = withContext(io) { q.setEnabled(if (on) 1L else 0L, id) }

    suspend fun delete(id: String) = withContext(io) { q.delete(id) }

    private fun tech.dukedigital.linewise.db.Reminder.toReminder() = Reminder(
        id = id, script = ScriptId(script_id), days = days.toInt(), minute = minute.toInt(),
        scope = runCatching { StoreJson.decodeFromString(RehearsalScope.serializer(), scope) }.getOrDefault(RehearsalScope.WholeScript),
        label = label, untilDay = until_day, enabled = enabled != 0L,
    )
}
