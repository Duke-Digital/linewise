package tech.dukedigital.linewise.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import tech.dukedigital.linewise.model.ScriptId

/**
 * Scripts deleted from the library but still undoable. They are hidden at once and removed for real by
 * [commit], which the library calls when its Undo snackbar ends however it ends, and the platform calls
 * through [commitAll] when the app leaves the screen. Lives at app level so a pending delete is never lost
 * with the screen that started it.
 */
class PendingDeletes(private val scope: CoroutineScope, private val remove: suspend (ScriptId) -> Unit) {
    private val _ids = MutableStateFlow<Set<ScriptId>>(emptySet())
    val ids: StateFlow<Set<ScriptId>> = _ids.asStateFlow()

    fun add(id: ScriptId) = _ids.update { it + id }

    /** Takes the delete back; false if it has already gone through. */
    fun undo(id: ScriptId): Boolean {
        var was = false
        _ids.update { was = id in it; it - id }
        return was
    }

    /** Deletes for real, unless undone or already deleted. */
    fun commit(id: ScriptId) {
        if (!undo(id)) return
        scope.launch { remove(id) }
    }

    fun commitAll() = ids.value.forEach(::commit)
}
