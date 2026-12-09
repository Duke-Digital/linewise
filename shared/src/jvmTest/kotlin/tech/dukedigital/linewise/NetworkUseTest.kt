package tech.dukedigital.linewise

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The internet permission exists only for user-started voice-model downloads, and no other code path
 * opens a network connection. This scans the app's own source (not tests or the desktop-only tools) for network APIs
 * and allows them in one file only.
 */
class NetworkUseTest {
    private val root = File("..").canonicalFile
    private val allowed = setOf("androidApp/src/main/kotlin/tech/dukedigital/linewise/AndroidModelStore.kt")
    private val network = Regex("""\bjava\.net\.(URL|Socket|HttpURLConnection|URI\.toURL)|\bjavax\.net\.|HttpsURLConnection|HttpURLConnection|openConnection\(|\bSocket\(|okhttp|io\.ktor|WebView|DownloadManager""")

    @Test fun onlyTheModelDownloadUsesTheNetwork() {
        val shipped = listOf("androidApp/src/main", "shared/src/commonMain", "shared/src/androidMain")
            .map { File(root, it) }
            .flatMap { dir -> dir.walk().filter { it.isFile && it.extension == "kt" }.toList() }
        assertTrue(shipped.size > 50, "found the source: ${shipped.size} files under $root")
        val offenders = shipped.filter { network.containsMatchIn(it.readText()) }
            .map { it.relativeTo(root).path }
            .filter { it !in allowed }
        assertEquals(emptyList(), offenders, "network APIs outside the model download")
        assertTrue(allowed.all { network.containsMatchIn(File(root, it).readText()) }, "the check still sees the download code")
    }
}
