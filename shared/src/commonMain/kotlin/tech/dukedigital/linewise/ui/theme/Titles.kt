package tech.dukedigital.linewise.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics

/**
 * A bottom sheet's title. It is a heading, so TalkBack names it as one and heading navigation lands on it first
 * (with a sheet open, a screen reader reaches nothing behind it).
 */
@Composable
fun SheetTitle(text: String, modifier: Modifier = Modifier) =
    Text(text, style = MaterialTheme.typography.titleLarge, modifier = modifier.semantics { heading() })

/** A dialog's title, a heading for the same reason as [SheetTitle]; the dialog gives it its style. */
@Composable
fun DialogTitle(text: String) = Text(text, Modifier.semantics { heading() })

/** A label over a group of settings or rows in a sheet or screen: a heading, so TalkBack can move from group to group. */
@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier) =
    Text(text, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary, modifier = modifier.semantics { heading() })
