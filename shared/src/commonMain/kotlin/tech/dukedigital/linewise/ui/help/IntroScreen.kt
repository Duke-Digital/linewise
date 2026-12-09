package tech.dukedigital.linewise.ui.help

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import tech.dukedigital.linewise.resources.*

private data class IntroPage(val icon: DrawableResource, val title: StringResource, val body: StringResource)

private val PAGES = listOf(
    IntroPage(Res.drawable.ic_theater_comedy, Res.string.intro_1_title, Res.string.intro_1_body),
    IntroPage(Res.drawable.ic_lock, Res.string.intro_2_title, Res.string.intro_2_body),
    IntroPage(Res.drawable.ic_mic, Res.string.intro_3_title, Res.string.intro_3_body),
    IntroPage(Res.drawable.ic_record_voice_over, Res.string.intro_4_title, Res.string.intro_4_body),
)

/** The number of intro pages, for tests. */
internal val INTRO_PAGES get() = PAGES.size

/**
 * The first-run introduction (2026-12-05): four short pages to swipe through (what Linewise does, that everything stays
 * on the device, how a rehearsal works, and the natural voices), skippable at any point and replayable from Help. The
 * last page offers the voices download and ends on Import script. The microphone is still asked for at the first
 * rehearsal, where the reason is plain.
 */
@Composable
fun IntroScreen(
    onDone: () -> Unit,
    onImport: () -> Unit,
    /** Opens the Voices screen; null where there are no downloadable voices. */
    onGetVoices: (() -> Unit)?,
    startPage: Int = 0,
) {
    val pager = rememberPagerState(initialPage = startPage) { PAGES.size }
    val scope = rememberCoroutineScope()
    val last = pager.currentPage == PAGES.lastIndex
    val reduce = tech.dukedigital.linewise.ui.LocalReduceMotion.current
    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().safeDrawingPadding()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), horizontalArrangement = Arrangement.End) {
                if (!last) TextButton(onClick = onDone) { Text(stringResource(Res.string.intro_skip)) }
                else Spacer(Modifier.height(48.dp))
            }
            HorizontalPager(pager, Modifier.weight(1f).fillMaxWidth()) { i ->
                val p = PAGES[i]
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(
                        Modifier.widthIn(max = 480.dp).verticalScroll(rememberScrollState()).padding(horizontal = 32.dp, vertical = 16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(20.dp),
                    ) {
                        Box(
                            Modifier.size(112.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(painterResource(p.icon), null, Modifier.size(56.dp), tint = MaterialTheme.colorScheme.onPrimaryContainer)
                        }
                        Text(
                            stringResource(p.title), style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center,
                            modifier = Modifier.semantics { heading() },
                        )
                        Text(stringResource(p.body), style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
                        if (i == PAGES.lastIndex && onGetVoices != null) {
                            OutlinedButton(onClick = onGetVoices) { Text(stringResource(Res.string.intro_get_voices)) }
                        }
                    }
                }
            }
            // Where you are, as dots; read as "Page 2 of 4".
            val where = stringResource(Res.string.intro_page_of, pager.currentPage + 1, PAGES.size)
            Row(
                Modifier.fillMaxWidth().padding(vertical = 12.dp).clearAndSetSemantics { contentDescription = where },
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
            ) {
                repeat(PAGES.size) { k ->
                    Box(
                        Modifier.size(8.dp).clip(CircleShape)
                            .background(if (k == pager.currentPage) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant),
                    )
                }
            }
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(bottom = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (last) {
                    TextButton(onClick = onDone) { Text(stringResource(Res.string.intro_later)) }
                    Button(onClick = onImport) { Text(stringResource(Res.string.intro_import)) }
                } else {
                    Button(onClick = { scope.launch { if (reduce) pager.scrollToPage(pager.currentPage + 1) else pager.animateScrollToPage(pager.currentPage + 1) } }) { Text(stringResource(Res.string.intro_next)) }
                }
            }
        }
    }
}
