package tech.dukedigital.linewise

import android.content.Context
import android.net.ConnectivityManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import tech.dukedigital.linewise.voices.ModelDisk
import tech.dukedigital.linewise.voices.ModelDownloader
import tech.dukedigital.linewise.voices.ModelHttp
import tech.dukedigital.linewise.voices.ModelSpec
import java.io.File
import java.io.InputStream
import java.net.URL
import java.security.MessageDigest
import java.util.zip.ZipInputStream
import javax.net.ssl.HttpsURLConnection

/**
 * The only network code in the app (a test checks no other file opens a connection). HTTPS only, to
 * the allow-listed hosts only (checked again here), and redirects are not followed, so a file cannot be fetched from
 * anywhere else. The request carries no identifying header beyond a generic user agent.
 */
class AndroidModelHttp : ModelHttp {
    override suspend fun get(url: String, from: Long, onStatus: (Int) -> Unit, onBytes: suspend (ByteArray, Int) -> Unit): Int =
        withContext(Dispatchers.IO) {
            check(ModelDownloader.hostAllowed(url)) { "Host not allowed: $url" }
            val conn = URL(url).openConnection() as HttpsURLConnection
            try {
                conn.instanceFollowRedirects = false
                conn.connectTimeout = 15_000
                conn.readTimeout = 30_000
                conn.useCaches = false
                conn.setRequestProperty("User-Agent", "Linewise")
                // The model files are already compressed; a proxy that gzips them would also break ranges.
                conn.setRequestProperty("Accept-Encoding", "identity")
                if (from > 0) conn.setRequestProperty("Range", "bytes=$from-")
                val status = conn.responseCode
                onStatus(status)
                if (status == 200 || status == 206) {
                    conn.inputStream.use { input ->
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val n = input.read(buf)
                            if (n < 0) break
                            if (n > 0) onBytes(buf, n)
                        }
                    }
                }
                status
            } finally {
                conn.disconnect()
            }
        }
}

/** The model's files under files/models/: `<id>.partial/` while it downloads, `<id>/` once checked and installed. */
class AndroidModelDisk(context: Context, spec: ModelSpec) : ModelDisk {
    private val storage = context.getSystemService(android.os.storage.StorageManager::class.java)
    private val root = File(context.filesDir, "models")
    val installedDir = File(root, spec.id)
    private val staging = File(root, spec.id + ".partial")

    private fun staged(name: String) = File(staging, name)

    override fun stagedSize(name: String) = staged(name).length()
    override fun append(name: String, bytes: ByteArray, count: Int) {
        staging.mkdirs()
        java.io.FileOutputStream(staged(name), true).use { it.write(bytes, 0, count) }
    }
    override fun clearStaged(name: String) { staged(name).delete() }
    override fun stagedSha256(name: String): String {
        val md = MessageDigest.getInstance("SHA-256")
        staged(name).inputStream().use { input ->
            val buf = ByteArray(256 * 1024)
            while (true) { val n = input.read(buf); if (n < 0) break; md.update(buf, 0, n) }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }
    override fun install() {
        installedDir.deleteRecursively()
        check(staging.renameTo(installedDir)) { "Could not move the model into place" }
    }
    override fun installed() = installedDir.isDirectory
    override fun installedBytes() = installedDir.listFiles()?.sumOf { it.length() } ?: 0
    override fun removeStaging() { staging.deleteRecursively() }
    override fun removeInstalled() { installedDir.deleteRecursively() }
    /** Counts cached data the system would clear to make room, unlike File.usableSpace. */
    override fun freeBytes() = storage.getAllocatableBytes(storage.getUuidForPath(root.apply { mkdirs() }))

    /** Copies the model's files out of a zip (side-loading), by file name wherever they sit in it. Others are skipped. */
    fun stageFromZip(input: InputStream, names: Set<String>) {
        removeStaging()
        staging.mkdirs()
        ZipInputStream(input.buffered()).use { zip ->
            while (true) {
                val e = zip.nextEntry ?: break
                val name = e.name.substringAfterLast('/')
                if (!e.isDirectory && name in names) staged(name).outputStream().use { zip.copyTo(it) }
            }
        }
    }
}

/** True when the connection in use costs money by the megabyte (mobile data, a metered hotspot). */
fun onMeteredNetwork(context: Context): Boolean =
    context.getSystemService(ConnectivityManager::class.java)?.isActiveNetworkMetered ?: false
