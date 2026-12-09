package tech.dukedigital.linewise.harness

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import tech.dukedigital.linewise.importer.DocumentWords
import tech.dukedigital.linewise.importer.TextImport
import tech.dukedigital.linewise.importer.TextFiles
import java.io.File

/**
 * One script in the test corpus. The corpus is mostly copyrighted, so it lives outside the repository, in the folder
 * LINEWISE_FIXTURES names, together with its catalogue (`fixtures.json`), the hand labels and expected summaries
 * (`expected/`) and the tests that use them (`tests/`, added to this module's tests when the folder is set).
 */
@Serializable
data class Fixture(
    val key: String,
    /** The file's path inside the fixtures folder. */
    val file: String,
    /** A scan, read by device OCR captured on a phone (tools/capture). */
    val scanned: Boolean = false,
    /** A screenplay from the labelled corpus, which marks scene headings ":SC: ". */
    val screenplay: Boolean = false,
    val note: String? = null,
) {
    /** A text file rather than a PDF. */
    val text: Boolean get() = TextFiles.isText(file)

    @Serializable private class Catalogue(val fixtures: List<Fixture>)

    companion object {
        /** Every fixture in the catalogue; empty when LINEWISE_FIXTURES is not set. */
        val entries: List<Fixture> by lazy {
            val file = FixtureStore.rootOrNull?.let { File(it, "fixtures.json") }?.takeIf { it.isFile } ?: return@lazy emptyList()
            FixtureStore.json.decodeFromString(Catalogue.serializer(), file.readText()).fixtures
        }

        fun byKey(k: String): Fixture = entries.firstOrNull { it.key == k.lowercase() }
            ?: error("Unknown fixture '$k'. Known: ${entries.joinToString { it.key }.ifEmpty { "none (is LINEWISE_FIXTURES set?)" }}")
    }
}

object FixtureStore {
    val json = Json { prettyPrint = false; encodeDefaults = false; ignoreUnknownKeys = true }

    val rootOrNull: File? by lazy { System.getenv("LINEWISE_FIXTURES")?.let(::File)?.takeIf { it.isDirectory } }

    val root: File by lazy {
        val dir = System.getenv("LINEWISE_FIXTURES")?.let(::File)
            ?: error("Set LINEWISE_FIXTURES (or -Plinewise.fixtures) to the fixtures folder")
        require(dir.isDirectory) { "Fixtures folder not found: $dir" }
        dir
    }

    /** Hand labels and expected summaries. */
    fun expected(name: String) = File(root, "expected/$name")

    fun pdf(f: Fixture) = File(root, f.file)

    /** Cached word boxes. Contain script text, so they stay in the fixtures folder. */
    fun wordsFile(f: Fixture) = File(root, "words/${f.key}.json")

    /** A scan has word boxes only once a device capture (with its .meta.json) has been saved. */
    fun captured(f: Fixture) = File(root, "words/${f.key}.meta.json").isFile

    fun words(f: Fixture): DocumentWords {
        // Text files are laid out afresh each time: quick, and never stale after a layout change.
        if (f.text) {
            var bytes = pdf(f).readBytes()
            // The screenplay corpus marks scene headings ":SC: INT. …", a collector's mark no real script carries.
            if (f.screenplay) bytes = String(bytes, Charsets.UTF_8).replace(":SC: ", "").toByteArray(Charsets.UTF_8)
            return TextImport.layout(bytes, pdf(f).name).words()
        }
        val cache = wordsFile(f)
        // Scans are read by device OCR, captured on a phone; desktop OCR would test the wrong thing.
        if (f.scanned) {
            require(captured(f)) {
                "${f.key} is a scan: capture its word boxes on a device first:\n" +
                    "  tools/capture/capture.sh ${f.key} ${pdf(f)} <adb serial>"
            }
            return json.decodeFromString(DocumentWords.serializer(), cache.readText())
        }
        if (cache.isFile && cache.lastModified() >= pdf(f).lastModified()) {
            return json.decodeFromString(DocumentWords.serializer(), cache.readText())
        }
        val doc = PdfExtract.extract(pdf(f))
        cache.parentFile.mkdirs()
        cache.writeText(json.encodeToString(DocumentWords.serializer(), doc))
        return doc
    }
}
