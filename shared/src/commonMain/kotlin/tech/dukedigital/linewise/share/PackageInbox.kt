package tech.dukedigital.linewise.share

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** A package file that arrived (opened from another app, shared to Linewise, or picked with Import). */
class ReceivedPackage(val read: PackageRead, val sizeBytes: Long)

/**
 * Where arriving packages wait for the library to show them. The platform reads the file and
 * puts it here; the app shows the preview and takes it.
 */
class PackageInbox {
    private val _pending = MutableStateFlow<ReceivedPackage?>(null)
    val pending: StateFlow<ReceivedPackage?> = _pending.asStateFlow()

    fun receive(bytes: ByteArray) { _pending.value = ReceivedPackage(ScriptPackage.read(bytes), bytes.size.toLong()) }
    fun refuse(problem: PackageProblem) { _pending.value = ReceivedPackage(PackageRead.Failed(problem), 0) }
    fun done() { _pending.value = null }

    private val _backup = MutableStateFlow<IncomingBackup?>(null)
    /** A backup file to restore from: opened from another app, or picked with Restore. */
    val backup: StateFlow<IncomingBackup?> = _backup.asStateFlow()

    fun receiveBackup(b: IncomingBackup) { _backup.value = b }
    fun backupDone() { _backup.value = null }
}

/** A backup file, opened afresh each time it is read: once for its list of scripts, once to restore. */
class IncomingBackup(val open: () -> ArchiveReader)
