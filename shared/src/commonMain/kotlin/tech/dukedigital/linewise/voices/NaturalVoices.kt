package tech.dukedigital.linewise.voices

/** How a voice sits: measured from the median pitch of the same audition lines. */
enum class Register { HIGH, MIDDLE, LOW, DEEP }

/**
 * One of the downloadable model's voices. [sid] is its speaker number in the model, [code] Supertonic's own name for
 * it (F1 to F5, M1 to M5), [name] what the cast screen calls it.
 */
data class NaturalVoice(val id: String, val sid: Int, val female: Boolean, val code: String, val name: String, val register: Register)

/** Supertonic 3's ten voices: speakers 0 to 4 are female (F1 to F5), 5 to 9 male. */
object NaturalVoices {
    const val PREFIX = "supertonic:"

    /**
     * Names and registers, by speaker. Names are ordinary first names with different initials, so no two look alike
     * in a list. Median pitch in Hz from the audition lines:
     * F1 174, F2 242, F3 154, F4 190, F5 160; M1 119, M2 85, M3 94, M4 118, M5 87.
     */
    private val NAMES = listOf(
        "Clara" to Register.MIDDLE, "Lily" to Register.HIGH, "Ruth" to Register.LOW, "Nora" to Register.MIDDLE, "Maeve" to Register.LOW,
        "Owen" to Register.MIDDLE, "Victor" to Register.DEEP, "Hugo" to Register.LOW, "Eli" to Register.MIDDLE, "Walter" to Register.DEEP,
    )

    val ALL: List<NaturalVoice> = (0 until 10).map { sid ->
        val female = sid < 5
        val code = (if (female) "F" else "M") + (sid % 5 + 1)
        NaturalVoice(PREFIX + code, sid, female, code, NAMES[sid].first, NAMES[sid].second)
    }

    fun byId(id: String?): NaturalVoice? = ALL.firstOrNull { it.id == id }

    /** The order automatic choice tries voices in, all else being equal: female and male in turn. */
    val AUTO: List<NaturalVoice> = (0 until 5).flatMap { listOf(ALL[it], ALL[it + 5]) }

    /** Stage directions, when they are read aloud: a voice of their own. */
    val NARRATOR: NaturalVoice = ALL[7]
}
