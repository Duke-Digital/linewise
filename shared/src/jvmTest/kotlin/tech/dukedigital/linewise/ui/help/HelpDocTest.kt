package tech.dukedigital.linewise.ui.help

import androidx.compose.material3.Surface
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import tech.dukedigital.linewise.settings.ThemeMode
import tech.dukedigital.linewise.settings.ThemeSettings
import tech.dukedigital.linewise.ui.theme.LinewiseTheme
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** In-app help (2026-12-05): the website's docs and FAQ, bundled and read in the app. */
class HelpDocTest {
    private val root = File("..").canonicalFile
    private val site = File(root, "site/src/content")

    private fun all(): List<HelpDoc> = (HelpDocs.IDS + HelpDocs.FAQ).map { id ->
        assertNotNull(runBlocking { loadHelpDoc(id) }, "bundled: $id")
    }

    @Test fun everySiteDocIsListedAndBundledUnchanged() {
        val onSite = site.resolve("docs").listFiles()!!.filter { it.extension == "md" }.map { it.nameWithoutExtension }.sorted()
        assertEquals(onSite, HelpDocs.IDS.sorted())
        for (d in all()) {
            val source = if (d.id == HelpDocs.FAQ) site.resolve("faq.md") else site.resolve("docs/${d.id}.md")
            assertEquals(HelpDoc.parse(d.id, source.readText()), d, "the app's copy of ${d.id} is the site's")
        }
    }

    @Test fun guidesKeepTheSitesOrderAndTitles() {
        val docs = all().filter { it.id != HelpDocs.FAQ }.sortedBy { it.order }
        assertEquals("getting-started", docs.first().id)
        assertEquals("Getting started", docs.first().title)
        assertTrue(docs.all { it.description.isNotEmpty() })
    }

    @Test fun everyLinkAndHelpButtonLeadsSomewhere() {
        val docs = all().associateBy { it.id }
        fun check(doc: String, anchor: String?, from: String) {
            val d = docs[doc] ?: error("$from: no guide $doc")
            if (anchor != null) assertTrue(d.blocks.any { it is HelpDoc.Heading && it.anchor == anchor }, "$from: no heading #$anchor in $doc")
        }
        for (d in docs.values) for (b in d.blocks) {
            val texts = when (b) {
                is HelpDoc.Paragraph -> listOf(b.text)
                is HelpDoc.Bullets -> b.items
                is HelpDoc.Quote -> listOf(b.text)
                is HelpDoc.Table -> b.header + b.rows.flatten()
                is HelpDoc.Heading -> emptyList()
            }
            for (link in texts.flatMap { HelpDoc.inline(it) }.mapNotNull { it.link }) {
                followHelpLink(link, onOpen = { id, a -> check(id, a, "${d.id} → $link") }, onOpenAbout = {}, openWeb = { url ->
                    assertTrue(url.startsWith(HelpDocs.WEBSITE + "/") && url.removePrefix(HelpDocs.WEBSITE) in setOf("/contact", "/privacy"), "${d.id}: $url")
                })
            }
        }
        // The "?" buttons in the app's source.
        val calls = Regex("""HelpButton\("([^"]+)"(?:, "([^"]+)")?""")
        val found = File(root, "shared/src/commonMain/kotlin").walk().filter { it.extension == "kt" }.flatMap { f ->
            calls.findAll(f.readText()).map { m -> Triple(f.name, m.groupValues[1], m.groupValues[2].ifEmpty { null }) }
        }.toList()
        assertTrue(found.size >= 4, "found the help buttons: $found")
        for ((file, doc, anchor) in found) check(doc, anchor, file)
    }

    @Test fun inlineMarksAndHeadingsReadAsOnTheSite() {
        val runs = HelpDoc.inline("Tap **Import script**, see [Voices](/docs/voices#casting), *jeck-ul* or a `.linewise` file.")
        assertEquals("Tap Import script, see Voices, jeck-ul or a .linewise file.", runs.joinToString("") { it.text })
        assertTrue(runs.single { it.text == "Import script" }.bold)
        assertEquals("/docs/voices#casting", runs.single { it.text == "Voices" }.link)
        assertTrue(runs.single { it.text == "jeck-ul" }.italic)
        assertTrue(runs.single { it.text == ".linewise" }.code)
        assertEquals("your-devices-voices", HelpDoc.slug("Your device's voices"))
        assertEquals("5-get-better-voices-optional", HelpDoc.slug("5. Get better voices (optional)"))
        val doc = HelpDoc.parse("x", "---\ntitle: T\norder: 3\n---\n\n## A\n\nOne\ntwo.\n\n- a\n- b\n  more\n\n| H | I |\n| --- | --- |\n| 1 | 2 |\n\n> q\n")
        assertEquals(
            listOf(HelpDoc.Heading(2, "A", "a"), HelpDoc.Paragraph("One two."), HelpDoc.Bullets(listOf("a", "b more")), HelpDoc.Table(listOf("H", "I"), listOf(listOf("1", "2"))), HelpDoc.Quote("q")),
            doc.blocks,
        )
        assertEquals(3, doc.order)
    }

    @Test fun helpScreens() {
        val out = File("build/screenshots").apply { mkdirs() }
        val d = 2.625f
        val voices = runBlocking { loadHelpDoc("voices") }!!
        val shots = listOf<Pair<String, @androidx.compose.runtime.Composable () -> Unit>>(
            "help-topics" to { HelpScreen(null, null, onBack = {}, onOpen = { _, _ -> }, onOpenAbout = {}) },
            "help-voices" to { HelpDocContent(voices, "pronunciation", PaddingValues(), follow = {}) },
        )
        for ((name, content) in shots) {
            ImageComposeScene(width = (412 * d).toInt(), height = (915 * d).toInt(), density = Density(d)) {
                LinewiseTheme(ThemeSettings(ThemeMode.LIGHT)) { Surface { content() } }
            }.use { scene ->
                // Loading the bundled files takes a few frames.
                repeat(20) { scene.render(it * 50_000_000L); Thread.sleep(50) }
                File(out, "$name.png").writeBytes(scene.render(2_000_000_000L).encodeToData(EncodedImageFormat.PNG)!!.bytes)
            }
        }
    }
}
