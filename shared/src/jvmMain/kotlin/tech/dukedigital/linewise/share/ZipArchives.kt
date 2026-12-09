package tech.dukedigital.linewise.share

import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

// Kept the same as androidMain's copy: the JVM and Android both use java.util.zip.

/** Writes a zip to [out], closing it at the end. */
class ZipArchiveWriter(out: OutputStream) : ArchiveWriter {
    private val zip = ZipOutputStream(out.buffered())

    override fun put(name: String, bytes: ByteArray) {
        zip.putNextEntry(ZipEntry(name))
        zip.write(bytes)
        zip.closeEntry()
    }

    override fun putFile(name: String, path: String): Boolean {
        val f = File(path)
        if (!f.isFile) return false
        zip.putNextEntry(ZipEntry(name))
        f.inputStream().use { it.copyTo(zip, 64 * 1024) }
        zip.closeEntry()
        return true
    }

    override fun close() = zip.close()
}

/** Reads a zip from [input], closing it at the end. */
class ZipArchiveReader(input: InputStream) : ArchiveReader {
    private val zip = ZipInputStream(input.buffered())

    override fun next(): String? = runCatching { zip.nextEntry?.name }.getOrNull()

    override fun read(max: Long): ByteArray? {
        val out = java.io.ByteArrayOutputStream()
        return if (copy(out, max)) out.toByteArray() else null
    }

    override fun copyTo(path: String, max: Long): Boolean {
        val f = File(path)
        f.parentFile?.mkdirs()
        val ok = runCatching { f.outputStream().use { copy(it, max) } }.getOrDefault(false)
        if (!ok) f.delete()
        return ok
    }

    private fun copy(out: OutputStream, max: Long): Boolean {
        val buf = ByteArray(64 * 1024)
        var total = 0L
        while (true) {
            val n = zip.read(buf)
            if (n < 0) return true
            total += n
            if (total > max) return false
            out.write(buf, 0, n)
        }
    }

    override fun close() = zip.close()

    companion object {
        /** The first entry's name, or null when [input] is not a zip; reads only as far as that entry's header. */
        fun firstEntryName(input: InputStream): String? = runCatching { ZipInputStream(input).nextEntry?.name }.getOrNull()
    }
}
