package tech.dukedigital.linewise.rehearsal

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import tech.dukedigital.linewise.data.SettingsRepository
import tech.dukedigital.linewise.edit.ScriptDocument
import tech.dukedigital.linewise.model.ItemId
import tech.dukedigital.linewise.model.ScriptId

/** What is loaded into the rehearsal, for the screen and the media session. */
data class Session(
    val script: ScriptId,
    val title: String,
    val scope: RehearsalScope,
    val doc: ScriptDocument,
    /** A weak spots run: only the user's lines they have tried and not yet know, each with its cue. */
    val weakOnly: Boolean = false,
)

/**
 * App-wide rehearsal: one at a time, kept alive while the screen is off.
 * The platform supplies the [Voice] and is told when playback becomes active, to run its media session.
 */
class RehearsalController(
    private val scope: CoroutineScope,
    val engine: RehearsalEngine,
    private val settings: SettingsRepository,
    private val onActive: (Boolean) -> Unit = {},
    /** The knowledge tracker's store; null where nothing is recorded (some tests). */
    private val knowledge: tech.dukedigital.linewise.data.KnowledgeRepository? = null,
) {
    private val _session = MutableStateFlow<Session?>(null)
    val session: StateFlow<Session?> = _session.asStateFlow()
    val state get() = engine.state

    /** The open script's line scores; empty until lines are tried. */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    val scores: StateFlow<Map<ItemId, Double>> = _session.map { it?.script }.distinctUntilChanged()
        .flatMapLatest { id -> if (id == null || knowledge == null) flowOf(emptyMap()) else knowledge.scores(id) }
        .stateIn(scope, SharingStarted.Eagerly, emptyMap())

    init {
        scope.launch {
            engine.outcomes.collect { r ->
                val s = _session.value ?: return@collect
                knowledge?.record(s.script, r.item, r.outcome, r.heard)
            }
        }
        scope.launch {
            engine.practised.collect { _session.value?.let { s -> knowledge?.addPracticeLine(s.script) } }
        }
        scope.launch {
            settings.rehearsal.collect {
                val lanesChanged = it.lanes != engine.state.value.settings.lanes
                engine.updateSettings(it)
                // The lane order changes the plan itself: re-plan in place, keeping the current line.
                if (lanesChanged) _session.value?.let { s -> refresh(s.doc) }
            }
        }
        scope.launch {
            engine.state.distinctUntilChangedBy { it.playing }.collect { onActive(it.playing) }
        }
    }

    /**
     * Loads a script for rehearsal. Starts at [from] when given, else at the last scope used for the script.
     * Reloading the same script and scope keeps the current position.
     */
    suspend fun open(script: ScriptId, title: String, doc: ScriptDocument, from: ItemId? = null) {
        val sc = settings.lastScope(script)
        val current = _session.value
        if (current != null && current.script == script && current.scope == sc && from == null) {
            _session.value = current.copy(doc = doc, title = title)
            return
        }
        load(script, title, doc, sc, from)
    }

    suspend fun setScope(scope: RehearsalScope) {
        val s = _session.value ?: return
        settings.setLastScope(s.script, scope)
        load(s.script, s.title, s.doc, scope, null)
    }

    /** Re-plans after the user's roles change, keeping the same line. */
    fun refresh(doc: ScriptDocument) {
        val s = _session.value ?: return
        val at = engine.state.value.current?.item
        _session.value = s.copy(doc = doc)
        val cues = RehearsalPlan.cues(doc, s.scope, mine(doc), engine.state.value.settings.lanes)
        val wasPlaying = engine.state.value.playing
        engine.load(cues, engine.state.value.settings, cues.indexOfFirst { it.item == at }.coerceAtLeast(0), weakSet(s.weakOnly))
        if (wasPlaying) engine.play()
    }

    fun updateSettings(transform: (RehearsalSettings) -> RehearsalSettings) {
        scope.launch { settings.setRehearsal(transform(settings.rehearsal.first()).clamped()) }
    }

    /**
     * Turns the weak spots run on or off: only the user's lines they have tried and score under
     * [tech.dukedigital.linewise.knowledge.Knowledge.WEAK], each with its cue. The set is taken when it starts, so a
     * line got right during the run stays in it until the next start.
     */
    suspend fun setWeakOnly(on: Boolean) {
        val s = _session.value ?: return
        if (on) knowledge?.let { k -> lastScores = k.scores(s.script).first() }
        _session.value = s.copy(weakOnly = on)
        val cues = RehearsalPlan.cues(s.doc, s.scope, mine(s.doc), engine.state.value.settings.lanes)
        engine.load(cues, engine.state.value.settings, 0, weakSet(on))
    }

    private var lastScores: Map<ItemId, Double> = emptyMap()

    private fun weakSet(on: Boolean): Set<ItemId>? =
        if (!on) null else lastScores.filterValues { tech.dukedigital.linewise.knowledge.Knowledge.weak(it) }.keys

    /** Forgets what the tracker knows about the open script. */
    suspend fun resetKnowledge() {
        val s = _session.value ?: return
        knowledge?.reset(s.script)
        if (s.weakOnly) setWeakOnly(false)
    }

    private suspend fun load(script: ScriptId, title: String, doc: ScriptDocument, sc: RehearsalScope, from: ItemId?) {
        val cues = RehearsalPlan.cues(doc, sc, mine(doc), settings.rehearsal.first().lanes)
        val start = from?.let { RehearsalPlan.startIndex(cues, doc, it) } ?: 0
        val weakOnly = _session.value?.takeIf { it.script == script }?.weakOnly ?: false
        engine.load(cues, settings.rehearsal.first(), start, weakSet(weakOnly))
        _session.value = Session(script, title, sc, doc, weakOnly)
    }

    private fun mine(doc: ScriptDocument) = doc.characters.filter { it.character.isMine }.map { it.character.id }.toSet()

    fun close() {
        engine.stop()
        _session.value = null
    }
}
