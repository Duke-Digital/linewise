package tech.dukedigital.linewise.ui.source

import androidx.compose.ui.semantics.heading
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.Dialog
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListItemInfo
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.zIndex
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import tech.dukedigital.linewise.data.PageImages
import tech.dukedigital.linewise.importer.PageArrange
import tech.dukedigital.linewise.importer.PageOrderReport
import tech.dukedigital.linewise.importer.ReviewEntry
import tech.dukedigital.linewise.resources.*
import tech.dukedigital.linewise.ui.LocalReduceMotion
import tech.dukedigital.linewise.ui.reader.ReaderController

/**
 * Arranging a script's pages by hand. The file is never changed: the order is kept
 * with the script and applied by re-importing, which keeps the user's edits.
 */
@Composable
fun PageOrderRoute(
    controller: ReaderController,
    title: String,
    pages: PageImages?,
    /** The order the user accepted before, if any. */
    savedOrder: List<String>?,
    onBack: () -> Unit,
    onApply: (List<String>) -> Unit,
) {
    LaunchedEffect(controller) { controller.open() }
    val state by controller.state.collectAsState()
    val report = state?.review?.map { it.entry }?.filterIsInstance<ReviewEntry.PageOrderIssue>()?.firstOrNull()?.report
    var fileOrder by remember { mutableStateOf<List<String>?>(null) }
    var loaded by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { fileOrder = pages?.pageIds(controller.script); loaded = true }
    PageOrderScreen(
        title = title,
        fileOrder = fileOrder,
        noFile = loaded && fileOrder == null,
        start = savedOrder ?: fileOrder,
        report = report,
        thumbnail = { id -> pages?.render(controller.script, id, 180, 0f) },
        page = pages?.let { p -> { id, width -> p.render(controller.script, id, width, 0f) } },
        onBack = onBack,
        onApply = onApply,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PageOrderScreen(
    title: String,
    fileOrder: List<String>?,
    noFile: Boolean,
    start: List<String>?,
    report: PageOrderReport?,
    thumbnail: suspend (String) -> ImageBitmap?,
    onBack: () -> Unit,
    onApply: (List<String>) -> Unit,
    /** A page drawn at a width, for looking at one page large (asked 2026-12-03); null when there is no file. */
    page: (suspend (String, Int) -> ImageBitmap?)? = null,
    /** Opens with this page (by place in the order) shown large: for screenshots. */
    initialViewing: Int? = null,
) {
    val order = remember(start) { mutableStateListOf<String>().apply { start?.let { addAll(it) } } }
    // The page being looked at large, by its place in the current order.
    var viewing by remember { mutableStateOf(initialViewing) }
    val selected = remember { mutableStateListOf<String>() }
    var moving by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    val printed = report?.printed.orEmpty()
    val gaps = remember(order.toList(), printed) { PageArrange.gaps(order, printed) }
    fun moveAfter(after: String?) {
        val next = PageArrange.move(order, selected.toSet(), after)
        order.clear(); order.addAll(next); selected.clear(); moving = false
    }
    val list = rememberLazyListState()
    val scope = rememberCoroutineScope()
    // Keyed on the list too: the pages usually arrive after the first frame, and `order` is a new list then.
    val drag = remember(list, order) { PageDrag(list, order, scope) }
    val density = LocalDensity.current
    // Near the top or bottom edge, a dragged page scrolls the list, faster the closer it gets.
    LaunchedEffect(drag.id) {
        if (drag.id == null) return@LaunchedEffect
        val edge = with(density) { 72.dp.toPx() }
        val fastest = with(density) { 18.dp.toPx() }
        while (true) {
            withFrameNanos { }
            val step = drag.edgeScroll(edge, fastest)
            if (step != 0f) { list.scrollBy(step); drag.settle() }
        }
    }
    val reduceMotion = LocalReduceMotion.current
    Scaffold(
        topBar = {
            Column {
                TopAppBar(
                    title = {
                        Column(Modifier.semantics(mergeDescendants = true) { heading() }) {
                            Text(stringResource(Res.string.pages_title))
                            Text(title, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                        }
                    },
                    navigationIcon = { IconButton(onClick = onBack) { Icon(painterResource(Res.drawable.ic_arrow_back), stringResource(Res.string.action_back)) } },
                    actions = {
                        Box {
                            IconButton(onClick = { menu = true }) { Icon(painterResource(Res.drawable.ic_more_vert), stringResource(Res.string.action_more_options)) }
                            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                if (report != null && report.reordered) DropdownMenuItem(
                                    text = { Text(stringResource(Res.string.pages_use_suggested)) },
                                    onClick = { menu = false; order.clear(); order.addAll(report.proposed); selected.clear() },
                                )
                                if (fileOrder != null) DropdownMenuItem(
                                    text = { Text(stringResource(Res.string.pages_file_order)) },
                                    onClick = { menu = false; order.clear(); order.addAll(fileOrder); selected.clear() },
                                )
                            }
                        }
                    },
                )
                if (moving) Surface(color = MaterialTheme.colorScheme.secondaryContainer, contentColor = MaterialTheme.colorScheme.onSecondaryContainer) {
                    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(org.jetbrains.compose.resources.pluralStringResource(Res.plurals.pages_pick_target, selected.size, selected.size), style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.weight(1f).padding(vertical = 12.dp))
                        TextButton(onClick = { moveAfter(null) }, colors = androidx.compose.material3.ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onSecondaryContainer)) { Text(stringResource(Res.string.pages_to_start)) }
                        TextButton(onClick = { moving = false }, colors = androidx.compose.material3.ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onSecondaryContainer)) { Text(stringResource(Res.string.section_cancel)) }
                    }
                }
            }
        },
        bottomBar = {
            Surface(tonalElevation = 3.dp) {
                Row(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (selected.isNotEmpty() && !moving) {
                        TextButton(onClick = { selected.clear() }) { Text(stringResource(Res.string.pages_clear, selected.size)) }
                        Spacer(Modifier.weight(1f))
                        Button(onClick = { moving = true }) { Text(stringResource(Res.string.pages_move)) }
                    } else if (androidx.compose.ui.platform.LocalDensity.current.fontScale > 1.3f) {
                        // Large text: the hint above the button, not squeezed into a column beside it.
                        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.End) {
                            Text(stringResource(Res.string.pages_hint), style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp))
                            Button(onClick = { onApply(order.toList()) }, enabled = order.isNotEmpty() && order.toList() != start && !moving) {
                                Text(stringResource(Res.string.pages_apply))
                            }
                        }
                    } else {
                        Text(stringResource(Res.string.pages_hint), style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
                        Button(onClick = { onApply(order.toList()) }, enabled = order.isNotEmpty() && order.toList() != start && !moving) {
                            Text(stringResource(Res.string.pages_apply))
                        }
                    }
                }
            }
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            when {
                noFile -> Text(stringResource(Res.string.source_no_file), Modifier.align(Alignment.Center).padding(32.dp))
                order.isEmpty() -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                else -> LazyColumn(Modifier.fillMaxSize(), state = list) {
                    items(order.toList(), key = { it }) { id ->
                      val dragging = drag.id == id
                      Column(
                          when {
                              dragging -> Modifier.zIndex(1f).graphicsLayer { translationY = drag.offset }.shadow(8.dp)
                              reduceMotion -> Modifier
                              else -> Modifier.animateItem()
                          },
                      ) {
                        val isSel = id in selected
                        PageRow(
                            id = id, printed = printed[id], selected = isSel, moving = moving, dragging = dragging, thumbnail = thumbnail,
                            drag = drag,
                            onView = if (page != null && !moving) ({ viewing = order.indexOf(id) }) else null,
                            onClick = {
                                when {
                                    moving -> moveAfter(id)
                                    isSel -> selected.remove(id)
                                    else -> selected.add(id)
                                }
                            },
                        )
                        gaps[id]?.let { g ->
                            Text(
                                if (g.first == g.last) stringResource(Res.string.pages_gap, "${g.first}") else stringResource(Res.string.pages_gap_range, "${g.first}–${g.last}"),
                                style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.error,
                                modifier = Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.4f))
                                    .padding(horizontal = 24.dp, vertical = 6.dp),
                            )
                        }
                        HorizontalDivider()
                      }
                    }
                }
            }
        }
    }
    val v = viewing
    if (page != null && v != null && v in order.indices) {
        PageViewer(order.toList(), v, printed, page, onAt = { viewing = it.coerceIn(0, order.size - 1) }, onClose = { viewing = null })
    }
}

/**
 * One page large, as in the source view (pinch or double-tap to zoom, drag to pan), with its number, its place in the
 * order and previous and next through the order as it stands. Looking never moves a page.
 */
@Composable
private fun PageViewer(
    order: List<String>, at: Int, printed: Map<String, Int>, render: suspend (String, Int) -> ImageBitmap?,
    onAt: (Int) -> Unit, onClose: () -> Unit,
) {
    val id = order[at]
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
            Column(Modifier.fillMaxSize().systemBarsPadding()) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onClose) { Icon(painterResource(Res.drawable.ic_close), stringResource(Res.string.action_close)) }
                    Column(Modifier.weight(1f).padding(start = 4.dp)) {
                        val p = printed[id]
                        Text(if (p != null) stringResource(Res.string.pages_printed, p) else stringResource(Res.string.pages_unnumbered),
                            style = MaterialTheme.typography.titleLarge)
                        Text(stringResource(Res.string.pages_file_page, id) + " · " + stringResource(Res.string.pages_view_position, at + 1, order.size),
                            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    IconButton(onClick = { onAt(at - 1) }, enabled = at > 0) {
                        Icon(painterResource(Res.drawable.ic_chevron_left), stringResource(Res.string.pages_view_previous))
                    }
                    IconButton(onClick = { onAt(at + 1) }, enabled = at < order.size - 1) {
                        Icon(painterResource(Res.drawable.ic_chevron_right), stringResource(Res.string.pages_view_next))
                    }
                }
                PageView(
                    page = id, skew = 0f, render = { pg, width, _ -> render(pg, width) }, renderKey = 0,
                    boxes = emptyList(), selected = null, onTap = {}, modifier = Modifier.fillMaxWidth().weight(1f),
                )
            }
        }
    }
}

@Composable
private fun PageRow(
    id: String, printed: Int?, selected: Boolean, moving: Boolean, dragging: Boolean, thumbnail: suspend (String) -> ImageBitmap?,
    drag: PageDrag, onClick: () -> Unit, onView: (() -> Unit)? = null,
) {
    var image by remember(id) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(id) { image = thumbnail(id) }
    Row(
        Modifier.fillMaxWidth()
            .background(when {
                selected -> MaterialTheme.colorScheme.secondaryContainer
                dragging -> MaterialTheme.colorScheme.surfaceContainerHigh
                else -> MaterialTheme.colorScheme.surface
            })
            .clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (!moving) Checkbox(checked = selected, onCheckedChange = null)
        // A tap on the thumbnail shows the page large; a tap elsewhere on the row ticks it.
        val viewLabel = stringResource(Res.string.pages_view, printed?.toString() ?: id)
        Box(
            Modifier.width(48.dp).height(62.dp).background(MaterialTheme.colorScheme.surfaceContainerHighest)
                .then(if (onView != null) Modifier.clickable(onClickLabel = viewLabel, onClick = onView).semantics { contentDescription = viewLabel } else Modifier),
            contentAlignment = Alignment.Center,
        ) {
            image?.let { Image(it, null, Modifier.size(48.dp, 62.dp)) }
        }
        Column(Modifier.weight(1f)) {
            Text(if (printed != null) stringResource(Res.string.pages_printed, printed) else stringResource(Res.string.pages_unnumbered),
                style = MaterialTheme.typography.bodyLarge)
            Text(stringResource(Res.string.pages_file_page, id), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (!moving) {
            // The handle: drag it to move this one page. Screen readers get Move up / Move down instead.
            val label = stringResource(Res.string.pages_drag)
            val up = stringResource(Res.string.action_move_up)
            val down = stringResource(Res.string.action_move_down)
            Box(
                Modifier.size(48.dp)
                    .pointerInput(id, drag) {
                        detectVerticalDragGestures(
                            onDragStart = { drag.start(id) },
                            onDragEnd = { drag.end() },
                            onDragCancel = { drag.end() },
                        ) { change, dy -> change.consume(); drag.by(dy) }
                    }
                    .semantics {
                        contentDescription = label
                        customActions = listOf(
                            CustomAccessibilityAction(up) { drag.step(id, -1) },
                            CustomAccessibilityAction(down) { drag.step(id, 1) },
                        )
                    },
                contentAlignment = Alignment.Center,
            ) {
                Icon(painterResource(Res.drawable.ic_drag_indicator), null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/**
 * One page being dragged by its handle. The row is drawn under the finger; the order changes as its middle
 * passes a neighbour's middle (neighbours differ in height when a gap note sits under them, and comparing
 * middles keeps a swap from undoing itself).
 */
private class PageDrag(private val list: LazyListState, private val order: MutableList<String>, private val scope: CoroutineScope) {
    var id by mutableStateOf<String?>(null)
        private set
    /** Where the row's top was in the viewport when the drag began, and how far the finger has moved since. */
    private var startTop = 0f
    private var moved by mutableFloatStateOf(0f)

    private fun info(): LazyListItemInfo? = id?.let { k -> list.layoutInfo.visibleItemsInfo.firstOrNull { it.key == k } }

    /** How far to draw the row from where the list has placed it. */
    val offset: Float get() = info()?.let { startTop + moved - it.offset } ?: 0f

    fun start(key: String) {
        val item = list.layoutInfo.visibleItemsInfo.firstOrNull { it.key == key } ?: return
        id = key; startTop = item.offset.toFloat(); moved = 0f
    }

    fun by(dy: Float) { moved += dy; settle() }

    fun end() { id = null; moved = 0f }

    /** Swaps with one neighbour if the dragged row's middle has passed that neighbour's; the next frame does the next. */
    fun settle() {
        val cur = info() ?: return
        val middle = startTop + moved + cur.size / 2f
        val items = list.layoutInfo.visibleItemsInfo
        val next = items.firstOrNull { it.index == cur.index + 1 }
        val prev = items.firstOrNull { it.index == cur.index - 1 }
        val target = when {
            next != null && middle > next.offset + next.size / 2f -> next
            prev != null && middle < prev.offset + prev.size / 2f -> prev
            else -> return
        }
        swap(cur.index, target.index)
    }

    /** Scroll step for this frame: negative near the top edge, positive near the bottom, else 0. */
    fun edgeScroll(edge: Float, fastest: Float): Float {
        val cur = info() ?: return 0f
        val top = startTop + moved
        val bottom = top + cur.size
        val info = list.layoutInfo
        return when {
            top < info.viewportStartOffset + edge && list.canScrollBackward ->
                -fastest * ((info.viewportStartOffset + edge - top) / edge).coerceIn(0f, 1f)
            bottom > info.viewportEndOffset - edge && list.canScrollForward ->
                fastest * ((bottom - (info.viewportEndOffset - edge)) / edge).coerceIn(0f, 1f)
            else -> 0f
        }
    }

    /** Moves a page one place up or down (the handle's accessibility actions). */
    fun step(key: String, by: Int): Boolean {
        val from = order.indexOf(key)
        val to = from + by
        if (from < 0 || to !in order.indices) return false
        swap(from, to)
        return true
    }

    private fun swap(from: Int, to: Int) {
        // The list keeps its place by the first visible item's key; when that item is the one moving, hold the
        // scroll position by index instead so the list does not jump along with it.
        val first = list.firstVisibleItemIndex
        if (from == first || to == first) {
            val offset = list.firstVisibleItemScrollOffset
            scope.launch { list.scrollToItem(first, offset) }
        }
        order.add(to, order.removeAt(from))
    }
}
