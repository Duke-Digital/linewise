package tech.dukedigital.linewise

import android.app.Activity
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.WindowManager
import android.widget.ScrollView
import android.widget.TextView
import tech.dukedigital.linewise.importer.PageKind
import tech.dukedigital.linewise.importer.WordsJson
import java.io.File
import kotlin.concurrent.thread

/**
 * Captures word boxes for OCR fixtures. Debug builds only.
 *
 * Reads every PDF in `<external files>/capture/in`, extracts it exactly as an import does (text layer, else
 * OCR, with no cache), and writes `capture/out/<name>.json` (DocumentWords) and `<name>.meta.json`, then a
 * `<name>.done` marker. It never touches the library. Started over adb by tools/capture/capture.sh.
 */
class CaptureActivity : Activity() {
    private lateinit var log: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // The phone would otherwise lock part way through a long scan.
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        log = TextView(this).apply { setPadding(32, 96, 32, 32); textSize = 14f }
        setContentView(ScrollView(this).apply { addView(log) })
        if (savedInstanceState == null) thread(name = "capture") { run() }
    }

    private fun say(s: String) = runOnUiThread { log.append(s + "\n") }

    private fun run() {
        val base = getExternalFilesDir("capture") ?: return say("No external files folder")
        val input = File(base, "in").apply { mkdirs() }
        val out = File(base, "out").apply { mkdirs() }
        val pdfs = input.listFiles { f -> f.name.endsWith(".pdf", ignoreCase = true) }?.sortedBy { it.name }.orEmpty()
        if (pdfs.isEmpty()) return say("Nothing in ${input.path}")
        for (pdf in pdfs) {
            val name = pdf.nameWithoutExtension
            File(out, "$name.done").delete()
            say("${pdf.name}: reading…")
            val t0 = SystemClock.elapsedRealtime()
            try {
                val doc = AndroidPdfWords.extract(this, pdf, pdf.name, ocrCache = null) { done, total ->
                    if (done % 5 == 0 || done == total) say("  $done / $total")
                }
                val ms = SystemClock.elapsedRealtime() - t0
                File(out, "$name.json").writeText(WordsJson.encode(doc))
                val kinds = doc.pages.groupingBy { it.kind }.eachCount()
                val meta = buildString {
                    append("{\"device\":\"${Build.MANUFACTURER} ${Build.MODEL}\",\"android\":${Build.VERSION.SDK_INT},")
                    append("\"ocrVersion\":${AndroidOcr.VERSION},\"mlkit\":\"text-recognition 16.0.1 bundled\",")
                    append("\"build\":\"${BuildConfigInfo.versionName(this@CaptureActivity)}\",")
                    append("\"pages\":${doc.pages.size},\"ocrPages\":${kinds[PageKind.OCR] ?: 0},")
                    append("\"textPages\":${kinds[PageKind.TEXT] ?: 0},\"blankPages\":${kinds[PageKind.BLANK] ?: 0},\"musicPages\":${kinds[PageKind.MUSIC] ?: 0},")
                    append("\"words\":${doc.pages.sumOf { it.words.size }},\"ms\":$ms}")
                }
                File(out, "$name.meta.json").writeText(meta)
                File(out, "$name.done").writeText("ok")
                say("  done in ${ms / 1000}s: $meta")
            } catch (e: Throwable) {
                File(out, "$name.done").writeText("failed: $e")
                say("  failed: $e")
            }
        }
        say("All done.")
    }
}

private object BuildConfigInfo {
    fun versionName(a: Activity): String =
        a.packageManager.getPackageInfo(a.packageName, 0).versionName ?: "?"
}
