package tech.dukedigital.linewise.importer

/** One recognised word from the platform OCR, in pixels of the image it was read from. */
data class OcrElement(
    val text: String,
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
    /** 0..1, when the recogniser gives one. */
    val confidence: Float? = null,
)

/**
 * Turns OCR output into [Word]s in the 0..1000 page space.
 *
 * OCR runs on the straightened page, so the boxes are in straightened coordinates: rows are level, which the
 * layout stage needs. The page records its skew ([PageWords.skew]), and the source view straightens the page
 * image the same way, so the boxes line up there too.
 */
object OcrWords {
    fun words(elements: List<OcrElement>, imageWidth: Int, imageHeight: Int): List<Word> =
        elements.asSequence()
            .map { it.copy(text = it.text.trim()) }
            .filter { it.text.isNotEmpty() && it.right > it.left && it.bottom > it.top }
            .map { e ->
                Word(
                    text = e.text,
                    x0 = e.left.coerceAtLeast(0f) / imageWidth * 1000f,
                    y0 = e.top.coerceAtLeast(0f) / imageHeight * 1000f,
                    x1 = e.right.coerceAtMost(imageWidth.toFloat()) / imageWidth * 1000f,
                    y1 = e.bottom.coerceAtMost(imageHeight.toFloat()) / imageHeight * 1000f,
                    conf = ((e.confidence ?: 1f) * 100f).coerceIn(0f, 100f),
                )
            }
            .toList()

    /** Letters the recogniser invents that English-language scripts never use, and the letter meant. */
    private val STRAY = mapOf('ł' to 'l', 'Ł' to 'L', 'ħ' to 'h', 'Ħ' to 'H', 'ı' to 'i', 'į' to 'i', 'Į' to 'I',
        'ų' to 'u', 'Ų' to 'U', 'ư' to 'u', 'Ư' to 'U', 'ơ' to 'o', 'Ơ' to 'O')

    /**
     * The recogniser sometimes adds stray marks, mostly from the Vietnamese letter block (U+1EA0..U+1EF9), such
     * as "LẠDY" for "LADY". English-language scripts never use them, so they become the plain letter. Ordinary
     * accents (É, Ñ, ü) are kept. Applied by the importer to OCR pages, so captured word boxes stay raw.
     */
    fun plainLetters(s: String): String {
        if (s.none { it.code in 0x1EA0..0x1EF9 || it in STRAY }) return s
        return buildString {
            for (c in s) {
                val code = c.code
                STRAY[c]?.let { append(it); continue }
                if (code !in 0x1EA0..0x1EF9) { append(c); continue }
                val base = when (code) {
                    in 0x1EA0..0x1EB7 -> 'A'
                    in 0x1EB8..0x1EC7 -> 'E'
                    in 0x1EC8..0x1ECB -> 'I'
                    in 0x1ECC..0x1EE3 -> 'O'
                    in 0x1EE4..0x1EF1 -> 'U'
                    else -> 'Y'
                }
                // Capitals and small letters alternate through the block, capitals on even code points.
                append(if (code % 2 == 0) base else base.lowercaseChar())
            }
        }
    }
}
