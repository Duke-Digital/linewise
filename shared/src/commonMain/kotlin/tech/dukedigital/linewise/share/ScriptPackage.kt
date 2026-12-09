package tech.dukedigital.linewise.share

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import tech.dukedigital.linewise.edit.Placed
import tech.dukedigital.linewise.edit.PlacedCharacter
import tech.dukedigital.linewise.edit.PlacedGroup
import tech.dukedigital.linewise.model.GroupVoiceMode
import tech.dukedigital.linewise.model.Highlight
import tech.dukedigital.linewise.model.InfoBlock
import tech.dukedigital.linewise.model.Item
import tech.dukedigital.linewise.model.Note
import tech.dukedigital.linewise.model.Section
import tech.dukedigital.linewise.voices.Pronunciation

/** What a package carries beyond the script itself (the sender chooses). */
@Serializable
enum class PackagePart {
    /** Each character's and group's natural voice, speed and pitch. */
    VOICES,
    /** The sender's notes and highlights. */
    NOTES,
}

/**
 * The first file in a package: enough to show a preview before reading the rest (title, cast, size,
 * from whom). [format] is the package format's major version; a reader refuses a newer one.
 */
@Serializable
data class PackageManifest(
    val format: Int = ScriptPackage.FORMAT,
    /** The app version that wrote it, for diagnosing a bad package. */
    val app: String = "",
    /** The script's random sharing ID, which matches repeated shares of one script. */
    val packageScriptId: String,
    val title: String,
    val scriptFormat: String,
    val language: String,
    val revision: Int = 0,
    /** Character names in cast order. */
    val cast: List<String> = emptyList(),
    val lines: Int = 0,
    val includes: Set<PackagePart> = emptySet(),
    /** The sender's name, if they gave one. */
    val from: String? = null,
    val madeAt: Long = 0,
)

/** The script as it travels: items, cast, groups, sections, script info and pronunciation, and the chosen extras. */
@Serializable
data class PackageContent(
    val items: List<Placed>,
    val characters: List<PlacedCharacter>,
    val groups: List<PlacedGroup> = emptyList(),
    val sections: List<Section> = emptyList(),
    val info: List<InfoBlock> = emptyList(),
    val pronunciation: List<Pronunciation> = emptyList(),
    val notes: List<Note> = emptyList(),
    val highlights: List<Highlight> = emptyList(),
    /** The production's show dates: always shared, being the same for the whole cast. */
    val dates: List<tech.dukedigital.linewise.model.ShowDate> = emptyList(),
)

/** Why a file could not be read as a package. */
enum class PackageProblem {
    /** Not a zip, or a zip without a Linewise manifest. */
    NOT_A_PACKAGE,
    /** Made by a newer Linewise with a format this one does not know. */
    TOO_NEW,
    /** The manifest is there but the script is missing or unreadable. */
    DAMAGED,
}

sealed interface PackageRead {
    data class Ok(val manifest: PackageManifest, val content: PackageContent) : PackageRead
    data class Failed(val problem: PackageProblem) : PackageRead
}

/**
 * The `.linewise` share package: a zip holding `manifest.json` and
 * `script.json`. Never in it: progress, practice days, stored voice clips, who the sender plays, their highlighting
 * choices, phone voices, device settings, the undo history, the review queue and the original PDF.
 */
object ScriptPackage {
    /** The package format's major version. Raise it only for a change older readers would misread. */
    const val FORMAT = 1
    const val EXTENSION = "linewise"
    const val MIME_TYPE = "application/vnd.dukedigital.linewise"
    private const val MANIFEST = "manifest.json"
    private const val SCRIPT = "script.json"
    /** Far above any script (The Music Man is about 2 MB of JSON), well below what would hurt a phone. */
    private const val MAX_ENTRY_BYTES = 64L * 1024 * 1024

    private val json = Json { encodeDefaults = false; ignoreUnknownKeys = true; classDiscriminator = "t" }
    /** The manifest is written in full, so its format number is always there to check. */
    private val manifestJson = Json { encodeDefaults = true; ignoreUnknownKeys = true }

    /**
     * Strips what never travels and what the sender left out. Items keep their IDs (so an update can match them),
     * but lose their source-page boxes, which point into a PDF the receiver does not have.
     */
    fun prepare(content: PackageContent, parts: Set<PackagePart>): PackageContent {
        val voices = PackagePart.VOICES in parts
        return content.copy(
            items = content.items.map { p -> p.copy(item = withoutSource(p.item)) },
            characters = content.characters.map { pc ->
                val c = pc.character
                pc.copy(character = c.copy(
                    isMine = false, highlight = null, phoneVoiceId = null,
                    voiceId = c.voiceId.takeIf { voices },
                    speedOffset = if (voices) c.speedOffset else 0f,
                    pitchOffset = if (voices) c.pitchOffset else 0f,
                ))
            },
            groups = content.groups.map { pg ->
                if (voices) pg else pg.copy(group = pg.group.copy(voiceId = null, voiceMode = GroupVoiceMode.SINGLE))
            },
            notes = if (PackagePart.NOTES in parts) content.notes else emptyList(),
            highlights = if (PackagePart.NOTES in parts) content.highlights else emptyList(),
        )
    }

    private fun withoutSource(item: Item): Item = when (item) {
        is Item.Line -> item.copy(import = item.import.copy(source = emptyList()))
        is Item.Direction -> item.copy(import = item.import.copy(source = emptyList()))
        is Item.Heading -> item.copy(import = item.import.copy(source = emptyList()))
        is Item.Unclassified -> item.copy(import = item.import.copy(source = emptyList()))
        is Item.ParallelBlock -> item.copy(
            import = item.import.copy(source = emptyList()),
            lanes = item.lanes.map { lane -> lane.copy(lines = lane.lines.map { withoutSource(it) as Item.Line }) },
        )
    }

    /** The package file's bytes. [content] should already have been through [prepare]. */
    fun write(manifest: PackageManifest, content: PackageContent): ByteArray = Zip.write(listOf(
        MANIFEST to manifestJson.encodeToString(PackageManifest.serializer(), manifest).encodeToByteArray(),
        SCRIPT to json.encodeToString(PackageContent.serializer(), content).encodeToByteArray(),
    ))

    /** Only the manifest, for a quick preview. */
    fun readManifest(bytes: ByteArray): PackageManifest? =
        (Zip.read(bytes, MAX_ENTRY_BYTES) ?: return null)[MANIFEST]?.let { m ->
            runCatching { json.decodeFromString(PackageManifest.serializer(), m.decodeToString()) }.getOrNull()
        }

    fun read(bytes: ByteArray): PackageRead {
        val entries = Zip.read(bytes, MAX_ENTRY_BYTES) ?: return PackageRead.Failed(PackageProblem.NOT_A_PACKAGE)
        val m = entries[MANIFEST] ?: return PackageRead.Failed(PackageProblem.NOT_A_PACKAGE)
        // The format number first, so a newer package is refused as newer rather than as damaged.
        val format = runCatching {
            json.parseToJsonElement(m.decodeToString()).let { (it as kotlinx.serialization.json.JsonObject)["format"] }
                ?.let { (it as kotlinx.serialization.json.JsonPrimitive).content.toInt() }
        }.getOrNull() ?: return PackageRead.Failed(PackageProblem.NOT_A_PACKAGE)
        if (format > FORMAT) return PackageRead.Failed(PackageProblem.TOO_NEW)
        val manifest = runCatching { json.decodeFromString(PackageManifest.serializer(), m.decodeToString()) }.getOrNull()
            ?: return PackageRead.Failed(PackageProblem.DAMAGED)
        val content = entries[SCRIPT]?.let { s -> runCatching { json.decodeFromString(PackageContent.serializer(), s.decodeToString()) }.getOrNull() }
            ?: return PackageRead.Failed(PackageProblem.DAMAGED)
        return PackageRead.Ok(manifest, content)
    }

    /** True when [head] (a file's first bytes) starts like a zip, so a picked file is read as a package, not a PDF. */
    fun looksLikePackage(head: ByteArray): Boolean = head.size >= 2 && head[0] == 'P'.code.toByte() && head[1] == 'K'.code.toByte()

    /** Packages bigger than this are refused before reading (the largest real script is about 100 KB packed). */
    const val MAX_FILE_BYTES = 32L * 1024 * 1024

    /** A file name for the package: the script's title, made safe for every file system. */
    fun fileName(title: String): String {
        val safe = title.replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), " ").replace(Regex("\\s+"), " ").trim().trim('.').take(80)
        return (safe.ifEmpty { "Script" }) + "." + EXTENSION
    }
}
