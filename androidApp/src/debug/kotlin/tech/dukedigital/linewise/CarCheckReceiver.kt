package tech.dukedigital.linewise

import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.media.browse.MediaBrowser
import android.media.session.MediaController
import android.media.session.PlaybackState
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log

/**
 * Debug only. Drives the rehearsal the way Android Auto does, through the platform media browser and its
 * transport controls, so the car's buttons can be checked without a car:
 *
 *   adb shell am broadcast -a tech.dukedigital.linewise.CAR_CHECK -p tech.dukedigital.linewise.debug \
 *       [--es play <media id>] [--es action <custom action, or pause|play|next|previous>]
 *
 * Logs the playback state and the custom actions the car would show, before and after, to logcat tag Linewise.Car.
 */
class CarCheckReceiver : BroadcastReceiver() {
    override fun onReceive(receiverContext: Context, intent: Intent) {
        // A receiver's own context may not bind to services.
        val context = receiverContext.applicationContext
        val play = intent.getStringExtra("play")
        val action = intent.getStringExtra("action")
        val pending = goAsync()
        val main = Handler(Looper.getMainLooper())
        lateinit var browser: MediaBrowser
        browser = MediaBrowser(context, ComponentName(context, RehearsalService::class.java), object : MediaBrowser.ConnectionCallback() {
            override fun onConnected() {
                val c = MediaController(context, browser.sessionToken)
                log("before", c)
                val t = c.transportControls
                if (play == "first") {
                    // The first script's Continue, found by browsing as the car does.
                    first(browser, "scripts") { script ->
                        Log.i(TAG, "script $script")
                        first(browser, script) { entry -> Log.i(TAG, "play $entry"); t.playFromMediaId(entry, Bundle.EMPTY); act(t) }
                    }
                } else {
                    if (play != null) t.playFromMediaId(play, Bundle.EMPTY)
                    act(t)
                }
                main.postDelayed({ log("after", c); browser.disconnect(); pending.finish() }, 4_000)
            }
            override fun onConnectionFailed() { Log.i(TAG, "connection failed"); pending.finish() }

            fun act(t: MediaController.TransportControls) = main.postDelayed({
                when (action) {
                    null -> {}
                    "pause" -> t.pause()
                    "play" -> t.play()
                    "next" -> t.skipToNext()
                    "previous" -> t.skipToPrevious()
                    else -> t.sendCustomAction(action, Bundle.EMPTY)
                }
                Log.i(TAG, "sent $action")
            }, 1_500)
        }, null)
        browser.connect()
    }

    private fun first(browser: MediaBrowser, parent: String, then: (String) -> Unit) =
        browser.subscribe(parent, object : MediaBrowser.SubscriptionCallback() {
            override fun onChildrenLoaded(parentId: String, children: MutableList<MediaBrowser.MediaItem>) {
                browser.unsubscribe(parent)
                children.firstOrNull()?.mediaId?.let(then) ?: Log.i(TAG, "nothing under $parent")
            }
        })

    private fun log(at: String, c: MediaController) {
        val s: PlaybackState? = c.playbackState
        val m = c.metadata
        Log.i(TAG, "$at: state=${s?.state} item=${s?.activeQueueItemId} title=${m?.getString(android.media.MediaMetadata.METADATA_KEY_TITLE)} " +
            "line=${m?.getString(android.media.MediaMetadata.METADATA_KEY_ARTIST)} custom=${s?.customActions?.map { it.action + "/" + it.name }}")
    }

    private companion object { const val TAG = "Linewise.Car" }
}
