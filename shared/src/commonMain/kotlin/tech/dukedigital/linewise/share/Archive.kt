package tech.dukedigital.linewise.share

/**
 * A zip written entry by entry straight to its destination: a backup with its PDFs can be far
 * larger than a share package, so it never sits whole in memory. The JVM and Android both use java.util.zip.
 */
interface ArchiveWriter {
    fun put(name: String, bytes: ByteArray)
    /** Copies the file at [path] in as [name]; false, and nothing written, when it is not there. */
    fun putFile(name: String, path: String): Boolean
    /** Finishes the zip and closes the destination. */
    fun close()
}

/** A zip read entry by entry, in the order it was written. */
interface ArchiveReader {
    /** Moves to the next entry and returns its name; null at the end, or when the file is not a readable zip. */
    fun next(): String?
    /** The current entry's bytes; null when it is larger than [max]. */
    fun read(max: Long): ByteArray?
    /** Writes the current entry to [path]; false (and the file removed) when it is larger than [max] or cannot be written. */
    fun copyTo(path: String, max: Long): Boolean
    fun close()
}
