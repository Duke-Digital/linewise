package tech.dukedigital.linewise.ui.reader

import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.heading
import tech.dukedigital.linewise.model.allLines
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.Spacer
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import tech.dukedigital.linewise.edit.Editor
import tech.dukedigital.linewise.edit.ReviewQueue
import tech.dukedigital.linewise.edit.ScriptDocument
import tech.dukedigital.linewise.edit.SessionState
import tech.dukedigital.linewise.edit.StoredReview
import tech.dukedigital.linewise.importer.ReviewEntry
import tech.dukedigital.linewise.model.CharacterId
import tech.dukedigital.linewise.model.Item
import tech.dukedigital.linewise.model.ItemId
import tech.dukedigital.linewise.resources.*

/**
 * The review queue: what the importer was unsure about, with one-tap answers.
 * "Show" opens the line in the reader, where every editing tool is available.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReviewScreen(
    controller: ReaderController,
    onBack: () -> Unit,
    onShow: (ItemId) -> Unit,
    /** Opens the source view at an item, or at a page when the item is null. */
    onShowSource: (ItemId?, String?) -> Unit = { _, _ -> },
    /** Re-imports with the pages in this order, keeping edits. */
    onUsePageOrder: (List<String>) -> Unit = {},
    onArrangePages: () -> Unit = {},
    /** A re-import of this script is running (after a new page order). */
    busy: Boolean = false,
) {
    LaunchedEffect(controller) { controller.open() }
    val state by controller.state.collectAsState()
    val snackbar = remember { SnackbarHostState() }
    var merging by remember { mutableStateOf<CharacterId?>(null) }
    Scaffold(
        topBar = {
          Column {
            TopAppBar(
                title = { Text(stringResource(Res.string.review_title), Modifier.semantics { heading() }) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(painterResource(Res.drawable.ic_arrow_back), stringResource(Res.string.action_back)) } },
                actions = {
                    val open = state?.let { ReviewQueue.open(it) }.orEmpty()
                    if (open.isNotEmpty()) TextButton(onClick = controller::acceptAll) { Text(stringResource(Res.string.review_accept_all)) }
                },
            )
            if (busy) Column(Modifier.fillMaxWidth()) {
                androidx.compose.material3.LinearProgressIndicator(Modifier.fillMaxWidth())
                Text(stringResource(Res.string.review_rereading), style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
            }
          }
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        val st = state ?: return@Scaffold
        val open = ReviewQueue.open(st)
        if (open.isEmpty()) {
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                Text(stringResource(Res.string.review_empty), style = MaterialTheme.typography.bodyLarge)
            }
            return@Scaffold
        }
        val side = tech.dukedigital.linewise.ui.Adaptive.margin(tech.dukedigital.linewise.ui.Adaptive.READING)
        LazyColumn(
            contentPadding = PaddingValues(start = side, end = side, top = padding.calculateTopPadding() + 8.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(open, key = { it.position }) { r -> ReviewCard(r, st, controller, onShow, onShowSource, onMerge = { merging = it }, onUsePageOrder = onUsePageOrder, onArrangePages = onArrangePages) }
        }
    }
    merging?.let { from ->
        val doc = state?.doc ?: return@let
        MergeSheet(doc, from, onPick = { into -> merging = null; controller.mergeCharacters(from, into) }, onDismiss = { merging = null })
    }
}

@Composable
private fun ReviewCard(
    r: StoredReview, st: SessionState, controller: ReaderController, onShow: (ItemId) -> Unit,
    onShowSource: (ItemId?, String?) -> Unit, onMerge: (CharacterId) -> Unit,
    onUsePageOrder: (List<String>) -> Unit = {}, onArrangePages: () -> Unit = {},
) {
    val doc = st.doc
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Text(describe(r.entry, doc), style = MaterialTheme.typography.bodyLarge)
            Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                // Each entry can jump to its original page (review queue).
                val sourceItem = itemOf(r.entry)?.takeIf { st.doc.item(it)?.import?.source?.isNotEmpty() == true }
                val sourcePage = pageOf(r.entry)
                if (sourceItem != null || sourcePage != null) {
                    IconButton(onClick = { onShowSource(sourceItem, sourcePage) }) {
                        Icon(painterResource(Res.drawable.ic_article), stringResource(if (sourceItem != null) Res.string.action_show_on_page else Res.string.review_show_page))
                    }
                    Spacer(Modifier.weight(1f))
                }
                when (val e = r.entry) {
                    is ReviewEntry.ProvisionalCharacter -> {
                        TextButton(onClick = { controller.confirmCharacter(e.character) }) { Text(stringResource(Res.string.review_keep)) }
                        TextButton(onClick = { onMerge(e.character) }) { Text(stringResource(Res.string.review_merge_into)) }
                        e.firstItem?.let { id -> TextButton(onClick = { onShow(id) }) { Text(stringResource(Res.string.review_show)) } }
                    }
                    is ReviewEntry.LowConfidenceCue -> {
                        TextButton(onClick = { controller.acceptAsIs(listOf(e.item), emptyList()) }) { Text(stringResource(Res.string.review_looks_right)) }
                        TextButton(onClick = { onShow(e.item) }) { Text(stringResource(Res.string.review_show)) }
                    }
                    is ReviewEntry.UnsureWhoSpeaks -> {
                        TextButton(onClick = { controller.acceptAsIs(listOf(e.item), emptyList()) }) { Text(stringResource(Res.string.review_looks_right)) }
                        TextButton(onClick = { onShow(e.item) }) { Text(stringResource(Res.string.review_show)) }
                    }
                    is ReviewEntry.UnplacedText -> {
                        TextButton(onClick = { controller.select(listOf(e.item)); controller.toDirection() }) { Text(stringResource(Res.string.review_make_direction)) }
                        TextButton(onClick = { controller.select(listOf(e.item)); controller.delete() }) { Text(stringResource(Res.string.action_delete)) }
                        TextButton(onClick = { onShow(e.item) }) { Text(stringResource(Res.string.review_show)) }
                    }
                    is ReviewEntry.KeptFromBefore -> {
                        TextButton(onClick = { controller.dismissReview(r.position) }) { Text(stringResource(Res.string.review_keep)) }
                        TextButton(onClick = { controller.select(listOf(e.item)); controller.delete() }) { Text(stringResource(Res.string.action_delete)) }
                        TextButton(onClick = { onShow(e.item) }) { Text(stringResource(Res.string.review_show)) }
                    }
                    // Pages out of order or missing: accept the proposal in one tap, or arrange.
                    is ReviewEntry.PageOrderIssue -> {
                        if (e.report.reordered) TextButton(onClick = { onUsePageOrder(e.report.proposed) }) { Text(stringResource(Res.string.review_use_order)) }
                        TextButton(onClick = onArrangePages) { Text(stringResource(Res.string.review_arrange_pages)) }
                        if (!e.report.reordered) TextButton(onClick = { controller.dismissReview(r.position) }) { Text(stringResource(Res.string.review_got_it)) }
                    }
                    else -> TextButton(onClick = { controller.dismissReview(r.position) }) { Text(stringResource(Res.string.review_got_it)) }
                }
            }
        }
    }
}

private fun itemOf(e: ReviewEntry): ItemId? = when (e) {
    is ReviewEntry.ProvisionalCharacter -> e.firstItem
    is ReviewEntry.LowConfidenceCue -> e.item
    is ReviewEntry.UnsureWhoSpeaks -> e.item
    is ReviewEntry.UnplacedText -> e.item
    is ReviewEntry.KeptFromBefore -> e.item
    else -> null
}

private fun pageOf(e: ReviewEntry): String? = when (e) {
    is ReviewEntry.PagesWithoutText -> e.pages.firstOrNull()
    is ReviewEntry.MusicPagesSkipped -> e.pages.firstOrNull()
    is ReviewEntry.PageOrderIssue -> if (e.report.reordered)
        e.report.proposed.zip(e.report.proposed.sortedBy { it.trimEnd('L', 'R').toIntOrNull() ?: 0 }).firstOrNull { (a, b) -> a != b }?.first
    else e.report.missingNumbers.firstOrNull()?.let { e.report.pageBefore(it) }
    else -> null
}

@Composable
private fun describe(e: ReviewEntry, doc: ScriptDocument): String {
    fun excerpt(id: ItemId) = doc.item(id)?.let { Editor.textOf(it) }?.let { if (it.length > 60) it.take(57) + "…" else it } ?: ""
    fun speakers(id: ItemId) = (doc.item(id) as? Item.Line)?.speaker?.members?.mapNotNull { doc.character(it)?.name }?.joinToString(", ").orEmpty().ifEmpty { "?" }
    return when (e) {
        is ReviewEntry.ProvisionalCharacter -> lineCount(doc, e.character).let { n -> org.jetbrains.compose.resources.pluralStringResource(Res.plurals.review_provisional, n, doc.character(e.character)?.name ?: "?", n) }
        is ReviewEntry.LowConfidenceCue -> stringResource(Res.string.review_low_confidence, e.printed, speakers(e.item))
        is ReviewEntry.UnsureWhoSpeaks -> stringResource(Res.string.review_unsure, excerpt(e.item), speakers(e.item))
        is ReviewEntry.UnplacedText -> stringResource(Res.string.review_unplaced, excerpt(e.item))
        is ReviewEntry.KeptFromBefore -> stringResource(Res.string.review_kept_from_before, excerpt(e.item))
        is ReviewEntry.PageOrderIssue ->
            if (e.report.reordered) {
                val moved = e.report.proposed.zip(e.report.proposed.sortedBy { it.toIntOrNull() ?: 0 }).count { (a, b) -> a != b }
                org.jetbrains.compose.resources.pluralStringResource(Res.plurals.review_pages_out_of_order, moved, moved) +
                    (if (e.report.missingNumbers.isNotEmpty()) " " + stringResource(Res.string.review_page_order, ranges(e.report.missingNumbers)) else "")
            } else stringResource(Res.string.review_page_order, ranges(e.report.missingNumbers))
        is ReviewEntry.PagesWithoutText -> stringResource(Res.string.review_no_text, pageRanges(e.pages))
        is ReviewEntry.MusicPagesSkipped -> stringResource(Res.string.review_music, pageRanges(e.pages))
    }
}

private fun lineCount(doc: ScriptDocument, c: CharacterId) =
    // Lines inside side-by-side columns count too.
    doc.items.map { it.item }.allLines().count { it.speaker.members.contains(c) }

/** "1, 2, 3, 4, 7" as "1–4, 7". */
/**
 * Page IDs as ranges in file order, for example "3–7, 12L, 14R–16": halves of split spreads ("12L", "12R") run on
 * from the page before and into the page after.
 */
internal fun pageRanges(ids: List<String>): String {
    fun key(id: String): Pair<Int, Int>? {
        val side = when (id.lastOrNull()) { 'L' -> 1; 'R' -> 2; else -> 0 }
        val n = (if (side == 0) id else id.dropLast(1)).toIntOrNull() ?: return null
        return n to side
    }
    val pages = ids.distinct().mapNotNull { id -> key(id)?.let { id to it } }.sortedWith(compareBy({ it.second.first }, { it.second.second }))
    if (pages.isEmpty()) return ""
    // The page after (n, side): a whole page or a left half is followed by its right half or by the next page.
    fun follows(a: Pair<Int, Int>, b: Pair<Int, Int>) = when {
        a.second == 1 -> b == a.first to 2
        else -> b.first == a.first + 1 && b.second != 2
    }
    val out = mutableListOf<String>()
    var start = pages.first(); var prev = start
    for (p in pages.drop(1)) {
        if (follows(prev.second, p.second)) { prev = p; continue }
        out += if (start == prev) start.first else "${start.first}–${prev.first}"
        start = p; prev = p
    }
    out += if (start == prev) start.first else "${start.first}–${prev.first}"
    return out.joinToString(", ")
}

internal fun ranges(ns: List<Int>): String {
    if (ns.isEmpty()) return ""
    val s = ns.sorted().distinct()
    val out = mutableListOf<String>()
    var start = s.first(); var prev = start
    for (n in s.drop(1) + Int.MIN_VALUE) {
        if (n == prev + 1) { prev = n; continue }
        out += if (start == prev) "$start" else "$start–$prev"
        start = n; prev = n
    }
    return out.joinToString(", ")
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MergeSheet(doc: ScriptDocument, from: CharacterId, onPick: (CharacterId) -> Unit, onDismiss: () -> Unit) {
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = state) {
        Column(Modifier.padding(horizontal = 24.dp).padding(bottom = 24.dp)) {
            Text(stringResource(Res.string.review_merge_title, doc.character(from)?.name ?: ""), style = MaterialTheme.typography.titleLarge)
            LazyColumn {
                items(doc.characters.map { it.character }.filter { it.id != from }, key = { it.id.value }) { c ->
                    Text(
                        c.name, style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.fillMaxWidth().clickable { onPick(c.id) }.padding(vertical = 12.dp),
                    )
                }
            }
        }
    }
}
