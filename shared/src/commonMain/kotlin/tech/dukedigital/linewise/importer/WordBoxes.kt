package tech.dukedigital.linewise.importer

import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer

/**
 * One word and its box, in a 0..1000 page space on both axes (x by width, y by height, y grows down).
 * Produced by the text layer or by OCR; later stages never care which.
 */
@Serializable
data class Word(
    val text: String,
    val x0: Float,
    val y0: Float,
    val x1: Float,
    val y1: Float,
    /** 0..100. Text-layer words are 100. */
    val conf: Float = 100f,
    /** Font style from the text layer. Null when unknown (OCR). */
    val italic: Boolean? = null,
    val bold: Boolean? = null,
    /** Font size in the same 0..1000 vertical units, when known. */
    val size: Float? = null,
    /** What the word is part of, when the source says so (Fountain). Null for PDFs and plain text. */
    val mark: Mark? = null,
) {
    val cx: Float get() = (x0 + x1) / 2
    val cy: Float get() = (y0 + y1) / 2
    val height: Float get() = y1 - y0
}

/** The kinds of element a marked source (Fountain) names. */
@Serializable
enum class Role {
    TITLE, SCENE, ACTION, CENTERED, TRANSITION, CHARACTER, PARENTHETICAL, DIALOGUE, LYRIC,
    /** Fountain sections: `#` an act, `##` a scene, `###` a song (only when lyrics follow). */
    ACT, SECTION_SCENE, SONG,
    /** A note or synopsis, kept as the user's note on the element it belongs to. */
    NOTE,
}

/**
 * A word's element in a marked source: its [role], which [element] it belongs to (words of one element share the
 * number, and a speech's cue, parentheticals and dialogue are one element), and for dual dialogue its [lane] (1 or 2).
 */
@Serializable
data class Mark(val role: Role, val element: Int, val lane: Int = 0)

@Serializable
enum class PageKind { TEXT, OCR, MUSIC, BLANK, DUPLICATE }

/** One page of word boxes. [id] is stable across re-imports: the 1-based file page, plus "L"/"R" for split spreads. */
@Serializable
data class PageWords(
    val id: String,
    /** 0-based page of the source file. Both halves of a split spread share their file page's index. */
    val fileIndex: Int,
    val kind: PageKind,
    /** Page aspect ratio, width over height, so geometry can be reasoned about in real proportions. */
    val aspect: Float,
    val words: List<Word>,
    /**
     * For OCR pages, the angle in degrees the scan was tilted by (positive when rows fall to the right). OCR read
     * the page straightened by this much, so its boxes fit the straightened image, not the raw render.
     */
    val skew: Float = 0f,
)

@Serializable
data class DocumentWords(
    val sourceName: String,
    val pages: List<PageWords>,
    /** The script's title when the source states it (a Fountain title page). */
    val title: String? = null,
) {
    /**
     * The pages in a reading order the user accepted or arranged, by page ID. Pages the
     * order does not mention keep their file order at the end. The file itself is never changed.
     */
    fun inOrder(order: List<String>?): DocumentWords {
        if (order.isNullOrEmpty()) return this
        val rank = order.withIndex().associate { it.value to it.index }
        return copy(pages = pages.withIndex().sortedWith(compareBy({ rank[it.value.id] ?: (order.size + it.index) }, { it.index })).map { it.value })
    }
}

/** JSON for word boxes, for platform code that caches or exports them (the OCR cache, the capture tool). */
object WordsJson {
    private val json = kotlinx.serialization.json.Json { encodeDefaults = false; ignoreUnknownKeys = true }

    fun encode(page: PageWords): String = json.encodeToString(PageWords.serializer(), page)
    fun decodePage(text: String): PageWords = json.decodeFromString(PageWords.serializer(), text)
    fun encode(pages: List<PageWords>): String = json.encodeToString(ListSerializer(PageWords.serializer()), pages)
    fun decodePages(text: String): List<PageWords> = json.decodeFromString(ListSerializer(PageWords.serializer()), text)
    fun encode(doc: DocumentWords): String = json.encodeToString(DocumentWords.serializer(), doc)
    fun decodeDocument(text: String): DocumentWords = json.decodeFromString(DocumentWords.serializer(), text)
}
