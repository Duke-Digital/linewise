package tech.dukedigital.linewise.ui

/**
 * Text as searches compare it: lower case, without accents or curly quotes, so "Les Misérables" is found by
 * "miserables". Folded one character at a time, so a match's place in the folded text is its place in the original.
 */
object TextFold {
    fun char(c: Char): Char = when (val l = c.lowercaseChar()) {
        in "àáâãäå" -> 'a'; 'ç' -> 'c'; in "èéêë" -> 'e'; in "ìíîï" -> 'i'; 'ñ' -> 'n'
        in "òóôõöø" -> 'o'; in "ùúûü" -> 'u'; in "ýÿ" -> 'y'; '’', '‘' -> '\''; '“', '”' -> '"'
        else -> l
    }

    fun of(s: String): String = buildString(s.length) { for (c in s) append(char(c)) }
}
