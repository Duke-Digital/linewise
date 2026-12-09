package tech.dukedigital.linewise.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import tech.dukedigital.linewise.edit.ScriptDocument
import tech.dukedigital.linewise.model.Character
import tech.dukedigital.linewise.model.CharacterId

/** How a highlighted character's lines look: the card colour, the text on it, and the bar down its edge. */
data class Highlight(val container: Color, val content: Color, val bar: Color)

/** How one character is drawn in the current theme. */
data class CharacterLook(val character: Character, val text: Color, val highlight: Highlight?)

/**
 * Every character's look, by ID. A character's own colour is used when they have one. A character the user
 * plays keeps the theme's accent colour until they pick one, so the default looks as it always has.
 */
@Composable
fun rememberLooks(doc: ScriptDocument?, dark: Boolean): Map<CharacterId, CharacterLook> {
    val scheme = MaterialTheme.colorScheme
    val plain = LocalHighContrast.current
    val accent = if (plain) Highlight(scheme.surface, scheme.onSurface, scheme.primary) else Highlight(scheme.primaryContainer, scheme.onPrimaryContainer, scheme.primary)
    return remember(doc?.characters, dark, scheme, plain) {
        doc?.characters.orEmpty().mapIndexed { i, p ->
            val c = p.character
            // The user's own role without a colour of its own takes the accent, everywhere it appears.
            val ownDefault = c.isMine && c.color == null
            val text = if (ownDefault) scheme.primary else CharacterColors.text(c.color, i, dark)
            val highlight = when {
                !c.highlighted -> null
                ownDefault -> accent
                // High contrast: the card stays plain; the character's colour is the stripe down its edge.
                plain -> Highlight(scheme.surface, scheme.onSurface, text)
                else -> CharacterColors.container(c.color, i, dark).let { (bg, fg) -> Highlight(bg, fg, text) }
            }
            c.id to CharacterLook(c, text, highlight)
        }.toMap()
    }
}

/**
 * A stage direction with highlighted characters' names in bold and their colour (let the user spot
 * their blocking). Names printed in capitals always match. A name in ordinary case ("John") matches only
 * when the importer found that character in the direction, so a character called WILL does not light up
 * every "will".
 */
fun markNames(text: String, mentions: Set<CharacterId>, looks: Collection<CharacterLook>): AnnotatedString {
    data class Hit(val range: IntRange, val color: Color)
    val hits = mutableListOf<Hit>()
    for (look in looks) {
        val h = look.highlight ?: continue
        val c = look.character
        // The bar colour: the accent for the user's own default, the character's colour otherwise.
        val color = h.bar
        for (name in (c.aliases + c.name).filter { it.isNotBlank() }) {
            val forms = buildSet {
                add(name.uppercase())
                if (c.id in mentions) add(name.lowercase().split(' ').joinToString(" ") { w -> w.replaceFirstChar { it.uppercaseChar() } })
            }
            for (form in forms) {
                Regex("(?<![\\p{L}\\p{N}])" + Regex.escape(form) + "(?![\\p{L}\\p{N}])").findAll(text).forEach { hits += Hit(it.range, color) }
            }
        }
    }
    if (hits.isEmpty()) return AnnotatedString(text)
    // Longest first, so "MRS. PAROO" wins over "PAROO"; overlapping shorter hits are dropped.
    val kept = mutableListOf<Hit>()
    for (hit in hits.sortedByDescending { it.range.last - it.range.first }) {
        if (kept.none { it.range.first <= hit.range.last && hit.range.first <= it.range.last }) kept += hit
    }
    return buildAnnotatedString {
        append(text)
        for (k in kept) addStyle(SpanStyle(color = k.color, fontWeight = FontWeight.Bold), k.range.first, k.range.last + 1)
    }
}
