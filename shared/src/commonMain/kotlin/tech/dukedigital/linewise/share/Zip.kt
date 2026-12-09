package tech.dukedigital.linewise.share

/** Zip files for share packages; the JVM and Android both use java.util.zip. */
expect object Zip {
    fun write(entries: List<Pair<String, ByteArray>>): ByteArray
    /** Every entry by name, or null when [bytes] is not a readable zip or an entry is larger than [maxEntryBytes]. */
    fun read(bytes: ByteArray, maxEntryBytes: Long): Map<String, ByteArray>?
}
