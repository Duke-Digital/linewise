package tech.dukedigital.linewise.ui.source

import androidx.compose.ui.semantics.heading
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import tech.dukedigital.linewise.data.PageImages
import tech.dukedigital.linewise.edit.Editor
import tech.dukedigital.linewise.edit.ScriptDocument
import tech.dukedigital.linewise.model.Box as PageBox
import tech.dukedigital.linewise.model.Item
import tech.dukedigital.linewise.model.ItemId
import tech.dukedigital.linewise.model.ScriptId
import tech.dukedigital.linewise.resources.*
import tech.dukedigital.linewise.ui.reader.ReaderController
import kotlin.math.max
import kotlin.math.min

/** What the page view is showing: one page, and the item highlighted on it. */
data class SourceTarget(val page: String, val item: ItemId?)

/** Where to open the source view: at an item's first page, else a page, else the first page. */
fun startTarget(doc: ScriptDocument?, item: ItemId?, page: String?): SourceTarget {
    val p = item?.let { doc?.item(it) }?.import?.source?.firstOrNull()?.page ?: page ?: "1"
    return SourceTarget(p, item)
}

/** Items with a box on [page], in script order, with that box. Lines inside lanes count separately. */
fun itemsOnPage(doc: ScriptDocument, page: String): List<Pair<Item, PageBox>> = doc.items.flatMap { placed ->
    val item = placed.item
    val inner = if (item is Item.ParallelBlock) item.lanes.flatMap { it.lines } else listOf(item)
    inner.mapNotNull { i -> i.import.source.firstOrNull { it.page == page }?.let { i to it.box } }
}


/**
 * The source view: the original page beside the parsed lines, with the selected item's boxes
 * highlighted. The main tool for checking an OCR result. Pinch or double-tap to zoom; tap a box or a line to
 * select it.
 */
@Composable
fun SourceRoute(
    controller: ReaderController,
    title: String,
    pages: PageImages?,
    item: ItemId?,
    page: String?,
    onBack: () -> Unit,
    onOpenInReader: (ItemId) -> Unit,
    /** Asks the user for the script's file and keeps it; calls its argument once kept. Null where unsupported. */
    onFindFile: ((onKept: () -> Unit) -> Unit)?,
) {
    LaunchedEffect(controller) { controller.open() }
    val state by controller.state.collectAsState()
    val doc = state?.doc
    var target by remember { mutableStateOf<SourceTarget?>(null) }
    if (target == null && doc != null) target = startTarget(doc, item, page)
    var fileVersion by remember { mutableIntStateOf(0) }
    var pageIds by remember { mutableStateOf<List<String>?>(null) }
    var checked by remember { mutableStateOf(false) }
    LaunchedEffect(fileVersion) { pageIds = pages?.pageIds(controller.script); checked = true }

    SourceScreen(
        title = title,
        doc = doc,
        target = target,
        pageIds = pageIds,
        noFile = checked && pageIds == null,
        render = { p, width, skew -> pages?.render(controller.script, p, width, skew) },
        renderKey = fileVersion,
        onTarget = { target = it },
        onBack = onBack,
        onOpenInReader = onOpenInReader,
        onFindFile = onFindFile?.let { find -> { find { fileVersion++ } } },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SourceScreen(
    title: String,
    doc: ScriptDocument?,
    target: SourceTarget?,
    /** The file's page IDs in file order, halves of split spreads included; null until known. */
    pageIds: List<String>?,
    noFile: Boolean,
    render: suspend (page: String, widthPx: Int, skew: Float) -> ImageBitmap?,
    renderKey: Int = 0,
    onTarget: (SourceTarget) -> Unit,
    onBack: () -> Unit,
    onOpenInReader: (ItemId) -> Unit,
    onFindFile: (() -> Unit)?,
) {
    val page = target?.page
    // Moving between pages follows the file: halves of a spread are pages of their own.
    val at = page?.let { pageIds?.indexOf(it) } ?: -1
    val fileCount = pageIds?.lastOrNull()?.trimEnd('L', 'R')
    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column(Modifier.semantics(mergeDescendants = true) { heading() }) {
                        Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (page != null && !noFile) Text(
                            if (fileCount != null) stringResource(Res.string.source_page_of, page, fileCount) else stringResource(Res.string.source_page, page),
                            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(painterResource(Res.drawable.ic_arrow_back), stringResource(Res.string.action_back)) }
                },
                actions = {
                    if (page != null && pageIds != null && !noFile) {
                        IconButton(onClick = { onTarget(SourceTarget(pageIds[at - 1], null)) }, enabled = at > 0) {
                            Icon(painterResource(Res.drawable.ic_chevron_left), stringResource(Res.string.source_prev_page))
                        }
                        IconButton(onClick = { onTarget(SourceTarget(pageIds[at + 1], null)) }, enabled = at in 0 until pageIds.size - 1) {
                            Icon(painterResource(Res.drawable.ic_chevron_right), stringResource(Res.string.source_next_page))
                        }
                    }
                },
            )
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            when {
                doc == null || target == null || page == null -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                noFile -> NoFile(onFindFile, Modifier.align(Alignment.Center))
                else -> {
                    val onPage = remember(doc, page) { itemsOnPage(doc, page) }
                    // OCR'd pages carry the scan's tilt; draw the page straightened the same way.
                    val skew = remember(doc, page) {
                        doc.items.firstNotNullOfOrNull { p -> p.item.import.source.firstOrNull { it.page == page }?.skew } ?: 0f
                    }
                    val selectedItem = target.item?.let { doc.item(it) }
                    BoxWithConstraints(Modifier.fillMaxSize()) {
                        val wide = maxWidth > 600.dp && maxWidth > maxHeight
                        val pageView = @Composable { m: Modifier ->
                            PageView(
                                page = page, skew = skew, render = render, renderKey = renderKey,
                                boxes = onPage.map { it.first.id to it.second },
                                selected = target.item,
                                onTap = { id -> onTarget(SourceTarget(page, id)) },
                                modifier = m,
                            )
                        }
                        val list = @Composable { m: Modifier ->
                            PageItems(doc, onPage.map { it.first }, target.item, selectedItem, page,
                                onSelect = { onTarget(SourceTarget(page, it)) },
                                onPage = { onTarget(SourceTarget(it, target.item)) },
                                onOpenInReader = onOpenInReader, modifier = m)
                        }
                        if (wide) Row(Modifier.fillMaxSize()) {
                            pageView(Modifier.weight(1f).fillMaxHeight())
                            list(Modifier.widthIn(max = 480.dp).weight(1f).fillMaxHeight())
                        } else Column(Modifier.fillMaxSize()) {
                            pageView(Modifier.weight(0.58f).fillMaxWidth())
                            HorizontalDivider()
                            list(Modifier.weight(0.42f).fillMaxWidth())
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun NoFile(onFindFile: (() -> Unit)?, modifier: Modifier) {
    Column(modifier.padding(32.dp).widthIn(max = 480.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text(stringResource(Res.string.source_no_file), style = MaterialTheme.typography.bodyLarge)
        if (onFindFile != null) Button(onClick = onFindFile) { Text(stringResource(Res.string.source_find_file)) }
    }
}

/**
 * The page image with the selected item's box drawn over it. Opens zoomed in on the selection; pinch to zoom,
 * drag to pan, double-tap to switch between the whole page and a close-up, tap a box to select its item.
 */
@Composable
internal fun PageView(
    page: String,
    skew: Float,
    render: suspend (String, Int, Float) -> ImageBitmap?,
    renderKey: Int,
    boxes: List<Pair<ItemId, PageBox>>,
    selected: ItemId?,
    onTap: (ItemId) -> Unit,
    modifier: Modifier,
) {
    // Clipped: the zoomed page must not draw over the line list.
    BoxWithConstraints(modifier.clipToBounds().background(MaterialTheme.colorScheme.surfaceContainerHighest)) {
        val density = LocalDensity.current
        val cw = with(density) { maxWidth.toPx() }
        val ch = with(density) { maxHeight.toPx() }
        // Draw at twice the fitted width (capped), so a close-up stays sharp.
        val widthPx = min(2400, (cw * 2.5f).toInt()).coerceAtLeast(200)
        var image by remember(page) { mutableStateOf<ImageBitmap?>(null) }
        var failed by remember(page) { mutableStateOf(false) }
        LaunchedEffect(page, widthPx, renderKey, skew) {
            val img = render(page, widthPx, skew)
            image = img; failed = img == null
        }
        val img = image
        if (img == null) {
            if (failed) Text(stringResource(Res.string.source_unavailable), Modifier.align(Alignment.Center).padding(24.dp))
            else CircularProgressIndicator(Modifier.align(Alignment.Center))
            return@BoxWithConstraints
        }

        // The page fitted inside the view, centred; zoom [scale] about the view's centre, then shift by [pan].
        val fit = min(cw / img.width, ch / img.height)
        val fw = img.width * fit; val fh = img.height * fit
        val origin = Offset((cw - fw) / 2, (ch - fh) / 2)
        val centre = Offset(cw / 2, ch / 2)
        var scale by remember(page) { mutableFloatStateOf(1f) }
        var pan by remember(page) { mutableStateOf(Offset.Zero) }
        fun clampPan(p: Offset, s: Float): Offset {
            val mx = max(0f, (fw * s - cw) / 2); val my = max(0f, (fh * s - ch) / 2)
            return Offset(p.x.coerceIn(-mx, mx), p.y.coerceIn(-my, my))
        }
        fun toScreen(q: Offset) = centre + (origin + q - centre) * scale + pan
        fun toPage(s: Offset) = (s - centre - pan) / scale + centre - origin
        fun boxRect(b: PageBox) = toScreen(Offset(b.x0 / 1000f * fw, b.y0 / 1000f * fh)) to toScreen(Offset(b.x1 / 1000f * fw, b.y1 / 1000f * fh))

        // Zoom in on the selection whenever it changes, so the line is readable without pinching.
        val selBox = boxes.firstOrNull { it.first == selected }?.second
        LaunchedEffect(selected, page, img) {
            if (selBox != null) {
                // At least the page's full width across the view; closer for short lines, up to 2.5 times that.
                val fitWidth = cw / fw
                val s = (cw * 0.92f / (fw * (selBox.x1 - selBox.x0).coerceAtLeast(100f) / 1000f)).coerceIn(fitWidth, 2.5f * fitWidth)
                val q = Offset((selBox.x0 + selBox.x1) / 2000f * fw, (selBox.y0 + selBox.y1) / 2000f * fh)
                scale = s
                pan = clampPan(-((origin + q - centre) * s), s)
            }
        }

        val highlight = MaterialTheme.colorScheme.primary
        val pageDescription = stringResource(Res.string.source_page_description, page)
        Canvas(
            Modifier.fillMaxSize()
                .semantics { contentDescription = pageDescription }
                .pointerInput(img, boxes) {
                    detectTapGestures(
                        onDoubleTap = { at ->
                            if (scale > 1.05f) { scale = 1f; pan = Offset.Zero } else {
                                val s = 2.5f
                                val q = toPage(at)
                                scale = s; pan = clampPan(-((origin + q - centre) * s), s)
                            }
                        },
                        onTap = { at ->
                            val q = toPage(at)
                            val x = q.x / fw * 1000f; val y = q.y / fh * 1000f
                            boxes.filter { (_, b) -> x in b.x0..b.x1 && y in (b.y0 - 4)..(b.y1 + 4) }
                                .minByOrNull { (_, b) -> (b.x1 - b.x0) * (b.y1 - b.y0) }
                                ?.let { onTap(it.first) }
                        },
                    )
                }
                .pointerInput(img) {
                    detectTransformGestures { c, p, zoom, _ ->
                        val s = (scale * zoom).coerceIn(1f, 6f)
                        // Keep the point under the fingers still while zooming.
                        val q = toPage(c)
                        val newPan = c - centre - (origin + q - centre) * s + p
                        scale = s; pan = clampPan(newPan, s)
                    }
                },
        ) {
            val tl = toScreen(Offset.Zero); val br = toScreen(Offset(fw, fh))
            drawImage(
                img, srcOffset = IntOffset.Zero, srcSize = IntSize(img.width, img.height),
                dstOffset = IntOffset(tl.x.toInt(), tl.y.toInt()),
                dstSize = IntSize((br.x - tl.x).toInt(), (br.y - tl.y).toInt()),
            )
            for ((id, b) in boxes) if (id == selected) {
                val (a, z) = boxRect(b)
                val padPx = 3.dp.toPx()
                val topLeft = Offset(a.x - padPx, a.y - padPx)
                val size = Size(z.x - a.x + 2 * padPx, z.y - a.y + 2 * padPx)
                drawRect(highlight.copy(alpha = 0.16f), topLeft, size)
                drawRect(highlight, topLeft, size, style = Stroke(2.dp.toPx()))
            }
        }
    }
}

@Composable
private fun PageItems(
    doc: ScriptDocument,
    items: List<Item>,
    selected: ItemId?,
    selectedItem: Item?,
    page: String,
    onSelect: (ItemId) -> Unit,
    onPage: (String) -> Unit,
    onOpenInReader: (ItemId) -> Unit,
    modifier: Modifier,
) {
    val listState = rememberLazyListState()
    LaunchedEffect(selected, page) {
        val i = items.indexOfFirst { it.id == selected }
        if (i >= 0) listState.animateScrollToItem(maxOf(0, i - 1))
    }
    Column(modifier) {
        if (selectedItem != null) {
            // A speech can run across pages; chips jump between them.
            val pages = selectedItem.import.source.map { it.page }.distinct()
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (pages.size > 1) for (p in pages) {
                    TextButton(onClick = { onPage(p) }, enabled = p != page) { Text(stringResource(Res.string.source_page_chip, p)) }
                }
                Box(Modifier.weight(1f))
                TextButton(onClick = { onOpenInReader(selectedItem.id) }) { Text(stringResource(Res.string.source_open_in_reader)) }
            }
        }
        if (items.isEmpty()) {
            Text(stringResource(Res.string.source_nothing_here), Modifier.padding(24.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
            return@Column
        }
        LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
            items(items, key = { it.id.value }) { item ->
                val isSel = item.id == selected
                Column(
                    Modifier.fillMaxWidth()
                        .background(if (isSel) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
                        .clickable { onSelect(item.id) }
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                ) {
                    val text = Editor.textOf(item)
                    when (item) {
                        is Item.Line -> {
                            val names = item.speaker.members.mapNotNull { doc.character(it)?.name }.joinToString(", ").ifEmpty { item.speaker.printed }
                            Text(names, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                            Text(text, style = MaterialTheme.typography.bodyMedium)
                        }
                        is Item.Direction -> Text(text, style = MaterialTheme.typography.bodyMedium, fontStyle = FontStyle.Italic,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        is Item.Heading -> Text(text, style = MaterialTheme.typography.titleSmall)
                        else -> Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        }
    }
}
