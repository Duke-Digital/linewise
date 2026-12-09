package tech.dukedigital.linewise.ui.help

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.ExperimentalResourceApi
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import tech.dukedigital.linewise.resources.*

/** Reads a bundled help file; null when it is missing (a build without the site's docs). */
@OptIn(ExperimentalResourceApi::class)
suspend fun loadHelpDoc(id: String): HelpDoc? =
    runCatching { HelpDoc.parse(id, Res.readBytes(HelpDocs.path(id)).decodeToString()) }.getOrNull()

/**
 * Help (2026-12-05): with no [doc], the list of guides and the FAQ; with one, that guide, opened at [anchor] (a heading's
 * slug) when given. Links between guides stay in the app; links to the rest of the website open the browser.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HelpScreen(doc: String?, anchor: String?, onBack: () -> Unit, onOpen: (String, String?) -> Unit, onOpenAbout: () -> Unit, onReplayIntro: (() -> Unit)? = null) {
    val uri = LocalUriHandler.current
    val follow: (String) -> Unit = { target -> followHelpLink(target, onOpen, onOpenAbout) { runCatching { uri.openUri(it) } } }
    if (doc == null) return HelpTopics(onBack, onOpen, onReplayIntro) { runCatching { uri.openUri(HelpDocs.WEBSITE + "/contact") } }
    val loaded by produceState<HelpDoc?>(null, doc) { value = loadHelpDoc(doc) }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(loaded?.title ?: stringResource(Res.string.help_title), Modifier.semantics { heading() }, maxLines = 1) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(painterResource(Res.drawable.ic_arrow_back), stringResource(Res.string.action_back)) } },
            )
        },
    ) { padding ->
        val d = loaded ?: return@Scaffold
        HelpDocContent(d, anchor, padding, follow)
    }
}

/** Where a link in a guide goes: another guide or the FAQ in the app, About for the licences, else the website. */
internal fun followHelpLink(target: String, onOpen: (String, String?) -> Unit, onOpenAbout: () -> Unit, openWeb: (String) -> Unit) {
    val path = target.substringBefore('#')
    val anchor = target.substringAfter('#', "").ifEmpty { null }
    when {
        path.startsWith("/docs/") && path.removePrefix("/docs/") in HelpDocs.IDS -> onOpen(path.removePrefix("/docs/"), anchor)
        path == "/faq" -> onOpen(HelpDocs.FAQ, anchor)
        path == "/licences" -> onOpenAbout()
        path.startsWith("/") -> openWeb(HelpDocs.WEBSITE + target)
        else -> openWeb(target)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun HelpTopics(onBack: () -> Unit, onOpen: (String, String?) -> Unit, onReplayIntro: (() -> Unit)?, onWebsite: () -> Unit) {
    val docs by produceState(emptyList<HelpDoc>()) { value = HelpDocs.IDS.mapNotNull { loadHelpDoc(it) }.sortedBy { it.order } }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(Res.string.help_title), Modifier.semantics { heading() }) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(painterResource(Res.drawable.ic_arrow_back), stringResource(Res.string.action_back)) } },
            )
        },
    ) { padding ->
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            LazyColumn(Modifier.widthIn(max = 720.dp).fillMaxWidth(), contentPadding = PaddingValues(top = padding.calculateTopPadding(), bottom = padding.calculateBottomPadding() + 24.dp)) {
                item { TopicRow(stringResource(Res.string.help_faq), stringResource(Res.string.help_faq_detail)) { onOpen(HelpDocs.FAQ, null) } }
                item { SectionLabel(stringResource(Res.string.help_topics)) }
                itemsIndexed(docs, key = { _, d -> d.id }) { _, d -> TopicRow(d.title, d.description) { onOpen(d.id, null) } }
                item { SectionLabel(stringResource(Res.string.help_more)) }
                if (onReplayIntro != null) item { TopicRow(stringResource(Res.string.help_replay_intro), stringResource(Res.string.help_replay_intro_detail), onReplayIntro) }
                item {
                    Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(stringResource(Res.string.help_website), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        TextButton(onClick = onWebsite) { Text(stringResource(Res.string.help_open_website)) }
                    }
                }
            }
        }
    }
}

@Composable
private fun SectionLabel(text: String) = Text(
    text, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary,
    modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 20.dp, bottom = 4.dp).semantics { heading() },
)

@Composable
private fun TopicRow(title: String, detail: String, onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 16.dp, vertical = 10.dp)) {
        Text(title, style = MaterialTheme.typography.bodyLarge)
        if (detail.isNotEmpty()) Text(detail, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** One guide: its description, then its blocks; scrolled to [anchor]'s heading when given. */
@Composable
internal fun HelpDocContent(d: HelpDoc, anchor: String?, padding: PaddingValues, follow: (String) -> Unit) {
    val list = rememberLazyListState()
    LaunchedEffect(d, anchor) {
        val at = d.blocks.indexOfFirst { it is HelpDoc.Heading && it.anchor == anchor }
        if (anchor != null && at >= 0) list.requestScrollToItem(at + 1)
    }
    val links = TextLinkStyles(SpanStyle(color = MaterialTheme.colorScheme.primary, textDecoration = TextDecoration.Underline))
    fun styled(text: String): AnnotatedString = buildAnnotatedString {
        for (r in HelpDoc.inline(text)) {
            val style = SpanStyle(
                fontWeight = if (r.bold) FontWeight.SemiBold else null,
                fontStyle = if (r.italic) FontStyle.Italic else null,
                fontFamily = if (r.code) FontFamily.Monospace else null,
            )
            if (r.link != null) withLink(LinkAnnotation.Clickable(r.link, links) { follow(r.link) }) { withStyle(style) { append(r.text) } }
            else withStyle(style) { append(r.text) }
        }
    }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        LazyColumn(
            Modifier.widthIn(max = 720.dp).fillMaxWidth(), state = list,
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = padding.calculateTopPadding() + 4.dp, bottom = padding.calculateBottomPadding() + 32.dp),
        ) {
            item(key = "description") {
                if (d.description.isNotEmpty()) Text(d.description, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            itemsIndexed(d.blocks) { _, b ->
                when (b) {
                    is HelpDoc.Heading -> Text(
                        HelpDoc.plain(b.text),
                        style = if (b.level <= 2) MaterialTheme.typography.titleLarge else MaterialTheme.typography.titleMedium,
                        modifier = Modifier.padding(top = if (b.level <= 2) 24.dp else 16.dp, bottom = 4.dp).semantics { heading() },
                    )
                    is HelpDoc.Paragraph -> Text(styled(b.text), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(vertical = 6.dp))
                    is HelpDoc.Bullets -> Column(Modifier.padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        for (item in b.items) Row {
                            Text("•", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.width(20.dp))
                            Text(styled(item), style = MaterialTheme.typography.bodyLarge)
                        }
                    }
                    is HelpDoc.Quote -> Row(Modifier.padding(vertical = 8.dp).height(IntrinsicSize.Min)) {
                        Box(Modifier.width(4.dp).fillMaxHeight().background(MaterialTheme.colorScheme.primary))
                        Text(styled(b.text), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(start = 12.dp))
                    }
                    is HelpDoc.Table -> Column(Modifier.padding(vertical = 8.dp)) {
                        Row { for (c in b.header) Text(styled(c), style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f).padding(vertical = 6.dp)) }
                        HorizontalDivider()
                        for (row in b.rows) {
                            Row { for (c in row) Text(styled(c), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f).padding(vertical = 6.dp)) }
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        }
                    }
                }
            }
        }
    }
}

/** Opens Help at a guide and heading; provided by the app, null in tests and previews (no "?" buttons then). */
val LocalOpenHelp = androidx.compose.runtime.staticCompositionLocalOf<((String, String?) -> Unit)?> { null }

/** A "?" that opens the guide [doc] at the heading [anchor]: for a screen or sheet whose controls need explaining. */
@Composable
fun HelpButton(doc: String, anchor: String? = null, before: () -> Unit = {}) {
    val open = LocalOpenHelp.current ?: return
    IconButton(onClick = { before(); open(doc, anchor) }) { Icon(painterResource(Res.drawable.ic_help), stringResource(Res.string.action_help)) }
}
