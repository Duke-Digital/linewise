package tech.dukedigital.linewise.ui

import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Surface
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.unit.dp
import org.jetbrains.skia.EncodedImageFormat
import tech.dukedigital.linewise.data.CastEntry
import tech.dukedigital.linewise.data.LibraryEntry
import tech.dukedigital.linewise.importer.ImportFailure
import tech.dukedigital.linewise.importer.ImportState
import tech.dukedigital.linewise.model.Character
import tech.dukedigital.linewise.model.CharacterId
import tech.dukedigital.linewise.model.CharacterStatus
import tech.dukedigital.linewise.model.PackageScriptId
import tech.dukedigital.linewise.model.Script
import tech.dukedigital.linewise.model.ScriptFormat
import tech.dukedigital.linewise.model.ScriptId
import tech.dukedigital.linewise.settings.SeedColor
import tech.dukedigital.linewise.settings.ThemeMode
import tech.dukedigital.linewise.settings.ThemeSettings
import tech.dukedigital.linewise.ui.library.CastList
import tech.dukedigital.linewise.ui.library.LibraryScreen
import tech.dukedigital.linewise.ui.theme.LinewiseTheme
import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Renders key screens to shared/build/screenshots at phone size (412x915 dp, density 2.625).
 * Not a pixel-diff test: it proves the screens compose and gives a person something to look at.
 */
class ScreenshotTest {
    private val out = File("build/screenshots").apply { mkdirs() }

    private fun render(name: String, theme: ThemeSettings, widthDp: Int = 412, heightDp: Int = 915, d: Float = 2.625f, content: @androidx.compose.runtime.Composable () -> Unit) {
        ImageComposeScene(width = (widthDp * d).toInt(), height = (heightDp * d).toInt(), density = Density(d)) {
            LinewiseTheme(theme) { Surface { content() } }
        }.use { scene ->
            // Frames between, for content loaded once something has been measured and then faded in (a chosen cover picture).
            for (t in 0..4) scene.render(t * 250_000_000L)
            val img = scene.render(2_000_000_000L)
            val png = img.encodeToData(EncodedImageFormat.PNG)!!.bytes
            File(out, "$name.png").writeBytes(png)
        }
    }

    private val sample = listOf(
        LibraryEntry(Script(ScriptId("1"), "A Sample Play", ScriptFormat.PLAY, "en-US", null, 0, PackageScriptId("p1"), false, 0, 0), 13, 813, 3),
        LibraryEntry(Script(ScriptId("2"), "Another Musical", ScriptFormat.MUSICAL, "en-US", null, 0, PackageScriptId("p2"), false, 0, 0), 24, 1210, 0),
    )

    @androidx.compose.runtime.Composable
    private fun library(entries: List<LibraryEntry>, theme: ThemeSettings, state: ImportState? = null) =
        LibraryScreen(entries, archivedSample, state, theme, false, {}, {}, {}, {}, NoActions)

    private val archivedSample = listOf(
        LibraryEntry(Script(ScriptId("3"), "Last Season's Show", ScriptFormat.PLAY, "en-US", null, 0, PackageScriptId("p3"), true, 0, 0), 8, 402, 0),
    )

    private object NoActions : tech.dukedigital.linewise.ui.library.LibraryActions {
        override fun rename(id: ScriptId, title: String) {}
        override fun setArchived(id: ScriptId, archived: Boolean) {}
        override fun delete(id: ScriptId) {}
        override fun open(entry: LibraryEntry) {}
        override fun openReview(entry: LibraryEntry) {}
        override fun openCast(entry: LibraryEntry) {}
        override fun reimport(entry: LibraryEntry) {}
    }

    /** Stands in for a chosen poster: a stage with lights, as the phone would load it (already cut to 3:1). */
    private object PictureActions : tech.dukedigital.linewise.ui.library.LibraryActions by NoActions {
        override suspend fun coverPicture(entry: LibraryEntry, stamp: Long, widthPx: Int): androidx.compose.ui.graphics.ImageBitmap {
            val w = widthPx; val h = widthPx / 3
            val bmp = org.jetbrains.skia.Surface.makeRasterN32Premul(w, h)
            val c = bmp.canvas
            for (y in 0 until h) {
                val t = y / h.toFloat()
                fun ch(a: Int, b: Int) = (a * (1 - t) + b * t).toInt()
                val col = (0xFF shl 24) or (ch(0x1B, 0x5A) shl 16) or (ch(0x10, 0x1E) shl 8) or ch(0x30, 0x3C)
                c.drawRect(org.jetbrains.skia.Rect.makeXYWH(0f, y.toFloat(), w.toFloat(), 1f), org.jetbrains.skia.Paint().apply { color = col })
            }
            for ((x, col) in listOf(0.2f to 0x66FFD27A, 0.5f to 0x55FFFFFF, 0.8f to 0x66FF9AA8)) {
                c.drawCircle(w * x, h * 0.85f, h * 0.45f, org.jetbrains.skia.Paint().apply { color = col; maskFilter = org.jetbrains.skia.MaskFilter.makeBlur(org.jetbrains.skia.FilterBlurMode.NORMAL, h * 0.12f) })
            }
            c.drawRect(org.jetbrains.skia.Rect.makeXYWH(0f, h * 0.88f, w.toFloat(), h * 0.12f), org.jetbrains.skia.Paint().apply { color = 0xFF2A1A12.toInt() })
            return bmp.makeImageSnapshot().toComposeImageBitmap()
        }
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Test fun libraryScreens() {
        val light = ThemeSettings(ThemeMode.LIGHT)
        val dark = ThemeSettings(ThemeMode.DARK, seed = SeedColor.LAGOON, amoledBlack = true)
        render("library-empty-light", light) { library(emptyList(), light) }
        render("library-empty-dark-amoled", dark) { library(emptyList(), dark) }
        render("library-list-light", light) { library(sample, light) }
        render("library-pinned-dark", dark) { library(listOf(sample[1].copy(script = sample[1].script.copy(pinned = true))) + sample.filterIndexed { i, _ -> i != 1 }, dark) }
        // A chosen cover picture: a banner across the top of the card; the others keep the generated tile.
        val withPicture = listOf(sample[0].copy(script = sample[0].script.copy(coverStamp = 1L, pinned = true)), sample[1])
        render("library-cover-picture-light", light) { LibraryScreen(withPicture, archivedSample, null, light, false, {}, {}, {}, {}, PictureActions) }
        render("library-cover-picture-dark", dark) { LibraryScreen(withPicture, archivedSample, null, dark, false, {}, {}, {}, {}, PictureActions) }
        // The sort menu's icons; search with a result in the archive.
        render("library-search-light", light) {
            LibraryScreen(sample, archivedSample, null, light, false, {}, {}, {}, {}, NoActions, sort = tech.dukedigital.linewise.ui.library.LibrarySort.TITLE)
        }
        render("library-search-results-dark", dark) {
            LibraryScreen(sample, archivedSample, null, dark, false, {}, {}, {}, {}, NoActions, initialQuery = "s",
                castNames = mapOf(ScriptId("3") to listOf("STAGE MANAGER")))
        }
        render("library-search-none-light", light) {
            LibraryScreen(sample, archivedSample, null, light, false, {}, {}, {}, {}, NoActions, initialQuery = "hamlet")
        }
        render("library-importing-light", light) { library(sample, light, ImportState.Running("man_from_earth.pdf", 34, 101)) }
        render("library-import-failed-dark", dark) { library(sample, dark, ImportState.Failed("scan.pdf", ImportFailure.NO_TEXT)) }
        render("cast-list-light", light) {
            CastList(
                sample[0],
                listOf(
                    CastEntry(Character(CharacterId("a"), "NORA", description = "Stage manager; brisk"), 262),
                    CastEntry(Character(CharacterId("b"), "THEO", description = "Her brother"), 125),
                    CastEntry(Character(CharacterId("c"), "OFFICER", status = CharacterStatus.PROVISIONAL), 1),
                ),
            )
        }
        render("appearance-sheet-light", light) {
            tech.dukedigital.linewise.ui.theme.AppearanceContent(light, dynamicColorAvailable = true, onChange = {}, modifier = androidx.compose.ui.Modifier.padding(top = 24.dp))
        }
        render("appearance-sheet-dark", dark) {
            tech.dukedigital.linewise.ui.theme.AppearanceContent(dark, dynamicColorAvailable = false, onChange = {}, modifier = androidx.compose.ui.Modifier.padding(top = 24.dp))
        }
        // Tablets: the Tab A upright and on its side, cards in columns.
        val more = withPicture + listOf(
            LibraryEntry(Script(ScriptId("4"), "Cinderella", ScriptFormat.MUSICAL, "en-US", null, 0, PackageScriptId("p4"), false, 0, 0), 31, 1544, 0),
            LibraryEntry(Script(ScriptId("5"), "The Man from Earth", ScriptFormat.SCREENPLAY, "en-US", null, 0, PackageScriptId("p5"), false, 0, 0), 9, 1032, 1),
        )
        render("library-tablet-portrait-light", light, 800, 1280, d = 1.5f) { LibraryScreen(more, archivedSample, null, light, false, {}, {}, {}, {}, PictureActions) }
        render("library-tablet-landscape-dark", dark, 1280, 800, d = 1.5f) { LibraryScreen(more, archivedSample, null, dark, false, {}, {}, {}, {}, PictureActions) }
        assertTrue(out.listFiles()!!.size >= 8)
    }

    /** Jekyll and Hyde's four-column page (printed page 41), with EMMA as the user's character. */
    @Test fun changesScreen() {
        val r = tech.dukedigital.linewise.importer.ScriptImporter(tech.dukedigital.linewise.model.IdGenerator.sequential("i")).import(
            tech.dukedigital.linewise.importer.document(true, listOf(
                tech.dukedigital.linewise.importer.Row("Scene 1", x = 460f, gapBefore = 2, boldWords = -1),
                tech.dukedigital.linewise.importer.cue("NORA", "You’re late."),
                tech.dukedigital.linewise.importer.cue("THEO", "The bus was late. I was on time."),
                tech.dukedigital.linewise.importer.cue("NORA", "Ten minutes to places."),
                tech.dukedigital.linewise.importer.cue("THEO", "Then I have ten minutes."),
            )))
        val now = tech.dukedigital.linewise.edit.ScriptDocument(r.items.mapIndexed { i, it -> tech.dukedigital.linewise.edit.Placed(i.toDouble(), it) },
            r.characters.mapIndexed { i, c -> tech.dukedigital.linewise.edit.PlacedCharacter(i.toLong(), c) })
        val ed = tech.dukedigital.linewise.edit.Editor(tech.dukedigital.linewise.model.IdGenerator.sequential("e"))
        val l = now.items.map { it.item }.filterIsInstance<tech.dukedigital.linewise.model.Item.Line>()
        var next = now.apply(ed.editText(now, l[1].id, "The train was late, and I was on time.")!!)
        next = next.apply(ed.delete(next, listOf(l[2].id))!!)
        next = next.apply(ed.insert(next, l[3].id, "Places, please.", l[0].speaker)!!)
        next = next.apply(ed.changeSpeaker(next, listOf(l[3].id), l[0].speaker)!!)
        next = next.apply(ed.renameCharacter(next, l[1].speaker.members.single(), "THEODORE")!!)
        val section = tech.dukedigital.linewise.model.Sections.between(now, tech.dukedigital.linewise.model.SectionId("a"), "Arrival", l[0].id, l[2].id)!!
        val v = tech.dukedigital.linewise.ui.changes.PendingVersion(tech.dukedigital.linewise.model.ScriptId("s"), "A Sample Play", now, next, "new.pdf",
            theirNotes = listOf(tech.dukedigital.linewise.model.Note(l[0].id, "Breathless.")))
        val light = ThemeSettings(ThemeMode.LIGHT)
        val dark = ThemeSettings(ThemeMode.DARK, seed = SeedColor.LAGOON, amoledBlack = true)
        render("changes-light", light) { tech.dukedigital.linewise.ui.changes.ChangesScreen(v, onBack = {}, onAccept = { _, _, _ -> }, sections = listOf(section)) }
        render("changes-dark", dark) { tech.dukedigital.linewise.ui.changes.ChangesScreen(v, onBack = {}, onAccept = { _, _, _ -> }, sections = listOf(section)) }
    }

    @Test fun laneBlocks() {
        fun ch(id: String) = Character(CharacterId(id), id.uppercase())
        val (danvers, utterson, jekyll, emma) = listOf(ch("sir danvers"), ch("utterson"), ch("jekyll"), ch("emma"))
        var n = 0
        fun line(who: Character, text: String) = tech.dukedigital.linewise.model.Item.Line(
            tech.dukedigital.linewise.model.ItemId("l${n++}"), tech.dukedigital.linewise.edit.Editor.userSpeaker(who), text,
            sung = tech.dukedigital.linewise.model.SungState.SUNG,
        )
        val block = tech.dukedigital.linewise.model.Item.ParallelBlock(
            tech.dukedigital.linewise.model.ItemId("b"),
            listOf(
                tech.dukedigital.linewise.model.Lane("SIR DANVERS", listOf(line(danvers, "He has his work / And nothing more / He is obsessed / The man is driven!"))),
                tech.dukedigital.linewise.model.Lane("UTTERSON", listOf(line(utterson, "This increasing / Isolation only adds / To your frustration"))),
                tech.dukedigital.linewise.model.Lane("JEKYLL", listOf(line(jekyll, "Father…"), line(jekyll, "Who are they / To judge what I / Am doing?"))),
                tech.dukedigital.linewise.model.Lane("EMMA", listOf(line(emma, "Just give him time / I ask no more / His work’s a crime / To be forgiven"))),
            ),
        )
        val scheme = androidx.compose.material3.lightColorScheme()
        val accent = tech.dukedigital.linewise.ui.theme.Highlight(scheme.primaryContainer, scheme.onPrimaryContainer, scheme.primary)
        val looks = mapOf(
            danvers.id to tech.dukedigital.linewise.ui.theme.CharacterLook(danvers, androidx.compose.ui.graphics.Color(0xFF8E4A00), null),
            utterson.id to tech.dukedigital.linewise.ui.theme.CharacterLook(utterson, androidx.compose.ui.graphics.Color(0xFF00658E), null),
            jekyll.id to tech.dukedigital.linewise.ui.theme.CharacterLook(jekyll, androidx.compose.ui.graphics.Color(0xFF6A3FA0), null),
            emma.id to tech.dukedigital.linewise.ui.theme.CharacterLook(emma.copy(isMine = true), scheme.primary, accent),
        )
        for ((name, width) in listOf("lanes-phone" to 412, "lanes-tablet" to 840)) {
            render(name, ThemeSettings(), widthDp = width, heightDp = 640) {
                androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.padding(16.dp)) {
                    tech.dukedigital.linewise.ui.reader.LaneBlock(
                        block,
                        speakers = { l -> l.speaker.members.mapNotNull { looks[it] } },
                        maskOf = { l -> if (emma.id in l.speaker.members) tech.dukedigital.linewise.rehearsal.RehearsalPlan.mask(l.text, tech.dukedigital.linewise.rehearsal.MaskLevel.FIRST_LETTERS) else null },
                    )
                }
            }
            assertTrue(File(out, "$name.png").length() > 0)
        }
    }
}
