package tech.dukedigital.linewise.voices

import tech.dukedigital.linewise.model.Character
import tech.dukedigital.linewise.model.CharacterId
import tech.dukedigital.linewise.model.HeadingLevel
import tech.dukedigital.linewise.model.Item

/** A character's natural voice and the pitch it is played at before their own pitch offset. */
data class CastVoice(val voice: NaturalVoice, val pitch: Float)

@kotlinx.serialization.Serializable
enum class Gender { FEMALE, MALE }

/**
 * Automatic natural voices. Characters who talk to each other get different voices: who speaks
 * after whom, and who speaks in the same scene, decides how much two characters clash, and each character in turn takes
 * the voice that clashes least with those already given one (colouring by who appears together). Bigger parts choose
 * first. Gender is used only where the script states it ([genders]), never guessed from a first name. With more
 * characters than voices, a voice is reused a little higher or lower ([PITCHES]), kept apart from its first owner's
 * scene partners where possible.
 */
object VoiceCasting {
    /** Pitch steps for a reused voice: as made, then lower, then higher. */
    val PITCHES = listOf(1f, 0.92f, 1.08f)

    private val FEMALE_WORDS = setOf(
        "woman", "women", "girl", "girls", "lady", "ladies", "mother", "mom", "mum", "wife", "daughter", "sister", "aunt",
        "niece", "queen", "princess", "duchess", "countess", "empress", "female", "widow", "grandmother", "granddaughter",
        "grandma", "actress", "waitress", "hostess", "heroine", "maid", "nun", "bride", "girlfriend", "stepmother",
        "stepsister", "goddess", "witch", "baroness", "madam", "madame", "mrs", "miss", "ms", "mistress", "matron",
    )
    private val MALE_WORDS = setOf(
        "man", "men", "boy", "boys", "gentleman", "gentlemen", "father", "dad", "husband", "son", "brother", "uncle",
        "nephew", "king", "prince", "duke", "count", "emperor", "male", "widower", "grandfather", "grandson", "grandpa",
        "actor", "waiter", "host", "hero", "monk", "groom", "bridegroom", "boyfriend", "stepfather", "stepbrother", "god",
        "wizard", "baron", "sir", "mr", "lord", "master", "priest", "lad",
    )
    private val FEMALE_PRONOUNS = setOf("she", "her", "hers", "herself")
    private val MALE_PRONOUNS = setOf("he", "him", "his", "himself")

    /** The first word for a woman or a man in [text] ("his wife", "a woman of forty", "MRS. SNORING MAN"), or null. */
    private fun roleWord(text: String?): Gender? {
        if (text.isNullOrBlank()) return null
        // The first such word is the character's own: descriptions start with what the character is, and a later noun
        // is usually someone else ("her husband" is the husband).
        val first = Regex("[a-z]+").findAll(text.lowercase()).map { it.value }.firstOrNull { it in FEMALE_WORDS || it in MALE_WORDS }
        return first?.let { if (it in FEMALE_WORDS) Gender.FEMALE else Gender.MALE }
    }

    /**
     * The gender a character's description states, or null: a word for a person first, otherwise pronouns when they
     * all agree ("He runs the shop").
     */
    fun genderOf(description: String?): Gender? {
        if (description.isNullOrBlank()) return null
        roleWord(description)?.let { return it }
        val words = Regex("[a-z]+").findAll(description.lowercase()).map { it.value }.toSet()
        val female = words.any { it in FEMALE_PRONOUNS }
        val male = words.any { it in MALE_PRONOUNS }
        return when {
            female && !male -> Gender.FEMALE
            male && !female -> Gender.MALE
            else -> null
        }
    }

    /**
     * What the script says about each character's gender, never guessed from a first name: the description, then a word
     * for a person in the character's printed name (MRS. SNORING MAN, MALE DANCER, CIGARETTE GIRL), then the script's
     * own pronouns in a direction inside the character's line ("LUCY: (She laughs.) Oh, sir."), counted only when at least
     * [MIN_VOTES] of them agree, [AGREE] of the time. A "He" in a stage direction after a sentence naming one character
     * is not used: it is often someone else ("MARIAN is shocked into reality. HE stuffs a marshmallow in his mouth", the
     * HE being Harold).
     */
    fun genders(cast: List<Character>, items: List<Item>): Map<CharacterId, Gender> {
        val votes = pronounVotes(cast, items)
        return cast.mapNotNull { c ->
            val g = c.gender ?: genderOf(c.description) ?: roleWord(c.name) ?: votes[c.id]?.let { (f, m) ->
                when {
                    f + m < MIN_VOTES -> null
                    f >= AGREE * (f + m) -> Gender.FEMALE
                    m >= AGREE * (f + m) -> Gender.MALE
                    else -> null
                }
            }
            g?.let { c.id to it }
        }.toMap()
    }

    /** The script's "she" and "he" for each character, as [genders] counts them: (she, he). */
    fun pronounVotes(cast: List<Character>, items: List<Item>, onVote: (CharacterId, String) -> Unit = { _, _ -> }): Map<CharacterId, Pair<Int, Int>> {
        val votes = HashMap<CharacterId, IntArray>()
        fun vote(c: CharacterId, word: String) {
            val g = when (word.lowercase()) { "she" -> 0; "he" -> 1; else -> return }
            votes.getOrPut(c) { IntArray(2) }[g]++
        }
        fun vote(c: CharacterId, word: String, context: String) { vote(c, word); onVote(c, context) }
        val subject = Regex("""^\W*(she|he)\b""", RegexOption.IGNORE_CASE)
        fun lineVotes(l: Item.Line) {
            val who = l.speaker.members.singleOrNull() ?: return
            l.parentheticals.forEach { span ->
                val inside = l.text.substring(span.start, span.end).trim('(', ')', ' ')
                subject.find(inside)?.let { vote(who, it.groupValues[1], inside) }
            }
        }
        for (i in items) when (i) {
            is Item.Line -> lineVotes(i)
            is Item.ParallelBlock -> i.lanes.forEach { it.lines.forEach(::lineVotes) }
            else -> {}
        }
        return votes.mapValues { (_, v) -> v[0] to v[1] }
    }

    private const val MIN_VOTES = 2
    private const val AGREE = 0.8

    /** The lines of [items] in order, a parallel block's lines together as one step. */
    private fun steps(items: List<Item>): List<Pair<Int, Set<CharacterId>>> {
        var scene = 0
        val out = ArrayList<Pair<Int, Set<CharacterId>>>()
        for (i in items) when (i) {
            is Item.Heading -> if (i.level != HeadingLevel.SONG) scene++
            is Item.Line -> if (i.speaker.members.isNotEmpty()) out += scene to i.speaker.members
            is Item.ParallelBlock -> i.lanes.flatMap { l -> l.lines.flatMap { it.speaker.members } }.toSet()
                .takeIf { it.isNotEmpty() }?.let { out += scene to it }
            else -> {}
        }
        return out
    }

    /**
     * How much each pair of characters would clash if they shared a voice: 3 for each time one answers the other, 1 for
     * each line between (A, B, A), and 1 for each scene both speak in. Keys are ordered pairs (both directions present).
     */
    fun closeness(items: List<Item>): Map<CharacterId, Map<CharacterId, Int>> {
        val w = HashMap<CharacterId, HashMap<CharacterId, Int>>()
        fun add(a: CharacterId, b: CharacterId, n: Int) {
            if (a == b) return
            w.getOrPut(a) { HashMap() }.merge(b, n, Int::plus)
            w.getOrPut(b) { HashMap() }.merge(a, n, Int::plus)
        }
        val s = steps(items)
        for (k in s.indices) {
            val (scene, who) = s[k]
            // Lines spoken together (a shared line, a parallel block) clash too.
            for (a in who) for (b in who) if (a.value < b.value) add(a, b, 3)
            for ((gap, n) in listOf(1 to 3, 2 to 1)) {
                val next = s.getOrNull(k + gap) ?: continue
                if (next.first != scene) continue
                for (a in who) for (b in next.second) add(a, b, n)
            }
        }
        s.groupBy({ it.first }, { it.second }).values.forEach { scene ->
            val all = scene.flatten().toSet().sortedBy { it.value }
            for (i in all.indices) for (j in i + 1 until all.size) add(all[i], all[j], 1)
        }
        return w
    }

    /**
     * A natural voice for every character in [cast]: a natural voice chosen in the cast screen, or an automatic one.
     */
    fun cast(cast: List<Character>, items: List<Item>): Map<CharacterId, CastVoice> {
        val close = closeness(items)
        val lines = HashMap<CharacterId, Int>()
        steps(items).forEach { (_, who) -> who.forEach { lines.merge(it, 1, Int::plus) } }
        val out = LinkedHashMap<CharacterId, CastVoice>()
        cast.forEach { c -> NaturalVoices.byId(c.voiceId)?.let { out[c.id] = CastVoice(it, PITCHES[0]) } }
        // The user's own parts last: their lines are not usually spoken, so they should not take a voice from a partner.
        val order = cast.withIndex().filter { it.value.id !in out }
            .sortedWith(compareBy({ it.value.isMine }, { -(lines[it.value.id] ?: 0) }, { it.index })).map { it.value }
        val genders = genders(cast, items)
        for (c in order) {
            val gender = genders[c.id]
            val allowed = NaturalVoices.AUTO.filter { gender == null || it.female == (gender == Gender.FEMALE) }
            val mine = close[c.id].orEmpty()
            var best: CastVoice? = null
            var bestCost = Double.MAX_VALUE
            for (tier in PITCHES.indices) for (v in allowed) {
                var cost = tier * 0.5
                for ((other, cv) in out) {
                    if (cv.voice != v) continue
                    val clash = mine[other] ?: 0
                    val sameTier = cv.pitch == PITCHES[tier]
                    cost += if (sameTier) 100.0 * clash + 5 else 10.0 * clash + 1
                }
                if (cost < bestCost) { bestCost = cost; best = CastVoice(v, PITCHES[tier]) }
            }
            out[c.id] = best!!
        }
        return out
    }
}
