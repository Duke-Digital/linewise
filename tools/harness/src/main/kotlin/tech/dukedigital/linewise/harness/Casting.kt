package tech.dukedigital.linewise.harness

import tech.dukedigital.linewise.model.allLines
import tech.dukedigital.linewise.voices.VoiceCasting

/** `harness voices <fixture>`: the automatic natural voices for a script's cast, and who each character clashes with. */
object Casting {
    fun run(f: Fixture, trace: String? = null) {
        val r = Render.import(f)
        val cast = r.characters
        val got = VoiceCasting.cast(cast, r.items)
        val close = VoiceCasting.closeness(r.items)
        val genders = VoiceCasting.genders(cast, r.items)
        val names = cast.associate { it.id to it.name }
        val lines = r.items.allLines().flatMap { it.speaker.members }.groupingBy { it }.eachCount()
        println("${r.title}: ${cast.size} characters")
        if (trace != null) {
            val who = cast.first { it.name.equals(trace, ignoreCase = true) }
            println("${who.name}: description=${who.description}")
            VoiceCasting.pronounVotes(cast, r.items) { c, context -> if (c == who.id) println("  vote: $context") }
        }
        for (c in cast.sortedByDescending { lines[it.id] ?: 0 }) {
            val v = got.getValue(c.id)
            val partners = close[c.id].orEmpty().entries.sortedByDescending { it.value }.take(4)
            val clashes = partners.filter { got[it.key] == v }
            println("  %-18s %4d lines  %-6s %-6s %s  %-6s partners: %s%s".format(
                c.name.take(18), lines[c.id] ?: 0, v.voice.name, v.voice.code, "%.2f".format(v.pitch),
                genders[c.id]?.name ?: "-",
                partners.joinToString { "${names[it.key]}(${it.value})" },
                if (clashes.isEmpty()) "" else "  SAME AS " + clashes.joinToString { names[it.key] ?: "?" },
            ))
        }
    }
}
