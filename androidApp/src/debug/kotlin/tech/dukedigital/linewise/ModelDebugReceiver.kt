package tech.dukedigital.linewise

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.transformWhile
import kotlinx.coroutines.launch
import tech.dukedigital.linewise.voices.ModelState

/**
 * Debug only. Drives the voice-model download without the screen:
 *
 *   adb shell am broadcast -a tech.dukedigital.linewise.MODEL -p tech.dukedigital.linewise.debug --es do <download|pause|cancel|delete|status>
 *   ... --es do say --es text "A line." [--es voice F1] [--es name out]
 *   ... --es do cast      (the automatic voices and pronunciation words for every script, logged; nothing is played)
 *
 * Logs the state as it changes (every 10 MB while downloading) to logcat, tag Linewise.Model. "say" makes a line with
 * the natural voices and saves it to files/say/<name>.wav without playing it (for checking on a silent phone).
 */
class ModelDebugReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as LinewiseApplication
        val model = app.container.voiceModel ?: return
        when (intent.getStringExtra("do")) {
            "download" -> {
                model.download()
                app.container.appScope.launch {
                    // Logs from the first progress on, until the download stops one way or another.
                    var started = false
                    model.state
                        .distinctUntilChangedBy { s -> if (s is ModelState.Downloading) s.done / 10_000_000 else s }
                        .transformWhile { s ->
                            val running = s is ModelState.Downloading || s is ModelState.Checking
                            if (running) started = true
                            if (started) log("$s")
                            emit(s)
                            running || !started
                        }
                        .collect {}
                }
            }
            "cast" -> {
                val pending = goAsync()
                app.container.appScope.launch {
                    try {
                        for (entry in app.container.scripts.library.first()) {
                            val id = entry.script.id
                            val cast = app.container.scripts.cast(id).map { it.character }
                            val items = app.container.scripts.items(id)
                            val got = tech.dukedigital.linewise.voices.VoiceCasting.cast(cast, items)
                            val genders = tech.dukedigital.linewise.voices.VoiceCasting.genders(cast, items)
                            val close = tech.dukedigital.linewise.voices.VoiceCasting.closeness(items)
                            log("== ${entry.script.title}: ${cast.size} characters")
                            val known = app.container.scripts.pronunciations(id).first()
                            log("  pronunciation: $known; words to check: " +
                                tech.dukedigital.linewise.voices.Respell.candidates(cast.map { it.name }, items, known).joinToString())
                            for (c in cast) {
                                val v = got.getValue(c.id)
                                val clash = close[c.id].orEmpty().filter { (o, w) -> w >= 3 && got[o] == v }.keys
                                    .mapNotNull { o -> cast.firstOrNull { it.id == o }?.name }
                                log("  ${c.name}: ${v.voice.name} (${v.voice.code}) pitch ${v.pitch}, gender ${genders[c.id] ?: "-"}" +
                                    (c.voiceId?.let { ", chosen $it" } ?: "") + (if (clash.isEmpty()) "" else ", SAME AS $clash"))
                            }
                        }
                    } finally {
                        pending.finish()
                    }
                }
            }
            "say" -> {
                val text = intent.getStringExtra("text") ?: return log("No --es text given")
                val voice = tech.dukedigital.linewise.voices.NaturalVoices.byId("supertonic:" + (intent.getStringExtra("voice") ?: "F1"))
                    ?: return log("Unknown voice")
                val name = intent.getStringExtra("name") ?: "out"
                val engine = app.naturalEngine ?: return log("No engine")
                // Held open while the line is made: a process started only for a broadcast is killed once it ends.
                val pending = goAsync()
                app.container.appScope.launch {
                    try {
                        val t0 = System.nanoTime()
                        val clip = engine.generate(text, voice.sid) ?: return@launch log("say failed")
                        val took = (System.nanoTime() - t0) / 1e9
                        val dir = java.io.File(context.filesDir, "say").apply { mkdirs() }
                        com.k2fsa.sherpa.onnx.GeneratedAudio(clip.samples, clip.sampleRate).save(java.io.File(dir, "$name.wav").path)
                        log("say: %s, %.2f s of audio in %.2f s (includes loading if first)".format(name, clip.seconds, took))
                    } finally {
                        pending.finish()
                    }
                }
            }
            "roundtrip" -> {
                // Makes a line, stores it as AAC, reads it back, and saves what came back as a WAV.
                val text = intent.getStringExtra("text") ?: return log("No --es text given")
                val engine = app.naturalEngine ?: return log("No engine")
                val pending = goAsync()
                app.container.appScope.launch {
                    try {
                        val clip = engine.generate(text, 0) ?: return@launch log("roundtrip: generate failed")
                        val dir = java.io.File(context.filesDir, "say").apply { mkdirs() }
                        val m4a = java.io.File(dir, "roundtrip.m4a")
                        var t = System.nanoTime()
                        Aac.encode(clip, m4a)
                        val enc = (System.nanoTime() - t) / 1e6
                        t = System.nanoTime()
                        val back = Aac.decode(m4a)
                        val dec = (System.nanoTime() - t) / 1e6
                        com.k2fsa.sherpa.onnx.GeneratedAudio(back.samples, back.sampleRate).save(java.io.File(dir, "roundtrip.wav").path)
                        log("roundtrip: %.2f s in, %.2f s back at %d Hz, %d bytes (%.1f KB/s), encode %.0f ms, decode %.0f ms".format(
                            clip.seconds, back.seconds, back.sampleRate, m4a.length(), m4a.length() / 1024.0 / clip.seconds, enc, dec))
                    } finally {
                        pending.finish()
                    }
                }
            }
            "pause" -> model.pause()
            "cancel" -> model.cancel()
            "delete" -> model.delete()
        }
        log("now: ${model.state.value}")
    }

    private fun log(text: String) { Log.i("Linewise.Model", text) }
}
