package tech.dukedigital.linewise.voices

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** One file of a downloadable voice model, pinned by size and SHA-256. */
data class ModelFile(val path: String, val size: Long, val sha256: String)

/** A downloadable voice model: where it comes from and exactly what it is made of. */
data class ModelSpec(val id: String, val name: String, val baseUrl: String, val files: List<ModelFile>) {
    val totalBytes: Long get() = files.sumOf { it.size }
}

object VoiceModels {
    /**
     * Supertonic 3, int8, as served by the model host. The list and hashes are the
     * host's manifest.json; a file that does not match is thrown away, so the host only has to be available.
     */
    val SUPERTONIC = ModelSpec(
        id = "supertonic-3-int8-2026-05-11",
        name = "Supertonic 3",
        baseUrl = "https://models.dukedigital.tech/supertonic-3-int8-2026-05-11/",
        files = listOf(
            ModelFile("tts.json", 8253, "42078d3aef1cd43ab43021f3c54f47d2d75ceb4e75f627f118890128b06a0d09"),
            ModelFile("unicode_indexer.bin", 262144, "8402ca48e5189a8950138580b0fff64db6f072f24ac07cd54ba8b2fbb9883b30"),
            ModelFile("voice.bin", 517168, "67d5209b0ee8ce6c74105ffbe12fe6a7628aea3b4ba2fcb308a4a67938a93ce8"),
            ModelFile("duration_predictor.int8.onnx", 3700147, "c3eb91414d5ff8a7a239b7fe9e34e7e2bf8a8140d8375ffb14718b1c639325db"),
            ModelFile("text_encoder.int8.onnx", 36416150, "c7befd5ea8c3119769e8a6c1486c4edc6a3bc8365c67621c881bbb774b9902ff"),
            ModelFile("vocoder.int8.onnx", 25991073, "e923d60f53f95eb1ce235f1dc33ec56d9c057823c96fa6f8acf98f32b0da6152"),
            ModelFile("vector_estimator.int8.onnx", 78400833, "20cd86fa5c6effedfda0e7cffe5b0569ca401c440a0c3a1d72bf39286c0db3fd"),
            // The weights' licence and its use restrictions travel with the model (shown in the app).
            ModelFile("LICENSE-weights", 15007, "0d944a9110fed9a9602d60e0423a272903e7bd21ab060490774efc77c2275e9f"),
            ModelFile("LICENSE-code", 1070, "0dfe0d0ba84416fe3879d9a34f4909d8d0137c78d1e95834177b0414ac096fa2"),
            ModelFile("NOTICE", 510, "0bd9d00be068b8110710afd15643450f16fb425b3f48904a2ff9e60ffb2bc44b"),
        ),
    )

    /**
     * The only hosts the app may download from. Anything else is refused before a connection
     * is opened, and redirects are not followed.
     */
    val ALLOWED_HOSTS = setOf("models.dukedigital.tech")
}

/** Where a voice model stands on this device. */
sealed interface ModelState {
    data object NotInstalled : ModelState
    data class Downloading(val done: Long, val total: Long) : ModelState
    /** Paused by the user, or left part-way (the app was closed): resumes where it stopped. */
    data class Paused(val done: Long, val total: Long) : ModelState
    data object Checking : ModelState
    data class Installed(val bytes: Long) : ModelState
    data class Failed(val reason: Reason, val done: Long, val total: Long) : ModelState

    enum class Reason {
        /** No connection, a timeout or a server error: trying again resumes. */
        NETWORK,
        /** A file did not match its hash: it was deleted, and trying again fetches it afresh. */
        CHECKSUM,
        /** Not enough free space for the rest of the model. */
        STORAGE,
        /** A side-loaded file was not a copy of this model. */
        WRONG_FILE,
    }
}

/** One HTTP GET from a byte offset. Implementations refuse redirects. */
interface ModelHttp {
    /**
     * Fetches [url] from byte [from] on. [onStatus] gets the status before any of the body: 206 when the range was
     * honoured, 200 when the whole file comes (the server ignored the range), 416 when [from] is past the end. The
     * body is then passed on in pieces. Returns the status.
     */
    suspend fun get(url: String, from: Long, onStatus: (Int) -> Unit, onBytes: suspend (ByteArray, Int) -> Unit): Int
}

/** The model's files on the device: a staging folder while downloading, then the installed folder. */
interface ModelDisk {
    /** Bytes of [name] in the staging folder so far; 0 when absent. */
    fun stagedSize(name: String): Long
    fun append(name: String, bytes: ByteArray, count: Int)
    fun clearStaged(name: String)
    fun stagedSha256(name: String): String
    /** Moves the staging folder into place as the installed model. */
    fun install()
    fun installed(): Boolean
    fun installedBytes(): Long
    fun removeStaging()
    fun removeInstalled()
    fun freeBytes(): Long
}

/**
 * Downloads, checks and installs one voice model. All the rules live here, against [ModelHttp]
 * and [ModelDisk], so they are tested without a network: files in order, each resumed from what is already on disk,
 * checked against its hash once complete, and the whole model moved into place only when every file matches.
 */
class ModelDownloader(
    val spec: ModelSpec,
    private val http: ModelHttp,
    private val disk: ModelDisk,
    private val scope: CoroutineScope,
    /** Starts in this state instead of reading the disk: for previews and screenshots only. */
    preview: ModelState? = null,
) {
    private val _state = MutableStateFlow(preview ?: initialState())
    val state: StateFlow<ModelState> = _state.asStateFlow()
    private var job: Job? = null

    private fun initialState(): ModelState {
        if (disk.installed()) return ModelState.Installed(disk.installedBytes())
        val done = staged()
        return if (done > 0) ModelState.Paused(done, spec.totalBytes) else ModelState.NotInstalled
    }

    private fun staged() = spec.files.sumOf { disk.stagedSize(it.path).coerceAtMost(it.size) }

    /** Starts or resumes the download. Does nothing while one runs or once installed. */
    fun download() {
        if (job?.isActive == true || _state.value is ModelState.Installed) return
        job = scope.launch { run() }
    }

    /** Stops, keeping what has arrived. */
    fun pause() {
        job?.cancel()
        job = null
        if (_state.value is ModelState.Downloading || _state.value is ModelState.Checking) _state.value = ModelState.Paused(staged(), spec.totalBytes)
    }

    /** Stops and throws away what has arrived. */
    fun cancel() {
        job?.cancel()
        job = null
        disk.removeStaging()
        if (_state.value !is ModelState.Installed) _state.value = ModelState.NotInstalled
    }

    fun delete() {
        job?.cancel()
        job = null
        disk.removeStaging()
        disk.removeInstalled()
        _state.value = ModelState.NotInstalled
    }

    /**
     * Checks files already placed in the staging folder (a side-loaded copy) and installs them if all match. Files
     * that do not match are removed; the state says so.
     */
    suspend fun installStaged() {
        job?.cancel()
        _state.value = ModelState.Checking
        val bad = spec.files.filter { f -> disk.stagedSize(f.path) != f.size || disk.stagedSha256(f.path) != f.sha256 }
        if (bad.isNotEmpty()) {
            bad.forEach { disk.clearStaged(it.path) }
            _state.value = ModelState.Failed(ModelState.Reason.WRONG_FILE, staged(), spec.totalBytes)
            return
        }
        disk.install()
        _state.value = ModelState.Installed(disk.installedBytes())
    }

    private suspend fun run() {
        val total = spec.totalBytes
        if (!hostAllowed(spec.baseUrl)) error("Download host not allowed: ${spec.baseUrl}")
        if (disk.freeBytes() < total - staged() + SPACE_MARGIN) {
            _state.value = ModelState.Failed(ModelState.Reason.STORAGE, staged(), total)
            return
        }
        try {
            for (f in spec.files) fetch(f, total)
            _state.value = ModelState.Checking
            disk.install()
            _state.value = ModelState.Installed(disk.installedBytes())
        } catch (e: CancellationException) {
            throw e
        } catch (e: ChecksumException) {
            _state.value = ModelState.Failed(ModelState.Reason.CHECKSUM, staged(), total)
        } catch (e: Exception) {
            _state.value = ModelState.Failed(ModelState.Reason.NETWORK, staged(), total)
        }
    }

    private suspend fun fetch(f: ModelFile, total: Long) {
        var have = disk.stagedSize(f.path)
        if (have > f.size) { disk.clearStaged(f.path); have = 0 }
        if (have < f.size) {
            _state.value = ModelState.Downloading(staged(), total)
            val status = http.get(
                spec.baseUrl + f.path, have,
                // The server ignored the range and is sending the whole file: start it over.
                onStatus = { if (it == 200 && have > 0) disk.clearStaged(f.path) },
            ) { bytes, n ->
                disk.append(f.path, bytes, n)
                _state.value = ModelState.Downloading(staged(), total)
            }
            if (status !in setOf(200, 206, 416)) throw IllegalStateException("HTTP $status for ${f.path}")
        }
        if (disk.stagedSize(f.path) != f.size || disk.stagedSha256(f.path) != f.sha256) {
            disk.clearStaged(f.path)
            throw ChecksumException(f.path)
        }
    }

    private class ChecksumException(path: String) : Exception("Checksum mismatch: $path")

    companion object {
        /** Room left over after the download: the cache of generated lines needs some too. */
        const val SPACE_MARGIN = 50L * 1024 * 1024

        fun hostAllowed(url: String): Boolean {
            if (!url.startsWith("https://")) return false
            val host = url.removePrefix("https://").substringBefore('/').substringBefore(':').lowercase()
            return host in VoiceModels.ALLOWED_HOSTS
        }
    }
}
