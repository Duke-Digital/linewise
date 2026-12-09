package tech.dukedigital.linewise.importer

/**
 * Screenplay conventions, for any source: typed text, Fountain or a screenplay PDF. A
 * screenplay is told by its scene headings ("INT. KITCHEN - DAY"). In one, cues stand on their own line and may
 * carry extensions in capitals ("ANDY (AS WOODY)", "JOR-EL (V.O.)"); scene headings are scenes; transitions
 * ("CUT TO:") are directions; and action is plain text at the page's margin, left of the dialogue.
 */
object Screenplay {
    /** "INT. ", "EXT.", "INT./EXT.", "I/E", "EST.", optionally after a scene number ("12 INT. …", "12. EXT …"). */
    private val SLUG = Regex("""^(?:\d+[A-Z]?\.?\s+)?(?:INT\.?\s*/\s*EXT|EXT\.?\s*/\s*INT|INT|EXT|EST|I/E)[.\s/]""")

    private val TRANSITION = Regex("""^[A-Z][A-Z .'’\-]*(?:TO:|TO\.)$|^(?:FADE (?:IN|OUT|TO BLACK)|CUT TO BLACK|SMASH CUT|MATCH CUT|JUMP CUT|DISSOLVE|INTERCUT|BACK TO SCENE|END CREDITS|THE END)\b[A-Z .:\-]*$""")

    /** Extensions after a cue's name, in capitals: "(V.O.)", "(O.S.)", "(CONT'D)", "(AS WOODY)", "(ON TV)". */
    private val EXTENSION = Regex("""\s*\((?:[A-Z0-9][A-Z0-9 .,'’#&/\-]*)\)\s*$""")

    fun isSceneHeading(t: String): Boolean = SLUG.containsMatchIn(t.trim())

    fun isTransition(t: String): Boolean = TRANSITION.matches(t.trim())

    /** The label without its extensions: "ANDY (AS WOODY) (CONT'D)" is "ANDY". */
    fun withoutExtensions(label: String): String {
        var t = label.trim()
        while (true) {
            val stripped = EXTENSION.replace(t, "").trimEnd()
            if (stripped == t || stripped.isEmpty()) return t
            t = stripped
        }
    }

    /** A document is a screenplay when at least three paragraphs open with a scene heading. */
    fun detect(paragraphs: List<Paragraph>): Boolean = paragraphs.count { isSceneHeading(it.lines.first().text) } >= 3
}
