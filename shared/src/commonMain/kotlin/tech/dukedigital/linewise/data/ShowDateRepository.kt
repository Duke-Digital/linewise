package tech.dukedigital.linewise.data

import app.cash.sqldelight.coroutines.asFlow
import app.cash.sqldelight.coroutines.mapToList
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import tech.dukedigital.linewise.db.LinewiseDatabase
import tech.dukedigital.linewise.model.ScriptId
import tech.dukedigital.linewise.model.ShowDate
import tech.dukedigital.linewise.model.ShowDateKind

/** Each script's show dates. */
class ShowDateRepository(private val db: LinewiseDatabase, private val io: CoroutineDispatcher) {
    private val q get() = db.showDateQueries

    fun dates(script: ScriptId): Flow<List<ShowDate>> =
        q.selectForScript(script.value).asFlow().mapToList(io).map { rows -> rows.mapNotNull { date(it.kind, it.day) }.sortedBy { it.kind.ordinal } }

    /** Every script's dates, for the library's cards. */
    val all: Flow<Map<ScriptId, List<ShowDate>>> =
        q.selectAll().asFlow().mapToList(io).map { rows ->
            rows.groupBy({ ScriptId(it.script_id) }, { date(it.kind, it.day) }).mapValues { (_, v) -> v.filterNotNull().sortedBy { it.kind.ordinal } }
        }

    suspend fun load(script: ScriptId): List<ShowDate> = withContext(io) {
        q.selectForScript(script.value).executeAsList().mapNotNull { date(it.kind, it.day) }.sortedBy { it.kind.ordinal }
    }

    /** Sets or, with a null [day], clears one date. */
    suspend fun set(script: ScriptId, kind: ShowDateKind, day: Long?) = withContext(io) {
        if (day == null) q.delete(script.value, kind.name) else q.upsert(script.value, kind.name, day)
    }

    private fun date(kind: String, day: Long) = runCatching { ShowDate(ShowDateKind.valueOf(kind), day) }.getOrNull()
}
