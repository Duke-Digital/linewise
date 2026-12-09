package tech.dukedigital.linewise.harness

import tech.dukedigital.linewise.importer.PageKind
import java.io.File

private const val USAGE = """Usage: harness <command> [args]
  extract <fixture|all>          Extract word boxes (cached in the fixtures folder) and summarise pages
  words <fixture> <pages>        Print raw words for pages, for example 3-5
  parse <fixture> [pages]        Import and print the summary, plus items starting on the given pages
  golden <fixture|all> [--update] Score hand labels and diff the summary against the committed golden
  reimport <fixture|all>         Import twice and re-import: every item should line up with itself
  package <fixture|all>          Share as a package and open it as a second copy: the copy must match
  image <fixture> <page> <out.png> Render a page (file page number) to a PNG, for labelling by eye
  prep <fixture> <page> <out.png> [x0,y0,x1,y1] Render at 300 dpi and run the OCR image preparation (as on the phone)
  types <fixture|pdf> [pages]    Page typing from images: size, spread, staff lines and staves per page
  spread <fixture> <pages> <out.pdf> Test PDF of two-up spreads: pairs of pages side by side, plus the pages alone
  numbers <fixture>              Printed page numbers as read, and the page-order check
  compare <a> <b> [n]            Pair the lines of two imports of one show by text (scan vs text layer);
                                 speaker agreement, confusions, unpaired lines (n excerpts, default 15)
  transcribe <wav...>            Run the speech model over 16-bit mono WAV files: text, word times, speed
  voices <fixture> [name]        Automatic natural voices for the cast, with each character's closest partners;
                                 a name lists the script's pronouns counted for that character
  match <wav> <line> [loose|normal|strict] Play a recording against a line's text: when it would pass, or how far it got"""

fun main(argv: Array<String>) {
    // --suggested: import fixtures a second time with their pages in the proposed order.
    Render.suggestedOrder = "--suggested" in argv
    val args = argv.filter { it != "--suggested" }.toTypedArray()
    when (args.getOrNull(0)) {
        "extract" -> extract(args.getOrNull(1) ?: "all")
        "words" -> words(Fixture.byKey(args[1]), parsePages(args[2]))
        "parse" -> Render.parse(Fixture.byKey(args[1]), args.getOrNull(2)?.let(::parsePages))
        "cues" -> Render.cues(Fixture.byKey(args[1]), parsePages(args[2]))
        "golden" -> {
            val which = args.getOrNull(1) ?: "all"
            val list = if (which == "all") Fixture.entries.filter { Golden.labels(it) != null || Golden.expected(it) != null } else listOf(Fixture.byKey(which))
            list.forEach { Golden.run(it, update = "--update" in args) }
        }
        "reimport" -> {
            val which = args.getOrNull(1) ?: "all"
            val list = if (which == "all") Fixture.entries.filter { Golden.expected(it) != null } else listOf(Fixture.byKey(which))
            list.forEach(::reimport)
        }
        "image" -> {
            val f = Fixture.byKey(args[1])
            org.apache.pdfbox.Loader.loadPDF(FixtureStore.pdf(f)).use { doc ->
                val img = org.apache.pdfbox.rendering.PDFRenderer(doc).renderImageWithDPI(args[2].toInt() - 1, 110f, org.apache.pdfbox.rendering.ImageType.GRAY)
                javax.imageio.ImageIO.write(img, "png", java.io.File(args[3]))
            }
        }
        "prep" -> {
            val f = Fixture.byKey(args[1])
            org.apache.pdfbox.Loader.loadPDF(FixtureStore.pdf(f)).use { doc ->
                val img = org.apache.pdfbox.rendering.PDFRenderer(doc).renderImageWithDPI(args[2].toInt() - 1, 300f, org.apache.pdfbox.rendering.ImageType.GRAY)
                val raster = img.raster
                val bytes = ByteArray(img.width * img.height)
                for (y in 0 until img.height) for (x in 0 until img.width) bytes[y * img.width + x] = raster.getSample(x, y, 0).toByte()
                val t0 = System.currentTimeMillis()
                val clean = tech.dukedigital.linewise.importer.PageImage.normalise(tech.dukedigital.linewise.importer.GrayImage(img.width, img.height, bytes))
                val inverted = tech.dukedigital.linewise.importer.PageImage.invertDarkBands(clean)
                if (System.getenv("PREP_ROWS") != null) {
                    val (r0, r1) = System.getenv("PREP_ROWS").split('-').map { it.toInt() }
                    for (y in r0..r1) {
                        var a = 0; var b = 0
                        for (x in 0 until img.width) { if (clean[x, y] < 128) a++; if (inverted[x, y] < 128) b++ }
                        println("row $y ink before ${100 * a / img.width}% after ${100 * b / img.width}%")
                    }
                }
                val skew = tech.dukedigital.linewise.importer.PageImage.skewDegrees(inverted)
                println("${img.width}x${img.height} skew $skew, bars inverted: ${inverted !== clean}, ${System.currentTimeMillis() - t0}ms")
                val out = java.awt.image.BufferedImage(img.width, img.height, java.awt.image.BufferedImage.TYPE_BYTE_GRAY)
                for (y in 0 until img.height) for (x in 0 until img.width) out.raster.setSample(x, y, 0, inverted[x, y])
                // Optional crop "x0,y0,x1,y1" in pixels, for a close look.
                val crop = args.getOrNull(4)?.split(',')?.map { it.trim().toInt() }
                val img2 = if (crop != null) out.getSubimage(crop[0], crop[1], crop[2] - crop[0], crop[3] - crop[1]) else out
                javax.imageio.ImageIO.write(img2, "png", java.io.File(args[3]))
            }
        }
        "types" -> Types.run(args[1], args.getOrNull(2)?.let(::parsePages))
        "spread" -> Types.spread(Fixture.byKey(args[1]), parsePages(args[2]), File(args[3]))
        "numbers" -> {
            // Printed page number per file page, as the importer reads them, and the order check.
            val f = Fixture.byKey(args[1])
            val doc = FixtureStore.words(f)
            val textPages = doc.pages.filter { it.kind == tech.dukedigital.linewise.importer.PageKind.TEXT || it.kind == tech.dukedigital.linewise.importer.PageKind.OCR }
            val fr = tech.dukedigital.linewise.importer.Furniture.remove(textPages.map { tech.dukedigital.linewise.importer.Layout.lines(it) })
            println(doc.pages.joinToString(" ") { "${it.id}:${fr.printedNumbers[it.id] ?: "-"}" })
            val r = tech.dukedigital.linewise.importer.PageOrder.check(doc.pages.map { it.id }, fr.printedNumbers)
            println("reordered=${r.reordered} missing=${r.missingNumbers} duplicates=${r.duplicateNumbers}")
            if (r.reordered) println("proposed: " + r.proposed.joinToString(" "))
            val full = tech.dukedigital.linewise.importer.ScriptImporter().import(doc)
            val entry = full.review.filterIsInstance<tech.dukedigital.linewise.importer.ReviewEntry.PageOrderIssue>().firstOrNull()
            println("full import: " + (entry?.report?.let { "reordered=${it.reordered} missing=${it.missingNumbers}" } ?: "no page-order entry"))
        }
        "labels" -> ScreenplayLabels.run(args[1], args.getOrNull(2) == "-v")
        "compare" -> Compare.run(Fixture.byKey(args[1]), Fixture.byKey(args[2]), args.getOrNull(3)?.toInt() ?: 15)
        "transcribe" -> Transcribe.run(args.drop(1).map(::File))
        "tts" -> Tts.run(args.drop(1))
        "recordings" -> Recordings.run(File(args[1]), tech.dukedigital.linewise.speech.Strictness.valueOf((args.getOrNull(2) ?: "normal").uppercase()))
        "voices" -> Casting.run(Fixture.byKey(args[1]), args.getOrNull(2))
        "package" -> (if (args.getOrNull(1) in listOf(null, "all")) Fixture.entries.filter { FixtureStore.pdf(it).isFile && (!it.scanned || FixtureStore.captured(it)) } else listOf(Fixture.byKey(args[1]))).forEach { PackageCheck.run(it) }
        "match" -> MatchLine.run(File(args[1]), args[2], tech.dukedigital.linewise.speech.Strictness.valueOf((args.getOrNull(3) ?: "normal").uppercase()))
        else -> println(USAGE)
    }
}

fun parsePages(spec: String): IntRange {
    val parts = spec.split("-").map { it.trim().toInt() }
    return parts.first()..parts.last()
}

private fun extract(which: String) {
    val list = if (which == "all") Fixture.entries.filter { !it.scanned || FixtureStore.captured(it) } else listOf(Fixture.byKey(which))
    for (f in list) {
        val t0 = System.currentTimeMillis()
        val doc = FixtureStore.words(f)
        val kinds = doc.pages.groupingBy { it.kind }.eachCount()
        val words = doc.pages.sumOf { it.words.size }
        val italic = doc.pages.sumOf { p -> p.words.count { it.italic == true } }
        println(
            "%-22s pages=%3d text=%3d ocr=%3d blank=%3d words=%6d italic=%5d  %dms".format(
                f.key, doc.pages.size, kinds[PageKind.TEXT] ?: 0, kinds[PageKind.OCR] ?: 0, kinds[PageKind.BLANK] ?: 0,
                words, italic, System.currentTimeMillis() - t0,
            ),
        )
    }
}

private fun words(f: Fixture, pages: IntRange) {
    val doc = FixtureStore.words(f)
    for (p in doc.pages.filter { it.fileIndex + 1 in pages }) {
        println("=== page ${p.id} (${p.kind}, aspect ${"%.2f".format(p.aspect)})")
        // Naive rows by rounded baseline, for eyeballing only. The real layout stage lives in shared code.
        p.words.groupBy { (it.y1 / 4).toInt() }.toSortedMap().forEach { (_, ws) ->
            val row = ws.sortedBy { it.x0 }
            val style = row.map { (if (it.italic == true) "i" else "") + (if (it.bold == true) "b" else "") }.distinct()
            println("y=%5.1f x=%5.1f %-4s %s".format(row.first().y1, row.first().x0, style.joinToString(","), row.joinToString(" ") { it.text }))
        }
    }
}

/**
 * Re-imports a fixture over its own first import. Every item should line up, keep its ID and come out
 * unchanged; anything else means the alignment would lose a user's edits on a real re-import.
 */
private fun reimport(f: Fixture) {
    val words = FixtureStore.words(f)
    val first = tech.dukedigital.linewise.importer.ScriptImporter(tech.dukedigital.linewise.model.IdGenerator.sequential("a")).import(words)
    val old = tech.dukedigital.linewise.edit.ScriptDocument(
        first.items.mapIndexed { i, it -> tech.dukedigital.linewise.edit.Placed(i.toDouble(), it) },
        first.characters.mapIndexed { i, c -> tech.dukedigital.linewise.edit.PlacedCharacter(i.toLong(), c) },
        first.groups.mapIndexed { i, g -> tech.dukedigital.linewise.edit.PlacedGroup(i.toLong(), g) },
    )
    val t0 = System.currentTimeMillis()
    val second = tech.dukedigital.linewise.importer.ScriptImporter(tech.dukedigital.linewise.model.IdGenerator.sequential("b")).import(words)
    val plan = tech.dukedigital.linewise.importer.Reimport.plan(old, second)
    val t1 = first.items.map { tech.dukedigital.linewise.edit.Editor.textOf(it) }
    val t2 = second.items.map { tech.dukedigital.linewise.edit.Editor.textOf(it) }
    if (t1 != t2) println("    importer is not deterministic: " + t1.indices.count { t1.getOrNull(it) != t2.getOrNull(it) } + " items differ")
    val ms = System.currentTimeMillis() - t0
    val after = old.apply(plan.edit)
    val same = after.items.map { it.item } == old.items.map { it.item }
    println("%-22s items=%4d matched=%4d unchanged=%-5s characters %d->%d  %dms".format(
        f.key, old.items.size, plan.stats.matched, same, old.characters.size, after.characters.size, ms))
    if (!same) {
        val ids = after.items.map { it.item.id }.toSet()
        val byId = after.items.associate { it.item.id to it.item }
        old.items.map { it.item }.filter { o -> byId[o.id]?.let { it != o } == true }.take(5).forEach { o ->
            println("    changed: $o")
            println("         to: ${byId[o.id]}")
        }
        old.items.filter { it.item.id !in ids }.take(10).forEach {
            println("    lost: " + it.item::class.simpleName + " '" + tech.dukedigital.linewise.edit.Editor.textOf(it.item).take(70).replace("\n", " | ") + "'")
        }
    }
}
