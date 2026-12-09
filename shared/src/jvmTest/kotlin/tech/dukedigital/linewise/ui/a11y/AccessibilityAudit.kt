package tech.dukedigital.linewise.ui.a11y

import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsNodeInteractionsProvider
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.isToggleable

/**
 * What a screen reader user meets on a screen. Every control a finger can use must have a
 * name (text, content description or state) and a touch area of at least 48 dp each way.
 */
object AccessibilityAudit {
    const val MIN_TOUCH_DP = 48f

    data class Problem(val screen: String, val what: String, val node: String) {
        override fun toString() = "$screen: $what — $node"
    }

    fun check(screen: String, nodes: SemanticsNodeInteractionsProvider, density: Float): List<Problem> {
        val out = mutableListOf<Problem>()
        val controls = topmost(nodes, nodes.onAllNodes(hasClickAction().or(isToggleable())).fetchSemanticsNodes())
        for (n in controls) {
            val name = label(n)
            val desc = describe(n)
            if (name.isBlank()) out += Problem(screen, "no name", desc)
            // A checkbox or switch row made with clickable(role = …) and a Checkbox(onCheckedChange = null) inside is
            // read as "checkbox" with no state: the row itself must carry the state (toggleable, not clickable).
            val role = n.config.getOrNull(SemanticsProperties.Role)
            if ((role == androidx.compose.ui.semantics.Role.Checkbox || role == androidx.compose.ui.semantics.Role.Switch) &&
                n.config.getOrNull(SemanticsProperties.ToggleableState) == null && n.config.getOrNull(SemanticsProperties.Selected) == null
            ) out += Problem(screen, "checkbox or switch with no on/off state", desc)
            val r = n.touchBoundsInRoot
            val w = r.width / density; val h = r.height / density
            // A control cut off at the screen's edge (scrolled partly out of view) is measured where it shows.
            if (r.width > 0 && r.height > 0 && (w < MIN_TOUCH_DP - 0.5f || h < MIN_TOUCH_DP - 0.5f)) {
                out += Problem(screen, "touch area ${w.toInt()}×${h.toInt()} dp", desc)
            }
        }
        return out
    }

    fun headings(nodes: SemanticsNodeInteractionsProvider): List<String> =
        topmost(nodes, nodes.onAllNodes(androidx.compose.ui.test.SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
            .fetchSemanticsNodes()).map { label(it) }

    /**
     * Only the nodes in the topmost window: with a sheet or dialog open, a screen reader reaches nothing behind it, so
     * the screen underneath must not lend the sheet its heading.
     */
    private fun topmost(nodes: SemanticsNodeInteractionsProvider, found: List<SemanticsNode>): List<SemanticsNode> {
        val top = nodes.onAllNodes(isRoot()).fetchSemanticsNodes().lastOrNull() ?: return found
        return found.filter { n -> generateSequence(n) { it.parent }.last().id == top.id }
    }

    private fun label(n: SemanticsNode): String {
        val c = n.config
        return listOfNotNull(
            c.getOrNull(SemanticsProperties.ContentDescription)?.joinToString(" "),
            c.getOrNull(SemanticsProperties.Text)?.joinToString(" ") { it.text },
            c.getOrNull(SemanticsProperties.EditableText)?.text,
            c.getOrNull(SemanticsProperties.StateDescription),
        ).joinToString(" ").trim()
    }

    private fun describe(n: SemanticsNode): String {
        val role = n.config.getOrNull(SemanticsProperties.Role)?.toString() ?: "?"
        val b = n.boundsInRoot
        return "role=$role at (${b.left.toInt()},${b.top.toInt()}) \"${label(n).take(40)}\" testTag=${n.config.getOrNull(SemanticsProperties.TestTag)}"
    }
}
