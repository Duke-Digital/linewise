package tech.dukedigital.linewise.rehearsal

import kotlinx.coroutines.flow.first
import org.jetbrains.compose.resources.getString
import tech.dukedigital.linewise.data.ScriptRepository
import tech.dukedigital.linewise.data.SectionRepository
import tech.dukedigital.linewise.data.SettingsRepository
import tech.dukedigital.linewise.db.LinewiseDatabase
import tech.dukedigital.linewise.edit.ScriptSession
import tech.dukedigital.linewise.model.HeadingLevel
import tech.dukedigital.linewise.model.Item
import tech.dukedigital.linewise.model.ItemId
import tech.dukedigital.linewise.model.ScriptId
import tech.dukedigital.linewise.model.SectionId
import tech.dukedigital.linewise.resources.Res
import tech.dukedigital.linewise.resources.car_again
import tech.dukedigital.linewise.resources.car_continue
import tech.dukedigital.linewise.resources.car_next_scene
import tech.dukedigital.linewise.resources.car_scripts
import tech.dukedigital.linewise.resources.car_scenes
import tech.dukedigital.linewise.resources.car_weak_spots
import tech.dukedigital.linewise.resources.rehearsal_scope_all
import tech.dukedigital.linewise.resources.sections_title
import tech.dukedigital.linewise.ui.library.LibraryOrder
import tech.dukedigital.linewise.ui.library.LibrarySort

/**
 * What Android Auto (and any other media browser) can browse and play. The car draws its own
 * screens from these nodes: the scripts, and under each one Continue, Whole script, Weak spots, the user's sections
 * and the script's acts, scenes and songs. Playing one starts that rehearsal, exactly as the rehearsal screen would.
 * No editing and nothing to read: only what can be done while driving.
 */
class CarLibrary(
    private val db: LinewiseDatabase,
    private val io: kotlinx.coroutines.CoroutineDispatcher,
    private val scripts: ScriptRepository,
    private val settings: SettingsRepository,
    private val rehearsal: RehearsalController,
    private val knowledge: tech.dukedigital.linewise.data.KnowledgeRepository?,
) {
    /** One entry: a folder ([playable] false) or something to play. [group] heads a run of entries in the car's list. */
    data class Node(
        val id: String,
        val title: String,
        val subtitle: String? = null,
        val playable: Boolean,
        val group: String? = null,
        /** The script whose cover the entry shows. */
        val script: ScriptId? = null,
        /** A tab along the top of the car's screen, which shows a plain icon rather than a cover. */
        val tab: Boolean = false,
    )

    /** What a playable entry starts. */
    data class Start(val script: ScriptId, val scope: RehearsalScope?, val weakOnly: Boolean = false)

    /** The names of the two extra buttons beside play: Again and Next scene. */
    suspend fun buttonLabels(): Pair<String, String> = getString(Res.string.car_again) to getString(Res.string.car_next_scene)

    suspend fun children(parent: String): List<Node> = when {
        // The car makes every folder at the top a tab, and tabs show only a plain icon: so one Scripts tab,
        // with the scripts under it as a grid of their covers.
        parent == ROOT -> listOf(Node(SCRIPTS, getString(Res.string.car_scripts), playable = false, tab = true))
        parent == SCRIPTS -> scriptNodes()
        parent.startsWith(SCRIPT) -> scriptChildren(ScriptId(parent.removePrefix(SCRIPT)))
        else -> emptyList()
    }

    /** The library's active scripts, pinned first, then the most recently opened. */
    private suspend fun scriptNodes(): List<Node> =
        LibraryOrder.sorted(scripts.library.first(), LibrarySort.LAST_OPENED).map { e ->
            Node(SCRIPT + e.script.id.value, e.script.title, playable = false, script = e.script.id)
        }

    private suspend fun scriptChildren(script: ScriptId): List<Node> {
        val doc = ScriptSession.open(script, db, io).state.value.doc
        val sections = SectionRepository(db, io).sections(script).first()
        val last = settings.lastScope(script)
        val all = getString(Res.string.rehearsal_scope_all)
        val nodes = mutableListOf<Node>()
        nodes += Node(play(script, CONTINUE), getString(Res.string.car_continue), scopeName(last, doc, all), true, script = script)
        nodes += Node(play(script, ALL), all, playable = true, script = script)
        val weak = weakLines(script, doc)
        if (weak > 0) nodes += Node(play(script, WEAK), getString(Res.string.car_weak_spots, weak), playable = true, script = script)
        val secTitle = getString(Res.string.sections_title)
        sections.forEach { nodes += Node(play(script, SECTION + it.id.value), it.name, playable = true, group = secTitle, script = script) }
        // Scenes under the act they are in, so "Scene 1" of each act can be told apart.
        val scenes = getString(Res.string.car_scenes)
        var act: String? = null
        for (h in doc.items.map { it.item }.filterIsInstance<Item.Heading>()) {
            if (h.level == HeadingLevel.ACT) act = h.title
            val title = (if (h.level == HeadingLevel.SONG) "♪ " else "") + h.title
            nodes += Node(play(script, HEADING + h.id.value), title, act.takeIf { h.level != HeadingLevel.ACT }, true, group = scenes, script = script)
        }
        return nodes
    }

    private suspend fun weakLines(script: ScriptId, doc: tech.dukedigital.linewise.edit.ScriptDocument): Int {
        val k = knowledge ?: return 0
        val scores = k.scores(script).first()
        val mine = doc.characters.filter { it.character.isMine }.map { it.character.id }.toSet()
        return RehearsalPlan.cues(doc, RehearsalScope.WholeScript, mine)
            .count { it.kind == Cue.Kind.LINE && it.mine && scores[it.item]?.let { s -> tech.dukedigital.linewise.knowledge.Knowledge.weak(s) } == true }
    }

    /**
     * A spoken or typed request ("play Cinderella on Linewise"): the scripts whose title has every word of [query],
     * each as its Continue entry, most recently opened first. A blank query is the last script opened.
     */
    suspend fun search(query: String): List<Node> {
        val entries = LibraryOrder.sorted(scripts.library.first(), LibrarySort.LAST_OPENED)
        val found = if (query.isBlank()) entries.take(1) else LibraryOrder.search(entries, query, emptyMap(), LibrarySort.LAST_OPENED)
        val label = getString(Res.string.car_continue)
        return found.map { e -> Node(play(e.script.id, CONTINUE), e.script.title, label, true, script = e.script.id) }
    }

    /** Plays the first script [search] finds; false when none matches. */
    suspend fun playSearch(query: String): Boolean = search(query).firstOrNull()?.let { play(it.id) } ?: false

    private fun scopeName(scope: RehearsalScope, doc: tech.dukedigital.linewise.edit.ScriptDocument, all: String) = when (scope) {
        is RehearsalScope.FromHeading -> (doc.item(scope.heading) as? Item.Heading)?.title ?: all
        is RehearsalScope.InSection -> scope.section.name
        else -> all
    }

    /**
     * Starts what [id] names and plays it; false when it names nothing (a script deleted since the list was shown).
     * Continue picks up the rehearsal already loaded for that script where it stands, else its last scope.
     */
    suspend fun play(id: String): Boolean {
        val start = parse(id) ?: return false
        val entry = scripts.library.first().firstOrNull { it.script.id == start.script } ?: return false
        val current = rehearsal.session.value
        if (start.scope == null && current?.script == start.script) {
            rehearsal.engine.play()
            return true
        }
        val doc = ScriptSession.open(start.script, db, io).state.value.doc
        rehearsal.engine.pause()
        rehearsal.open(start.script, entry.script.title, doc)
        val scope = when (val sc = start.scope) {
            is RehearsalScope.InSection -> SectionRepository(db, io).sections(start.script).first().firstOrNull { it.id == sc.section.id }
                ?.let { RehearsalScope.InSection(it) } ?: return false
            else -> sc
        }
        if (scope != null) rehearsal.setScope(scope)
        if (rehearsal.session.value?.weakOnly != start.weakOnly) rehearsal.setWeakOnly(start.weakOnly)
        if (scope != null && !start.weakOnly) rehearsal.engine.jumpTo(0)
        rehearsal.engine.play()
        scripts.markOpened(start.script)
        return true
    }

    companion object {
        const val ROOT = "root"
        const val SCRIPTS = "scripts"
        private const val SCRIPT = "script/"
        private const val PLAY = "play/"
        private const val CONTINUE = "continue"
        private const val ALL = "all"
        private const val WEAK = "weak"
        private const val SECTION = "section/"
        private const val HEADING = "heading/"

        private fun play(script: ScriptId, what: String) = PLAY + script.value + "/" + what

        /** What a playable id starts; null for folders and anything unknown. Continue has no scope of its own. */
        fun parse(id: String): Start? {
            if (!id.startsWith(PLAY)) return null
            val rest = id.removePrefix(PLAY)
            val slash = rest.indexOf('/').takeIf { it > 0 } ?: return null
            val script = ScriptId(rest.substring(0, slash))
            val what = rest.substring(slash + 1)
            return when {
                what == CONTINUE -> Start(script, null)
                what == ALL -> Start(script, RehearsalScope.WholeScript)
                what == WEAK -> Start(script, RehearsalScope.WholeScript, weakOnly = true)
                what.startsWith(HEADING) -> Start(script, RehearsalScope.FromHeading(ItemId(what.removePrefix(HEADING))))
                // The section itself is looked up when played; the placeholder carries its id.
                what.startsWith(SECTION) -> Start(script, RehearsalScope.InSection(placeholder(SectionId(what.removePrefix(SECTION)))))
                else -> null
            }
        }

        private fun placeholder(id: SectionId) = tech.dukedigital.linewise.model.Section(id, "", ItemId(""), ItemId(""), 0.0, 0.0)
    }
}
