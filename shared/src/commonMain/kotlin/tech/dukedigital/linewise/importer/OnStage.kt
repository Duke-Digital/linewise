package tech.dukedigital.linewise.importer

import tech.dukedigital.linewise.model.CharacterId

/**
 * The on-stage tracker: a running best guess at who is present, for resolving "ALL",
 * "EVERYONE" and counted cues. Characters come on when they speak or when a direction brings them on, go
 * off when a direction sends them off, and everyone leaves at a scene change.
 */
class OnStage {
    private val present = LinkedHashSet<CharacterId>()

    /** Who is on stage now, in the order they came on. */
    val now: Set<CharacterId> get() = present.toSet()

    /** A new scene or act: the stage starts empty. */
    fun clear() = present.clear()

    /** Speaking puts a character on stage. */
    fun spoke(members: Collection<CharacterId>) { present += members }

    /**
     * A direction moves the characters it names: "MARTHA enters", "BOB and PHIL exit", "JUDY leaves as BETTY
     * comes in". Each clause is read on its own, so one direction can send some off and bring others on.
     * @param mentions the characters each clause names
     */
    fun direction(text: String, mentions: (String) -> Set<CharacterId>) {
        for (clause in CLAUSE.split(text)) {
            val named = mentions(clause)
            when {
                EVERYONE_OFF.containsMatchIn(clause) && named.isEmpty() -> present.clear()
                EXIT.containsMatchIn(clause) -> present -= named
                ENTER.containsMatchIn(clause) -> present += named
            }
        }
    }

    companion object {
        /** Sentences, and "as" / "while" joining an exit to an entrance. */
        private val CLAUSE = Regex("""[.;!?]|\s+(?:as|while|and then)\s+""", RegexOption.IGNORE_CASE)

        private val ENTER = Regex(
            """\b(enters?|entering|entrance|crosses in|cross in|joins?|joining|arrives?|arriving|comes? (?:in|on|back)|""" +
                """appears?|appearing|runs? (?:in|on)|rush(?:es)? (?:in|on)|hurr(?:y|ies) (?:in|on)|walks? (?:in|on)|""" +
                """steps? (?:in|on)|bursts? in|returns?|re-?enters?)\b""",
            RegexOption.IGNORE_CASE,
        )

        private val EXIT = Regex(
            """\b(exits?|exiting|exeunt|leaves?|leaving|goes (?:off|out)|go (?:off|out)|departs?|""" +
                """(?:runs?|storms?|hurr(?:y|ies)|walks?|rush(?:es)?|stomps?|marches|march|dances?) (?:off|out|away)|""" +
                """disappears?)\b""",
            RegexOption.IGNORE_CASE,
        )

        private val EVERYONE_OFF = Regex("""\b(all|everyone|everybody|they|the others) (exit|leave|go off|disperse)""", RegexOption.IGNORE_CASE)
    }
}
