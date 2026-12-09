package tech.dukedigital.linewise

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import tech.dukedigital.linewise.data.LibraryEntry
import tech.dukedigital.linewise.ui.theme.CoverDesign
import java.io.File

/**
 * Script covers for Android Auto's lists. The car shows a browse entry's picture only from a
 * content URI it can read, not from bytes, so each cover is written once to `cache/car-art/` (the chosen picture cut
 * square, or the generated cover) and handed out through the app's file provider, readable by the browsing app only.
 * A file is named after what it shows, so a new picture or a renamed script gets a new file and old ones are removed.
 */
class CarArtwork(private val context: Context, private val covers: AndroidCovers) {
    private val dir = File(context.cacheDir, "car-art")

    /** The cover of [entry] as a URI [browser] (a package name) may read; null when it could not be made. */
    fun uri(entry: LibraryEntry, browser: String): Uri? {
        val s = entry.script
        val stamp = s.coverStamp
        // The crop is in the name, so moving the picture makes a new file (and a new URI the car fetches again).
        val name = s.id.value + "-" + (if (stamp != null) "p$stamp-" + s.coverCrop.encode().hashCode().toUInt().toString(16) + ".jpg" else "g" + s.title.hashCode().toUInt().toString(16) + ".png")
        val file = File(dir, name)
        if (!file.isFile) {
            dir.mkdirs()
            // A chosen picture whose file is gone falls back to the generated cover.
            val bytes = stamp?.let { covers.artwork(s.id, it, s.coverCrop, CoverDesign.SIZE) } ?: CoverArt.png(s.title)
            runCatching { file.writeBytes(bytes) }.onFailure { return null }
            dir.listFiles { f -> f.name.startsWith(s.id.value + "-") && f.name != name }?.forEach { it.delete() }
        }
        val uri = FileProvider.getUriForFile(context, context.packageName + ".packages", file)
        context.grantUriPermission(browser, uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        return uri
    }
}
