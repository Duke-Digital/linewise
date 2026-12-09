package tech.dukedigital.linewise.voices

import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class ModelDownloaderTest {
    /** A stand-in for SHA-256 that both fakes agree on. */
    private fun hash(b: ByteArray) = b.contentHashCode().toString(16) + ":" + b.size

    private val contents = mapOf(
        "a.json" to ByteArray(10) { it.toByte() },
        "b.onnx" to ByteArray(300) { (it * 7).toByte() },
        "c.bin" to ByteArray(50) { (it * 3).toByte() },
    )
    private val spec = ModelSpec("test-model", "Test", "https://models.dukedigital.tech/test-model/",
        contents.map { (p, b) -> ModelFile(p, b.size.toLong(), hash(b)) })

    private inner class FakeDisk(var free: Long = Long.MAX_VALUE) : ModelDisk {
        val staged = linkedMapOf<String, ByteArray>()
        var installedFiles: Map<String, ByteArray>? = null
        override fun stagedSize(name: String) = (staged[name]?.size ?: 0).toLong()
        override fun append(name: String, bytes: ByteArray, count: Int) { staged[name] = (staged[name] ?: ByteArray(0)) + bytes.copyOf(count) }
        override fun clearStaged(name: String) { staged.remove(name) }
        override fun stagedSha256(name: String) = hash(staged[name] ?: ByteArray(0))
        override fun install() { installedFiles = staged.toMap(); staged.clear() }
        override fun installed() = installedFiles != null
        override fun installedBytes() = installedFiles?.values?.sumOf { it.size.toLong() } ?: 0
        override fun removeStaging() = staged.clear()
        override fun removeInstalled() { installedFiles = null }
        override fun freeBytes() = free
    }

    /** Serves [files] in 16-byte pieces. Can drop the connection after [failAfter] bytes, or ignore ranges. */
    private class FakeHttp(val files: MutableMap<String, ByteArray>) : ModelHttp {
        var failAfter = Int.MAX_VALUE
        var ignoreRange = false
        val requests = mutableListOf<Pair<String, Long>>()
        private var sent = 0
        override suspend fun get(url: String, from: Long, onStatus: (Int) -> Unit, onBytes: suspend (ByteArray, Int) -> Unit): Int {
            val name = url.substringAfterLast('/')
            requests += name to from
            val body = files.getValue(name)
            if (from >= body.size && !ignoreRange) { onStatus(416); return 416 }
            val start = if (ignoreRange) 0 else from.toInt()
            val status = if (ignoreRange || from == 0L) 200 else 206
            onStatus(status)
            var i = start
            while (i < body.size) {
                if (sent >= failAfter) throw Exception("connection reset")
                val n = minOf(16, body.size - i)
                onBytes(body.copyOfRange(i, i + n), n)
                i += n; sent += n
            }
            return status
        }
    }

    private fun TestScope.downloader(http: FakeHttp, disk: FakeDisk = FakeDisk()) = ModelDownloader(spec, http, disk, this)

    @Test fun downloadsChecksAndInstalls() = runTest {
        val disk = FakeDisk()
        val http = FakeHttp(contents.toMutableMap())
        val d = downloader(http, disk)
        assertEquals(ModelState.NotInstalled, d.state.value)
        d.download(); advanceUntilIdle()
        assertEquals(ModelState.Installed(360), d.state.value)
        assertEquals(contents.keys, disk.installedFiles!!.keys)
        assertEquals(listOf("a.json" to 0L, "b.onnx" to 0L, "c.bin" to 0L), http.requests)
    }

    @Test fun aDroppedConnectionResumesWhereItStopped() = runTest {
        val disk = FakeDisk()
        val http = FakeHttp(contents.toMutableMap()).apply { failAfter = 100 }
        val d = downloader(http, disk)
        d.download(); advanceUntilIdle()
        val failed = assertIs<ModelState.Failed>(d.state.value)
        assertEquals(ModelState.Reason.NETWORK, failed.reason)
        assertEquals(10 + 96L, failed.done) // a.json, then six pieces of b.onnx
        http.failAfter = Int.MAX_VALUE
        d.download(); advanceUntilIdle()
        assertEquals(ModelState.Installed(360), d.state.value)
        assertTrue("b.onnx" to 96L in http.requests, "resumed from byte 96: ${http.requests}")
    }

    @Test fun aServerThatIgnoresTheRangeStartsTheFileOver() = runTest {
        val disk = FakeDisk()
        val http = FakeHttp(contents.toMutableMap()).apply { failAfter = 100 }
        val d = downloader(http, disk)
        d.download(); advanceUntilIdle()
        http.failAfter = Int.MAX_VALUE; http.ignoreRange = true
        d.download(); advanceUntilIdle()
        assertEquals(ModelState.Installed(360), d.state.value)
        assertTrue(disk.installedFiles!!.getValue("b.onnx").contentEquals(contents.getValue("b.onnx")))
    }

    @Test fun aFileThatDoesNotMatchIsThrownAway() = runTest {
        val disk = FakeDisk()
        val served = contents.toMutableMap().apply { put("b.onnx", ByteArray(300) { 1 }) }
        val d = downloader(FakeHttp(served), disk)
        d.download(); advanceUntilIdle()
        assertEquals(ModelState.Reason.CHECKSUM, assertIs<ModelState.Failed>(d.state.value).reason)
        assertEquals(0, disk.stagedSize("b.onnx"))
        assertFalse(disk.installed())
        served["b.onnx"] = contents.getValue("b.onnx")
        d.download(); advanceUntilIdle()
        assertEquals(ModelState.Installed(360), d.state.value)
    }

    @Test fun pauseKeepsWhatArrivedAndCancelThrowsItAway() = runTest {
        val disk = FakeDisk()
        val http = FakeHttp(contents.toMutableMap()).apply { failAfter = 100 }
        val d = downloader(http, disk)
        d.download(); advanceUntilIdle()
        d.pause()
        // A fresh downloader (the app restarted) finds the part-download.
        assertEquals(ModelState.Paused(106, 360), downloader(http, disk).state.value)
        d.cancel()
        assertEquals(ModelState.NotInstalled, d.state.value)
        assertEquals(ModelState.NotInstalled, downloader(http, disk).state.value)
    }

    @Test fun notEnoughSpaceStopsBeforeDownloading() = runTest {
        val http = FakeHttp(contents.toMutableMap())
        val d = downloader(http, FakeDisk(free = 1000))
        d.download(); advanceUntilIdle()
        assertEquals(ModelState.Reason.STORAGE, assertIs<ModelState.Failed>(d.state.value).reason)
        assertTrue(http.requests.isEmpty())
    }

    @Test fun aSideLoadedCopyIsCheckedBeforeItIsInstalled() = runTest {
        val disk = FakeDisk()
        val d = downloader(FakeHttp(contents.toMutableMap()), disk)
        contents.forEach { (p, b) -> disk.append(p, if (p == "c.bin") ByteArray(50) else b, b.size) }
        d.installStaged()
        assertEquals(ModelState.Reason.WRONG_FILE, assertIs<ModelState.Failed>(d.state.value).reason)
        assertFalse(disk.installed())
        disk.append("c.bin", contents.getValue("c.bin"), 50)
        d.installStaged()
        assertEquals(ModelState.Installed(360), d.state.value)
        d.delete()
        assertEquals(ModelState.NotInstalled, d.state.value)
        assertFalse(disk.installed())
    }

    @Test fun onlyAllowedHostsOverHttps() {
        assertTrue(ModelDownloader.hostAllowed("https://models.dukedigital.tech/x/tts.json"))
        assertTrue(ModelDownloader.hostAllowed("https://MODELS.dukedigital.tech:443/x"))
        assertFalse(ModelDownloader.hostAllowed("http://models.dukedigital.tech/x"))
        assertFalse(ModelDownloader.hostAllowed("https://models.dukedigital.tech.example.com/x"))
        assertFalse(ModelDownloader.hostAllowed("https://models.dukedigital.tech@example.com/x"))
        assertFalse(ModelDownloader.hostAllowed("https://example.com/models.dukedigital.tech/"))
        assertTrue(ModelDownloader.hostAllowed(VoiceModels.SUPERTONIC.baseUrl))
    }
}
