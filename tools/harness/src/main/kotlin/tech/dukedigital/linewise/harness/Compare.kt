package tech.dukedigital.linewise.harness

import tech.dukedigital.linewise.importer.ImportResult
import tech.dukedigital.linewise.model.allLines

/**
 * Compares two imports of the same show, typically a scan against a text-layer version, to find what OCR
 * breaks. Lines are paired by their words, not by position, because scans can have pages out of order and
 * neither version is guaranteed complete. Prints counts and character names, plus a few short line excerpts
 * for eyeballing (local output only; nothing here is committed).
 */
object Compare {
    private data class L(val speaker: String, val text: String, val page: String, val words: Set<String>)

    private fun lines(r: ImportResult): List<L> = r.items.allLines().map { l ->
        val words = norm(l.text).split(' ').filter { it.length > 1 }.toSet()
        L(Render.speakerName(r, l.speaker), l.text, l.import.source.firstOrNull()?.page ?: "?", words)
    }.toList()

    private fun norm(s: String) = s.lowercase().replace(Regex("[^a-z0-9' ]"), " ").replace(Regex("\\s+"), " ").trim()

    fun run(a: Fixture, b: Fixture, show: Int = 15) {
        val ra = Render.import(a); val rb = Render.import(b)
        val la = lines(ra); val lb = lines(rb)

        val pairA = HashMap<Int, Int>(); val usedB = HashSet<Int>()
        // Identical text first, in order (short lines such as "Frog!" included).
        val exact = HashMap<String, ArrayDeque<Int>>()
        lb.forEachIndexed { j, l -> exact.getOrPut(norm(l.text)) { ArrayDeque() }.addLast(j) }
        la.forEachIndexed { i, l -> exact[norm(l.text)]?.removeFirstOrNull()?.let { j -> pairA[i] = j; usedB += j } }

        // Then the closest remaining line by shared words (Jaccard), found through the rarer words of b.
        val index = HashMap<String, MutableList<Int>>()
        lb.forEachIndexed { i, l -> l.words.forEach { w -> index.getOrPut(w) { mutableListOf() } += i } }
        val candidates = la.indices.filter { it !in pairA }.flatMap { i ->
            val l = la[i]
            val near = HashSet<Int>()
            for (w in l.words) index[w]?.let { list -> if (list.size < 40) near += list }
            near.filter { it !in usedB }.map { j ->
                val shared = l.words.count { it in lb[j].words }
                Triple(i, j, shared.toDouble() / (l.words.size + lb[j].words.size - shared))
            }
        }.filter { it.third >= 0.6 }.sortedByDescending { it.third }
        for ((i, j, _) in candidates) if (i !in pairA && j !in usedB) { pairA[i] = j; usedB += j }

        val shortA = la.indices.count { it !in pairA && la[it].words.size < 3 }
        val agree = pairA.count { (i, j) -> same(la[i].speaker, lb[j].speaker) }
        println("${a.key}: ${la.size} lines   ${b.key}: ${lb.size} lines")
        println("paired %d (%.0f%% of %s, %.0f%% of %s); %d unpaired lines in %s are too short to match by words".format(
            pairA.size, 100.0 * pairA.size / la.size.coerceAtLeast(1), a.key, 100.0 * pairA.size / lb.size.coerceAtLeast(1), b.key, shortA, a.key))
        println("speaker agrees on %d of %d paired lines (%.1f%%)".format(agree, pairA.size, 100.0 * agree / pairA.size.coerceAtLeast(1)))

        val confusions = pairA.filter { (i, j) -> !same(la[i].speaker, lb[j].speaker) }
            .map { (i, j) -> la[i].speaker to lb[j].speaker }.groupingBy { it }.eachCount()
            .entries.sortedByDescending { it.value }
        println("\nspeaker confusions (${a.key} -> ${b.key}):")
        confusions.take(20).forEach { (p, n) -> println("  %4d  %s -> %s".format(n, p.first, p.second)) }
        if (show > 0) {
            println("\nfirst confusions:")
            pairA.entries.sortedBy { it.key }.filter { (i, j) -> !same(la[i].speaker, lb[j].speaker) }.take(show).forEach { (i, j) ->
                println("  [${la[i].page}|${lb[j].page}] ${la[i].speaker.take(30)} / ${lb[j].speaker.take(30)}: ${la[i].text.take(60).replace("\n", " ")}")
            }
        }

        val namesA = ra.characters.map { it.name }.toSet(); val namesB = rb.characters.map { it.name }.toSet()
        println("\ncharacters only in ${a.key}: ${(namesA - namesB).sorted()}")
        println("characters only in ${b.key}: ${(namesB - namesA).sorted()}")

        fun pagesOf(ls: List<L>, idx: Collection<Int>) = idx.groupingBy { ls[it].page }.eachCount().entries.sortedByDescending { it.value }.take(12).joinToString { "p${it.key}×${it.value}" }
        val unA = la.indices.filter { it !in pairA && la[it].words.size >= 3 }
        val unB = lb.indices.filter { it !in usedB && lb[it].words.size >= 3 }
        println("\nunpaired in ${a.key}: ${unA.size}  (${pagesOf(la, unA)})")
        println("unpaired in ${b.key}: ${unB.size}  (${pagesOf(lb, unB)})")
        if (show > 0) {
            println("\nfirst unpaired in ${a.key}:")
            unA.take(show).forEach { println("  [${la[it].page}] ${la[it].speaker}: ${la[it].text.take(80)}") }
            println("first unpaired in ${b.key}:")
            unB.take(show).forEach { println("  [${lb[it].page}] ${lb[it].speaker}: ${lb[it].text.take(80)}") }
        }
    }

    private fun same(x: String, y: String) = x.split('+').toSet() == y.split('+').toSet()
}
