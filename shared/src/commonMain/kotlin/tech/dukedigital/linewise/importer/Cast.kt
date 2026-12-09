package tech.dukedigital.linewise.importer

import tech.dukedigital.linewise.model.CharacterStatus

/** One row of a printed cast table: "DAN – 60-ish professor of anthropology". */
data class CastTableEntry(val name: String, val description: String?)

/** A character as discovered during import, before IDs are assigned. */
data class DiscoveredCharacter(
    /** Display name: the most common printed cue form, so it matches what the user sees in the script. */
    val name: String,
    val aliases: Set<String>,
    val description: String?,
    val status: CharacterStatus,
    val cueCount: Int,
)

/** How a printed cue name was matched to a character. */
enum class MatchKind { EXACT, ALIAS, FUZZY }

object Cast {
    private val ENTRY = Regex("""^([A-Z][A-Z0-9 .'’#&\-]*?[A-Z0-9#.])\s*(?:[–—:,]|-{1,2}|\.{2,}(?:\s*\.)*)\s*(.*)$""")

    /** Parses cast-table paragraphs. Returns null when fewer than two rows look like entries. */
    fun parseTable(paragraphs: List<String>): List<CastTableEntry>? {
        val out = paragraphs.mapNotNull { p ->
            val t = p.trim()
            val m = ENTRY.matchEntire(t)
            when {
                m != null && Cues.isCapsName(m.groupValues[1]) ->
                    CastTableEntry(Cues.normaliseName(m.groupValues[1]), m.groupValues[2].trim().ifEmpty { null })
                Cues.isCapsName(t) -> CastTableEntry(Cues.normaliseName(t), null)
                else -> null
            }
        }
        return out.takeIf { it.size >= 2 }
    }

    /**
     * Groups a cast list defines: an entry that ends in a colon, with nothing after it ("THE QUARTET:"), over the
     * names indented under it. [lines] are the list's lines with their left edges.
     */
    fun tableGroups(lines: List<Pair<String, Float>>): List<Pair<String, List<String>>> = lines.mapIndexedNotNull { i, (t, x) ->
        val name = t.trim().takeIf { it.endsWith(":") }?.dropLast(1)?.trim()?.takeIf { Cues.isCapsName(it) } ?: return@mapIndexedNotNull null
        val members = lines.drop(i + 1).takeWhile { (_, mx) -> mx > x + 15f }.map { it.first.trim() }.filter { Cues.isCapsName(it) }
        if (members.size >= 2) name to members else null
    }

    /**
     * Builds the cast from the table and the cue names counted in the script body.
     * Cue names matching a table entry exactly, by a unique token ("JOHN" → "JOHN OLDMAN"), by a numbered
     * role ("MAN 1" → "MOVING MAN #1") or by close spelling become aliases of it. Unmatched names seen at
     * least twice are confirmed; seen once, provisional.
     */
    /**
     * @param ocr the cues were read by OCR, so a frequent misreading ("EROG" ten times for "FROG") is expected:
     *   a much rarer spelling that is one OCR slip from a common name folds into it, not only names seen once or twice.
     */
    fun discover(table: List<CastTableEntry>, cueCounts: Map<String, Int>, ocr: Boolean = false): CastIndex {
        val rawSingles = HashMap(cueCounts.filterKeys { !Cues.isCollective(it) && Cues.splitList(it) == null })
        // An ensemble role may only ever sing with others ("BOB & ENSEMBLE"), and "ALL THE PASSENGERS" is the
        // PASSENGERS: both count towards that role, so the cue resolves to it rather than to a near spelling.
        for ((cue, n) in cueCounts) {
            val parts = Cues.allThe(cue)?.let(::listOf) ?: Cues.splitList(cue)?.filter(Cues::isEnsemble) ?: continue
            for (part in parts) if (!Cues.isCollective(part)) rawSingles[part] = (rawSingles[part] ?: 0) + n
        }
        // OCR glues and garbles role numbers ("MOLE1", "LADY BIRD I"); count them under the tidy form.
        val tableNames0 = table.map { it.name }
        val tidy = rawSingles.keys.associateWith { if (ocr) ocrNormal(it) else it }
        val tidyCounts = rawSingles.entries.groupBy({ tidy.getValue(it.key) }, { it.value }).mapValues { it.value.sum() }
        // Letter-spaced names fold into the same name printed properly.
        val normalOf = tidy.mapValues { (_, n) -> unspaced(n, tidyCounts, tableNames0) ?: n }
        val singles = rawSingles.entries.groupBy({ normalOf.getValue(it.key) }, { it.value }).mapValues { it.value.sum() }
        val tableNames = table.map { it.name }
        val mapped = HashMap<String, String>() // cue name -> table name
        val kinds = HashMap<String, MatchKind>()
        // Only spaces differ: as sure as a printed alias, nothing to review.
        for ((raw, n) in normalOf) if (n != tidy.getValue(raw)) kinds[raw] = MatchKind.ALIAS
        for (cue in singles.keys) {
            val hit = matchTo(cue, tableNames) ?: continue
            mapped[cue] = hit.first
            kinds[cue] = hit.second
        }
        // A misreading of a cast-list name ("ROG" for FROG) folds into it when that name is far more common.
        if (ocr) for (cue in singles.keys.filter { it !in mapped }) {
            val n = singles.getValue(cue)
            val hit = tableNames.map { t -> t to mapped.filterValues { it == t }.keys.sumOf { singles.getValue(it) } }
                .filter { (t, count) -> count >= n * OCR_FOLD_RATIO && sameNumbers(cue, t) && mapped.filterValues { it == t }.keys.any { f -> ocrSlip(cue, f) } }
                .maxByOrNull { it.second }?.first ?: continue
            mapped[cue] = hit
            kinds[cue] = MatchKind.FUZZY
        }
        val chars = mutableListOf<DiscoveredCharacter>()
        for (e in table) {
            val forms = mapped.filterValues { it == e.name }.keys
            val count = forms.sumOf { singles.getValue(it) }
            val display = forms.maxByOrNull { singles.getValue(it) } ?: e.name
            chars += DiscoveredCharacter(display, (forms + e.name) - display, e.description, CharacterStatus.CONFIRMED, count)
        }
        // Unmatched cue names: merge ones that are clearly the same name, then decide status by count.
        val rest = singles.keys.filter { it !in mapped }.sortedByDescending { singles.getValue(it) }
        val restMapped = HashMap<String, String>()
        // The same person with and without a title ("SIR DANVERS", "DANVERS") is one character however often each
        // is printed: the rarer form folds into the commoner, when no other name shares the untitled form.
        for (cue in rest) {
            val bare = untitled(cue)
            if (bare.isEmpty()) continue
            val same = rest.filter { it != cue && untitled(it) == bare && !genderConflict(cue, it) }
            val target = same.singleOrNull()?.takeIf { singles.getValue(it) > singles.getValue(cue) || (singles.getValue(it) == singles.getValue(cue) && it.length < cue.length) }
            // Only a name: "LADY BIRDS" is not a title on BIRDS when BIRD is in other names (MAN BIRD, THREE BIRDS).
            val bareWords = words(bare).map { it.removeSuffix("S") }.toSet()
            val sharing = rest.count { n -> words(n).any { it.removeSuffix("S") in bareWords } }
            if (target != null && sharing == 2) { restMapped[cue] = target; kinds[cue] = MatchKind.ALIAS }
        }
        for (cue in rest) {
            if (cue in restMapped) continue
            // Only rare spellings fold into a common one: two names that are both frequent are two characters.
            val n = singles.getValue(cue)
            // "CHORUS" is the chorus, not a misprint of "2ND CHORUS BOY".
            // A zero for an O ("NEWSB0Y") is the lettered name however often OCR made the slip.
            val lettered = if (ocr && '0' in cue) cue.replace(Regex("(?<=[A-Z])0(?=[A-Z])"), "O").takeIf { it != cue && it in rest } else null
            val target = if (lettered != null) lettered else if (cue in Cues.GROUP_WORDS) null else if (n <= 2) {
                // "ASST SEAMSTRESS" is ASSISTANT SEAMSTRESS however rarely either is printed.
                rest.firstOrNull { it != cue && singles.getValue(it) >= n && abbreviates(cue, it) }
                    // A rare longer form of one common name: "BISHOP OF BASINGSTOKE" is the BISHOP, and a full name
                    // printed once or twice ("CONSTABLE LOCKE", "OLIN BRITT") is the person usually cued by the first.
                    ?: rest.filter { it != cue && singles.getValue(it) > n && longerForm(cue, it) }.singleOrNull()
                    ?: rest.filter { it != cue && singles.getValue(it) >= 2 * n && fullName(cue, it) }.singleOrNull()
                    // Only when one name fits: plain "SNORING MAN" could be MR. or MRS. SNORING MAN.
                    // In a scan a misreading can fit several names ("ROG"); the far commoner one is meant.
                    // Never across role numbers: "9TH VOICE" is not "8TH VOICE".
                    ?: rest.filter { it != cue && singles.getValue(it) > n && sameNumbers(cue, it) && (matchTo(cue, listOf(it)) != null || (ocr && ocrSlip(cue, it))) }
                        .sortedByDescending { singles.getValue(it) }
                        .let { c -> if (c.size == 1 || (ocr && c.size > 1 && singles.getValue(c[0]) >= OCR_FOLD_RATIO * singles.getValue(c[1]))) c.firstOrNull() else null }
            } else if (ocr) {
                rest.firstOrNull { it != cue && singles.getValue(it) >= n * OCR_FOLD_RATIO && ocrSlip(cue, it) }
            } else null
            // An abbreviation or a "NAME OF …" form is certain; anything else is a spelling guess for review.
            if (target != null) { restMapped[cue] = target; kinds[cue] = if (target == lettered || abbreviates(cue, target) || longerForm(cue, target) || fullName(cue, target)) MatchKind.ALIAS else MatchKind.FUZZY }
        }
        // A name folded into one that was itself folded ends up with the final one.
        for (k in restMapped.keys.toList()) {
            var t = restMapped.getValue(k); var hops = 0
            while (t in restMapped && hops++ < 10) t = restMapped.getValue(t)
            restMapped[k] = t
        }
        for (cue in rest.filter { it !in restMapped }) {
            val forms = restMapped.filterValues { it == cue }.keys + cue
            val count = forms.sumOf { singles.getValue(it) }
            chars += DiscoveredCharacter(
                cue, forms - cue, null,
                // An ensemble role ("FEMALE ENSEMBLE", "OFFSTAGE MEN") is real however rarely it sings.
                if (count >= 2 || Cues.isEnsemble(cue)) CharacterStatus.CONFIRMED else CharacterStatus.PROVISIONAL, count,
            )
        }
        // The printed forms OCR produced stay findable as aliases of the character they were tidied into.
        val withRaw = chars.map { c ->
            val forms = c.aliases + c.name
            val raw = normalOf.filter { (r, n) -> r != n && n in forms }.keys
            raw.forEach { kinds.putIfAbsent(it, kinds[normalOf.getValue(it)] ?: MatchKind.FUZZY) }
            if (raw.isEmpty()) c else c.copy(aliases = c.aliases + raw)
        }
        return CastIndex(withRaw, kinds)
    }

    /**
     * A name with spaces in the wrong places, as some text layers and OCR print letter-spaced or kerned capitals
     * ("T O P H E R", "ICE CR EAM PENG UI N", "M EDDA"): the cast-list name, or the most common cue, with the same
     * letters once spaces are dropped. Spelled out letter by letter with nothing to match, the letters are joined.
     * Null when the name is fine as it is.
     */
    internal fun unspaced(name: String, counts: Map<String, Int>, tableNames: List<String>): String? {
        val key = name.replace(" ", "")
        val same = (tableNames + counts.keys).distinct().filter { it != name && it.replace(" ", "") == key }
        val best = same.firstOrNull { it in tableNames } ?: same.maxByOrNull { counts[it] ?: 0 }
            ?.takeIf { (counts[it] ?: 0) > (counts[name] ?: 0) }
        if (best != null) return best
        val parts = name.split(' ')
        return if (parts.size >= 3 && parts.all { it.length == 1 } && name !in tableNames) key else null
    }

    /**
     * The tidy form of an OCR'd cue name: a role number glued to the name gets its space back ("MOLE1"), and a
     * final lone I, l or | is the digit 1 ("LADY BIRD I"). Roman numerals beyond I are left alone.
     */
    internal fun ocrNormal(name: String): String =
        name.replace(Regex("(?<=[A-Z])(\\d+)$"), " $1").replace(Regex("(?<= )[Il|]$"), "1")

    /** How much more common a name must be before a frequent OCR misreading folds into it. */
    private const val OCR_FOLD_RATIO = 3

    /**
     * True when [cue] could be [name] misread once by OCR: one wrong letter ("EROG"), one letter lost or added
     * ("ROG", "TURTILE"), or only spaces differ ("MOLE1"). Role numbers must still agree.
     */
    internal fun ocrSlip(cue: String, name: String): Boolean {
        val a = cue.replace(" ", ""); val b = name.replace(" ", "")
        if (a == b) return true
        if (Regex("\\d+").findAll(a).map { it.value }.toList() != Regex("\\d+").findAll(b).map { it.value }.toList()) return false
        if (minOf(a.length, b.length) < 3) return false
        return when (a.length - b.length) {
            0 -> a.zip(b).count { (x, y) -> x != y } == 1
            1 -> a.indices.any { a.removeRange(it, it + 1) == b }
            -1 -> b.indices.any { b.removeRange(it, it + 1) == a }
            else -> false
        }
    }

    /** Matches a cue name to one of [names]: exact, unique token, numbered role, then fuzzy spelling. */
    internal fun matchTo(cue: String, allNames: List<String>): Pair<String, MatchKind>? {
        if (cue in allNames) return cue to MatchKind.EXACT
        // FEMALE DANCERS is not MALE DANCER, nor plain DANCERS: never match across a gendered word.
        val names = allNames.filter { !genderConflict(cue, it) }
        val cueTokens = tokens(cue)
        // Unique-token alias: the cue's tokens are a subset of exactly one name's tokens.
        val subset = names.filter { n -> cueTokens.isNotEmpty() && tokens(n).containsAll(cueTokens) }
        if (subset.size == 1) {
            // A single shared token must be distinctive: "MAN" alone should not match "MOVING MAN #1".
            val distinctive = cueTokens.size > 1 || names.count { cueTokens.first() in tokens(it) } == 1
            if (distinctive) return subset.single() to MatchKind.ALIAS
        }
        // Initials: "M. FROG" is MOTHER FROG when no other name fits.
        val cueWords = cue.split(' ').filter { it.isNotBlank() }
        if (cueWords.any { it.trimEnd('.').length == 1 && it.first().isLetter() }) {
            val fits = names.filter { n ->
                val nw = n.split(' ').filter { it.isNotBlank() }
                nw.size == cueWords.size && nw.zip(cueWords).all { (full, c) ->
                    val t = c.trimEnd('.')
                    full == c || (t.length == 1 && full.startsWith(t))
                }
            }
            if (fits.size == 1) return fits.single() to MatchKind.ALIAS
        }
        // Numbered roles are different people: "MOLE 2" is never a misspelling of "MOLE 1".
        // Standalone numbers only: the zero in "HAR0LD" is an OCR slip, not a role number.
        // A number at the end is a role number even when glued on ("MOLE2").
        fun numbers(n: String) = Regex("(?<![A-Z])\\d+(?![A-Z])|\\d+$").findAll(n).map { it.value }.toList()
        if (cue.length >= 4) {
            // Close spelling (OCR errors), only when one name is clearly closer than any other.
            // Every word of the cue must be accounted for: "ASST SEAMSTRESS" is not a misspelling of SEAMSTRESS.
            val ranked = names.filter { numbers(it) == numbers(cue) && wordsExplained(cue, it) }.map { it to similarity(it, cue) }.sortedByDescending { it.second }
            val best = ranked.firstOrNull()
            val runnerUp = ranked.getOrNull(1)?.second ?: 0f
            if (best != null && best.second >= 0.8f && best.second - runnerUp >= 0.05f) return best.first to MatchKind.FUZZY
            // One wrong letter in a short name ("EROG" for "FROG") scores below 0.8 but is still an OCR slip.
            val oneOff = names.filter { numbers(it) == numbers(cue) && it.length == cue.length && it.zip(cue).count { (a, b) -> a != b } == 1 }
            if (oneOff.size == 1) return oneOff.single() to MatchKind.FUZZY
        }
        return null
    }

    /** Words that make two otherwise alike names different people. */
    private val GENDERED = setOf(
        "MALE", "FEMALE", "MAN", "WOMAN", "MEN", "WOMEN", "BOY", "BOYS", "GIRL", "GIRLS", "MR", "MRS", "MS", "MISS",
        "SIR", "LADY", "LORD", "KING", "QUEEN", "PRINCE", "PRINCESS", "FATHER", "MOTHER", "BROTHER", "SISTER", "SON",
        "DAUGHTER", "HUSBAND", "WIFE", "UNCLE", "AUNT", "GRANDPA", "GRANDMA", "GRANDFATHER", "GRANDMOTHER",
    )

    /** Qualifiers that make a role a different one when dropped: DANCERS are not the FEMALE DANCERS. */
    private val QUALIFIERS = setOf("MALE", "FEMALE")

    /** Titles: "SIR DANVERS" and "DANVERS" are one person. */
    private val TITLES = setOf(
        "SIR", "LADY", "LORD", "DAME", "MR", "MRS", "MS", "MISS", "DR", "DOCTOR", "GENERAL", "GEN", "COLONEL", "COL",
        "CAPTAIN", "CAPT", "MAJOR", "SERGEANT", "SGT", "LIEUTENANT", "LT", "PROFESSOR", "PROF", "REVEREND", "REV",
        "MADAME", "MADAM", "MONSIEUR", "MADEMOISELLE", "SENOR", "SENORA",
    )

    /** The name without titles, or empty when it is nothing but a title. */
    internal fun untitled(name: String): String = words(name).filter { it !in TITLES }.joinToString(" ")

    /**
     * The names contradict each other on sex: each has a gendered word the other lacks ("MALE DANCER" and "FEMALE
     * DANCERS", "CHORUS GIRL" and "CHORUS BOY", "MR. X" and "MRS. X"), or a MALE/FEMALE qualifier is dropped
     * ("DANCERS"). A title on one side only is not a contradiction ("LADY BEACONSFIELD", "BEACONSFIELD"), and an
     * initial covers the word it stands for ("M. FROG", MOTHER FROG).
     */
    internal fun genderConflict(a: String, b: String): Boolean {
        val wa = words(a); val wb = words(b)
        fun only(x: List<String>, y: List<String>) = x.filter { w ->
            w in GENDERED && w !in y && y.none { it.length == 1 && w.startsWith(it) }
        }
        val oa = only(wa, wb); val ob = only(wb, wa)
        return (oa.isNotEmpty() && ob.isNotEmpty()) || (oa + ob).any { it in QUALIFIERS }
    }

    /** [cue] is [name] with a place or office after it: "BISHOP OF BASINGSTOKE" is the BISHOP. */
    /** The same role numbers, a zero between letters being an O ("HAR0LD" has none). */
    private fun sameNumbers(a: String, b: String): Boolean {
        fun numbers(s: String) = Regex("\\d+").findAll(s.replace(Regex("(?<=[A-Z])0(?=[A-Z])"), "O")).map { it.value }.toList()
        return numbers(a) == numbers(b)
    }

    /** [cue] is [name] with a surname: one more word, no numbers, and [name] is a person, not a group or ensemble. */
    private fun fullName(cue: String, name: String): Boolean {
        val wc = cue.split(' '); val wn = name.split(' ')
        return wn.size == 1 && wc.size == 2 && wc[0] == name && cue.none { it.isDigit() } &&
            !Cues.isEnsemble(name) && name !in Cues.GROUP_WORDS && !Cues.isEnsemble(cue) && !genderConflict(cue, name)
    }

    private fun longerForm(cue: String, name: String): Boolean =
        !Cues.isEnsemble(name) && cue.startsWith("$name OF ") && name.isNotBlank()

    /** Each word of [cue] matches a word of [name]: the same, one letter off, a plural, or an abbreviation. */
    private fun wordsExplained(cue: String, name: String): Boolean {
        val wn = words(name)
        return words(cue).all { c -> wn.any { n -> wordsAlike(c, n) } }
    }

    private fun wordsAlike(c: String, n: String): Boolean =
        c == n || c.length == 1 && n.startsWith(c) || abbreviation(c, n) || abbreviation(n, c) ||
            c.removeSuffix("S") == n.removeSuffix("S") || (minOf(c.length, n.length) >= 3 && ocrSlip(c, n))

    /** "ASST" for ASSISTANT, "MGR" for MANAGER: same first letter, the rest in order, and shorter. */
    private fun abbreviation(short: String, long: String): Boolean {
        if (short.length < 2 || short.length >= long.length || short[0] != long[0]) return false
        // A word in its own right is not short for a name: "MAN" is a man, not MARIAN.
        if (short in ROLE_WORDS) return false
        var i = 1
        for (ch in long.drop(1)) if (i < short.length && ch == short[i]) i++
        return i == short.length
    }

    private val ROLE_WORDS = setOf("MAN", "MEN", "WOMAN", "WOMEN", "BOY", "BOYS", "GIRL", "GIRLS", "KID", "KIDS", "LADY", "MAID", "MAYOR", "WIFE", "SON", "MOM", "DAD")

    /** [cue] is [name] with at least one word abbreviated and nothing else changed. */
    internal fun abbreviates(cue: String, name: String): Boolean {
        val wc = words(cue); val wn = words(name)
        return wc.size == wn.size && wc.zip(wn).all { (c, n) -> c == n || abbreviation(c, n) } && wc != wn
    }

    private fun words(name: String): List<String> =
        name.replace(Regex("[#.,&]"), " ").split(' ').filter { it.isNotBlank() && it !in setOf("THE", "A", "AN", "OF", "AND") }

    private fun tokens(name: String): Set<String> =
        name.replace("#", " ").replace(".", " ").split(' ').filter { it.isNotBlank() }
            .filter { it !in setOf("THE", "A", "AN", "OF") }.toSet()
}

/** Resolves printed cue names to discovered characters. */
class CastIndex(val characters: List<DiscoveredCharacter>, private val matchKinds: Map<String, MatchKind>) {
    private val byForm: Map<String, Int> = buildMap {
        characters.forEachIndexed { i, c -> (c.aliases + c.name).forEach { put(it, i) } }
    }

    /** Index into [characters] and how it matched, or null when the name is unknown. */
    fun find(name: String): Pair<Int, MatchKind>? {
        byForm[name]?.let { return it to (matchKinds[name] ?: MatchKind.EXACT) }
        val hit = Cast.matchTo(name, byForm.keys.toList()) ?: return null
        return byForm.getValue(hit.first) to hit.second
    }

    /** Every printed form, longest first, for finding names inside directions. */
    val forms: List<Pair<String, Int>> = byForm.entries.map { it.key to it.value }.sortedByDescending { it.first.length }
}
