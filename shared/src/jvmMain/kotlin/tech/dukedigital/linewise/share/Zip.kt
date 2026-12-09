package tech.dukedigital.linewise.share

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

actual object Zip {
    actual fun write(entries: List<Pair<String, ByteArray>>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z ->
            for ((name, bytes) in entries) {
                z.putNextEntry(ZipEntry(name))
                z.write(bytes)
                z.closeEntry()
            }
        }
        return out.toByteArray()
    }

    actual fun read(bytes: ByteArray, maxEntryBytes: Long): Map<String, ByteArray>? = runCatching {
        val found = LinkedHashMap<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { z ->
            while (true) {
                val e = z.nextEntry ?: break
                val out = ByteArrayOutputStream()
                val buf = ByteArray(64 * 1024)
                var total = 0L
                while (true) {
                    val n = z.read(buf)
                    if (n < 0) break
                    total += n
                    // A file that expands far beyond any script is not a package (a zip bomb, or the wrong file).
                    if (total > maxEntryBytes) return null
                    out.write(buf, 0, n)
                }
                found[e.name] = out.toByteArray()
            }
        }
        found
    }.getOrNull()
}
