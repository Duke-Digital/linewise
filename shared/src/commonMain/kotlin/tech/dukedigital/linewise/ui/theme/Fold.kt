package tech.dukedigital.linewise.ui.theme

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.collapse
import androidx.compose.ui.semantics.expand
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import tech.dukedigital.linewise.resources.Res
import tech.dukedigital.linewise.resources.ic_expand_less
import tech.dukedigital.linewise.resources.ic_expand_more
import tech.dukedigital.linewise.resources.section_collapsed
import tech.dukedigital.linewise.resources.section_expanded

/**
 * Which folding sections of the settings sheets are open. The app provides the saved set,
 * where every section starts folded; without one (tests, previews) each section starts open, so screenshot and
 * accessibility tests see every control.
 */
class SectionFolds(private val open: Set<String>, private val onSet: (String, Boolean) -> Unit) {
    fun isOpen(key: String): Boolean = key in open
    fun set(key: String, open: Boolean) = onSet(key, open)
}

val LocalSectionFolds = staticCompositionLocalOf<SectionFolds?> { null }

/**
 * A section of a settings sheet that folds away under its heading. [key] names it in the saved set. The heading stays
 * an accessibility heading, says whether it is expanded or collapsed, and offers expand and collapse actions.
 */
@Composable
fun FoldSection(key: String, title: String, spacing: Dp = 12.dp, content: @Composable ColumnScope.() -> Unit) {
    val folds = LocalSectionFolds.current
    var localOpen by rememberSaveable(key) { mutableStateOf(true) }
    val open = folds?.isOpen(key) ?: localOpen
    val toggle = { v: Boolean -> if (folds != null) folds.set(key, v) else localOpen = v }
    val state = stringResource(if (open) Res.string.section_expanded else Res.string.section_collapsed)
    Column {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp)
                .clickable(role = Role.Button) { toggle(!open) }
                .semantics(mergeDescendants = true) {
                    heading()
                    stateDescription = state
                    if (open) collapse { toggle(false); true } else expand { toggle(true); true }
                },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // A size above the labels inside it (titleSmall, primary), so the section reads as the outer level.
            Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            Icon(painterResource(if (open) Res.drawable.ic_expand_less else Res.drawable.ic_expand_more), contentDescription = null)
        }
        val reduce = tech.dukedigital.linewise.ui.LocalReduceMotion.current
        AnimatedVisibility(
            open,
            enter = if (reduce) fadeIn(androidx.compose.animation.core.snap()) else expandVertically() + fadeIn(),
            exit = if (reduce) fadeOut(androidx.compose.animation.core.snap()) else shrinkVertically() + fadeOut(),
        ) {
            // The gap under the heading folds away with the content, so a folded section takes only its heading.
            Column(Modifier.padding(top = spacing), verticalArrangement = Arrangement.spacedBy(spacing), content = content)
        }
    }
}
