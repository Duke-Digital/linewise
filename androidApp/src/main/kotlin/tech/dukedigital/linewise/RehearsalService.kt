package tech.dukedigital.linewise

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.app.NotificationManager
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.os.Build
import androidx.core.app.ServiceCompat
import androidx.media3.session.DefaultMediaNotificationProvider
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Looper
import android.os.PowerManager
import androidx.annotation.OptIn
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer
import androidx.media3.common.SimpleBasePlayer.PositionSupplier
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.MediaItem
import androidx.media3.session.CommandButton
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.SettableFuture
import tech.dukedigital.linewise.rehearsal.CarLibrary
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import tech.dukedigital.linewise.ui.theme.CoverDesign
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import tech.dukedigital.linewise.rehearsal.Phase
import tech.dukedigital.linewise.rehearsal.RehearsalController
import tech.dukedigital.linewise.rehearsal.RehearsalState

/**
 * Keeps a rehearsal running with the screen off and exposes it as a media session:
 * lock screen and notification controls, headset buttons, and the current line as the title so car
 * displays and watches show it. Also owns audio focus, unplugged-headphone pausing and a wake lock
 * for the silent waits on the user's lines.
 *
 * Also a media library: Android Auto browses the scripts and their scenes and sections from
 * [CarLibrary] and draws its own screens from them, and plays one by asking this session to.
 */
@OptIn(UnstableApi::class)
class RehearsalService : MediaLibraryService() {
    private lateinit var session: MediaLibrarySession
    private val car by lazy {
        val c = (application as LinewiseApplication).container
        CarLibrary(c.db, c.io, c.scripts, c.settings, c.rehearsal, c.knowledge)
    }
    private lateinit var player: RehearsalPlayer
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val rehearsal: RehearsalController get() = (application as LinewiseApplication).container.rehearsal
    private var wakeLock: PowerManager.WakeLock? = null
    private var focus: AudioFocusRequest? = null
    private val audio by lazy { getSystemService(AudioManager::class.java) }
    private var silence: android.media.AudioTrack? = null

    private val noisy = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) rehearsal.engine.pause()
        }
    }

    override fun onCreate() {
        super.onCreate()
        player = RehearsalPlayer(Looper.getMainLooper(), rehearsal)
        session = MediaLibrarySession.Builder(this, player, LibraryCallback())
            // Tapping the notification (or the app's name in the car) opens the app.
            .setSessionActivity(
                android.app.PendingIntent.getActivity(
                    this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                    android.app.PendingIntent.FLAG_IMMUTABLE,
                ),
            )
            .build()
        // Again and Next scene beside the usual controls, in the car and in the notification. Media3 places a button by
        // its icon unless told otherwise: ICON_SKIP_FORWARD took the forward slot and pushed out the car's next-line
        // button, and cars draw it as a clockwise arrow that reads as "replay" (2026-12-05). Both go in the overflow
        // slot, beside previous, play and next, and Next scene shows as fast-forward.
        scope.launch {
            val (again, nextScene) = car.buttonLabels()
            session.setMediaButtonPreferences(listOf(
                CommandButton.Builder(CommandButton.ICON_REPEAT_ONE).setDisplayName(again).setSessionCommand(AGAIN)
                    .setSlots(CommandButton.SLOT_OVERFLOW).build(),
                CommandButton.Builder(CommandButton.ICON_FAST_FORWARD).setDisplayName(nextScene).setSessionCommand(NEXT_SCENE)
                    .setSlots(CommandButton.SLOT_OVERFLOW).build(),
            ))
        }
        // The app's own mark in the status bar, not media3's generic play icon.
        setMediaNotificationProvider(DefaultMediaNotificationProvider.Builder(this).build().apply { setSmallIcon(R.drawable.ic_notification) })
        // media3 only attaches a session to the service (and so posts the lock-screen and shade notification)
        // when a controller binds or a media button arrives. The app starts this service directly, so attach it.
        addSession(session)
        // After a pause media3 leaves the foreground after this long, and with it the microphone in the background; a
        // spoken "hold" listens for "go on" as long (RehearsalEngine.RESUME_LISTEN_MILLIS).
        setForegroundServiceTimeoutMs(tech.dukedigital.linewise.rehearsal.RehearsalEngine.RESUME_LISTEN_MILLIS)
        ContextCompat.registerReceiver(this, noisy, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY), ContextCompat.RECEIVER_NOT_EXPORTED)
        scope.launch {
            combine(rehearsal.state, rehearsal.session) { s, sess -> s to sess }.collect { (s, sess) ->
                player.update(s, sess?.title, sess?.doc, sess?.script?.let { coverFor(it) })
                // A spoken "hold" still listens for "go on": keep the CPU, the focus and the headset meanwhile.
                holdWhilePlaying(s.playing || s.heldByVoice)
            }
        }
        // The headset microphone's call profile for the whole run (see AndroidSpeechListener.holdForRun).
        ((application as LinewiseApplication).container.speech as? AndroidSpeechListener)?.let { speech ->
            scope.launch {
                rehearsal.state.map { (it.playing || it.heldByVoice) && it.settings.voiceDetection }.distinctUntilChanged().collect { speech.holdForRun(it) }
            }
        }
    }

    /** The script's chosen cover picture as artwork bytes, looked up once per script; null for the generated cover. */
    private var cover: Pair<tech.dukedigital.linewise.model.ScriptId, ByteArray?>? = null

    private suspend fun coverFor(script: tech.dukedigital.linewise.model.ScriptId): ByteArray? {
        cover?.let { (id, bytes) -> if (id == script) return bytes }
        val app = application as LinewiseApplication
        val bytes = withContext(Dispatchers.IO) {
            app.container.scripts.cover(script)?.let { (stamp, crop) -> runCatching { app.covers.artwork(script, stamp, crop, CoverDesign.SIZE) }.getOrNull() }
        }
        cover = script to bytes
        return bytes
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibrarySession = session

    /** Runs [block] off the main thread's callback and hands its result to media3 as a future. */
    private fun <T> later(block: suspend () -> T): ListenableFuture<T> {
        val f = SettableFuture.create<T>()
        scope.launch { runCatching { block() }.onSuccess { f.set(it) }.onFailure { f.setException(it) } }
        return f
    }

    private val artwork by lazy { CarArtwork(this, (application as LinewiseApplication).covers) }

    /** The Scripts tab's icon: a plain vector, which the car tints to suit its theme. */
    private fun tabIcon(): android.net.Uri = android.net.Uri.Builder()
        .scheme(android.content.ContentResolver.SCHEME_ANDROID_RESOURCE)
        .authority(resources.getResourcePackageName(R.drawable.ic_car_scripts))
        .appendPath(resources.getResourceTypeName(R.drawable.ic_car_scripts))
        .appendPath(resources.getResourceEntryName(R.drawable.ic_car_scripts))
        .build()

    private fun item(n: CarLibrary.Node, art: android.net.Uri? = null): MediaItem = MediaItem.Builder()
        .setMediaId(n.id)
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setTitle(n.title)
                .setSubtitle(n.subtitle)
                .setIsBrowsable(!n.playable)
                .setIsPlayable(n.playable)
                .setMediaType(if (n.playable) MediaMetadata.MEDIA_TYPE_MUSIC else MediaMetadata.MEDIA_TYPE_FOLDER_MIXED)
                .setArtworkUri(art)
                .apply {
                    // The car groups entries under these titles (Sections, Scenes).
                    if (n.group != null) setExtras(android.os.Bundle().apply { putString(GROUP_TITLE, n.group) })
                }
                .build(),
        )
        .build()

    private inner class LibraryCallback : MediaLibrarySession.Callback {
        override fun onConnect(session: MediaSession, controller: MediaSession.ControllerInfo): MediaSession.ConnectionResult =
            MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                .setAvailableSessionCommands(
                    MediaSession.ConnectionResult.DEFAULT_SESSION_AND_LIBRARY_COMMANDS.buildUpon().add(AGAIN).add(NEXT_SCENE).build(),
                )
                .build()

        override fun onGetLibraryRoot(
            session: MediaLibrarySession, browser: MediaSession.ControllerInfo, params: LibraryParams?,
        ): ListenableFuture<LibraryResult<MediaItem>> {
            // Scripts as a grid of their covers; what to play under each as a list.
            val extras = android.os.Bundle().apply {
                putInt(BROWSABLE_HINT, STYLE_GRID)
                putInt(PLAYABLE_HINT, STYLE_LIST)
            }
            val root = MediaItem.Builder().setMediaId(CarLibrary.ROOT).setMediaMetadata(
                MediaMetadata.Builder().setIsBrowsable(true).setIsPlayable(false).setMediaType(MediaMetadata.MEDIA_TYPE_FOLDER_MIXED).build(),
            ).build()
            return Futures.immediateFuture(LibraryResult.ofItem(root, LibraryParams.Builder().setExtras(extras).build()))
        }

        override fun onGetChildren(
            session: MediaLibrarySession, browser: MediaSession.ControllerInfo, parentId: String, page: Int, pageSize: Int, params: LibraryParams?,
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> = later {
            // Every entry shows its script's cover: the scripts in the car's grid, and the script's own entries.
            val library = (application as LinewiseApplication).container.scripts.library.first().associateBy { it.script.id }
            val all = car.children(parentId).map { n ->
                val art = if (n.tab) tabIcon() else n.script?.let { library[it] }?.let { e ->
                    withContext(Dispatchers.IO) { runCatching { artwork.uri(e, browser.packageName) }.getOrNull() }
                }
                item(n, art)
            }
            val from = (page * pageSize).coerceAtMost(all.size)
            LibraryResult.ofItemList(ImmutableList.copyOf(all.subList(from, (from + pageSize).coerceAtMost(all.size))), params)
        }

        override fun onGetItem(session: MediaLibrarySession, browser: MediaSession.ControllerInfo, mediaId: String): ListenableFuture<LibraryResult<MediaItem>> =
            Futures.immediateFuture(LibraryResult.ofItem(MediaItem.Builder().setMediaId(mediaId).build(), null))

        /** Playing an entry: start that rehearsal; the player then shows it as the playing item. */
        override fun onSetMediaItems(
            mediaSession: MediaSession, controller: MediaSession.ControllerInfo, mediaItems: MutableList<MediaItem>, startIndex: Int, startPositionMs: Long,
        ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> = later {
            mediaItems.getOrNull(startIndex.coerceAtLeast(0))?.let { start(it) }
            MediaSession.MediaItemsWithStartPosition(mediaItems, startIndex.coerceAtLeast(0), 0)
        }

        override fun onAddMediaItems(
            mediaSession: MediaSession, controller: MediaSession.ControllerInfo, mediaItems: MutableList<MediaItem>,
        ): ListenableFuture<MutableList<MediaItem>> = later {
            mediaItems.firstOrNull()?.let { start(it) }
            mediaItems
        }

        /** An entry from the list, or a spoken request ("play Cinderella on Linewise"), which comes as a search. */
        private suspend fun start(item: MediaItem) {
            val query = item.requestMetadata.searchQuery
            if (item.mediaId.isEmpty() && query != null) car.playSearch(query) else car.play(item.mediaId)
        }

        override fun onSearch(
            session: MediaLibrarySession, browser: MediaSession.ControllerInfo, query: String, params: LibraryParams?,
        ): ListenableFuture<LibraryResult<Void>> = later {
            session.notifySearchResultChanged(browser, query, car.search(query).size, params)
            LibraryResult.ofVoid()
        }

        override fun onGetSearchResult(
            session: MediaLibrarySession, browser: MediaSession.ControllerInfo, query: String, page: Int, pageSize: Int, params: LibraryParams?,
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> = later {
            val all = car.search(query).map { item(it) }
            val from = (page * pageSize).coerceAtMost(all.size)
            LibraryResult.ofItemList(ImmutableList.copyOf(all.subList(from, (from + pageSize).coerceAtMost(all.size))), params)
        }

        /** Play with nothing loaded (the car's play button, a headset after a restart): carry on with the last script opened. */
        override fun onPlaybackResumption(
            mediaSession: MediaSession, controller: MediaSession.ControllerInfo, isForPlayback: Boolean,
        ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> = later {
            val id = car.children(CarLibrary.SCRIPTS).firstOrNull()?.let { car.children(it.id).firstOrNull() }?.id
            if (id != null && isForPlayback) car.play(id)
            MediaSession.MediaItemsWithStartPosition(listOfNotNull(id?.let { MediaItem.Builder().setMediaId(it).build() }), 0, 0)
        }

        override fun onCustomCommand(
            session: MediaSession, controller: MediaSession.ControllerInfo, customCommand: SessionCommand, args: android.os.Bundle,
        ): ListenableFuture<SessionResult> {
            android.util.Log.i("Linewise", "Car button ${customCommand.customAction} from ${controller.packageName}")
            when (customCommand.customAction) {
                AGAIN.customAction -> rehearsal.engine.again()
                NEXT_SCENE.customAction -> rehearsal.engine.nextScene()
                else -> return Futures.immediateFuture(SessionResult(androidx.media3.session.SessionError.ERROR_NOT_SUPPORTED))
            }
            return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
        }
    }

    private companion object {
        val AGAIN = SessionCommand("tech.dukedigital.linewise.AGAIN", android.os.Bundle.EMPTY)
        val NEXT_SCENE = SessionCommand("tech.dukedigital.linewise.NEXT_SCENE", android.os.Bundle.EMPTY)
        // Android Auto's content style hints (androidx.media.utils.MediaConstants).
        const val BROWSABLE_HINT = "android.media.browse.CONTENT_STYLE_BROWSABLE_HINT"
        const val PLAYABLE_HINT = "android.media.browse.CONTENT_STYLE_PLAYABLE_HINT"
        const val GROUP_TITLE = "android.media.browse.CONTENT_STYLE_GROUP_TITLE_HINT"
        const val STYLE_LIST = 1
        const val STYLE_GRID = 2
    }

    /**
     * Voice detection with the screen off: Android gives a background app's microphone silence
     * unless its foreground service has the microphone type. media3 goes foreground as media playback only, so once
     * its notification is up, the service is put in the foreground again with both types. Allowed only while the
     * app is on screen (rehearsals start from it) and the microphone is granted; otherwise listening falls back to
     * timed waits when the screen is off.
     */
    override fun onUpdateNotificationAsync(session: MediaSession, startInForegroundRequired: Boolean): ListenableFuture<Void> {
        val done = super.onUpdateNotificationAsync(session, startInForegroundRequired)
        if (startInForegroundRequired) done.addListener({ addMicrophoneType() }, ContextCompat.getMainExecutor(this))
        return done
    }

    private fun addMicrophoneType() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return
        val id = DefaultMediaNotificationProvider.DEFAULT_NOTIFICATION_ID
        val notification = getSystemService(NotificationManager::class.java).activeNotifications.firstOrNull { it.id == id }?.notification ?: return
        try {
            ServiceCompat.startForeground(
                this, id, notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE,
            )
        } catch (e: Exception) {
            // Not allowed now (started from the background, for example by a headset button): screen-on listening still works.
            android.util.Log.w("RehearsalService", "No microphone in the background", e)
        }
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        // Swiping the app away ends the rehearsal unless it is playing.
        if (!rehearsal.state.value.playing) stopSelf()
    }

    private fun holdWhilePlaying(playing: Boolean) {
        if (playing) {
            if (wakeLock?.isHeld != true) {
                wakeLock = getSystemService(PowerManager::class.java)
                    .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "linewise:rehearsal").apply { acquire(4 * 60 * 60 * 1000L) }
            }
            if (focus == null) {
                val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                    .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                    .setOnAudioFocusChangeListener { change ->
                        // A call or another app: pause, keep the position.
                        if (change == AudioManager.AUDIOFOCUS_LOSS || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) rehearsal.engine.pause()
                    }
                    .build()
                if (audio.requestAudioFocus(req) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) focus = req else rehearsal.engine.pause()
            }
            startSilence()
        } else {
            stopSilence()
            wakeLock?.takeIf { it.isHeld }?.release()
            wakeLock = null
            focus?.let { audio.abandonAudioFocusRequest(it) }
            focus = null
        }
    }

    /**
     * The phone's speech engine plays in its own process, so Android would not see Linewise as playing and
     * would send headset and lock-screen buttons elsewhere. A looping silent track in our process fixes that.
     * Generated clips are played by our own player instead.
     */
    private fun startSilence() {
        if (silence != null) return
        val rate = 8000
        val frames = rate / 2
        val track = android.media.AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            .setAudioFormat(android.media.AudioFormat.Builder().setSampleRate(rate).setEncoding(android.media.AudioFormat.ENCODING_PCM_16BIT)
                .setChannelMask(android.media.AudioFormat.CHANNEL_OUT_MONO).build())
            .setTransferMode(android.media.AudioTrack.MODE_STATIC)
            .setBufferSizeInBytes(frames * 2)
            .build()
        track.write(ShortArray(frames), 0, frames)
        track.setLoopPoints(0, frames, -1)
        track.play()
        silence = track
    }

    private fun stopSilence() {
        silence?.let { runCatching { it.stop() }; it.release() }
        silence = null
    }

    override fun onDestroy() {
        scope.cancel()
        holdWhilePlaying(false)
        unregisterReceiver(noisy)
        session.release()
        player.release()
        super.onDestroy()
    }
}

/**
 * A media3 player that mirrors the rehearsal engine: play and pause, next and previous line.
 * Each cue is a playlist item, so "next" and "previous" from headsets, cars and the notification have
 * somewhere to go; with a single item media3 drops "next" and turns "previous" into a restart.
 */
@OptIn(UnstableApi::class)
private class RehearsalPlayer(looper: Looper, private val rehearsal: RehearsalController) : SimpleBasePlayer(looper) {
    private var snapshot: RehearsalState = RehearsalState()
    private var title: String = ""
    private var speaker: String = ""

    /** A chosen cover picture's bytes, in place of the generated cover. */
    private var picture: ByteArray? = null

    fun update(s: RehearsalState, scriptTitle: String?, doc: tech.dukedigital.linewise.edit.ScriptDocument?, coverPicture: ByteArray? = null) {
        snapshot = s
        title = scriptTitle ?: ""
        picture = coverPicture
        val cue = s.current
        speaker = cue?.speakers?.mapNotNull { id -> doc?.character(id)?.name }?.joinToString(", ").orEmpty()
        invalidateState()
    }

    override fun getState(): State {
        val s = snapshot
        val cue = s.current
        // Speaker as the title and the line as the subtitle, so car displays show something useful.
        val line = when {
            cue == null -> ""
            cue.mine && s.settings.mode != tech.dukedigital.linewise.rehearsal.RehearsalMode.LISTEN -> "Your line"
            else -> cue.text
        }
        val meta = MediaMetadata.Builder()
            .setTitle(speaker.ifEmpty { title })
            .setArtist(line)
            .setAlbumTitle(title)
            // The script's cover (2026-12-02) for the notification, lock screen and car displays: the picture the user
            // chose, or the generated one.
            .apply {
                val art = picture ?: title.takeIf { it.isNotEmpty() }?.let { CoverArt.png(it) }
                if (art != null) setArtworkData(art, MediaMetadata.PICTURE_TYPE_FRONT_COVER)
            }
            .build()
        val index = s.index.coerceIn(0, (s.cues.size - 1).coerceAtLeast(0))
        val progress = lineProgress(s)
        val playlist = if (s.cues.isEmpty()) {
            listOf(MediaItemData.Builder("rehearsal").setMediaMetadata(meta).build())
        } else {
            s.cues.indices.map { i ->
                MediaItemData.Builder("cue-$i").apply {
                    if (i == index) { setMediaMetadata(meta); progress?.let { setDurationUs(it.first * 1000) } }
                }.build()
            }
        }
        return State.Builder()
            .setAvailableCommands(
                Player.Commands.Builder().addAll(
                    Player.COMMAND_PLAY_PAUSE, Player.COMMAND_SEEK_TO_NEXT, Player.COMMAND_SEEK_TO_PREVIOUS,
                    Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM, Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM,
                    Player.COMMAND_STOP, Player.COMMAND_GET_CURRENT_MEDIA_ITEM, Player.COMMAND_GET_METADATA,
                    Player.COMMAND_GET_TIMELINE, Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM,
                    // Android Auto plays a chosen entry with these; the session's callback starts the rehearsal.
                    Player.COMMAND_SET_MEDIA_ITEM, Player.COMMAND_CHANGE_MEDIA_ITEMS, Player.COMMAND_PREPARE,
                ).build(),
            )
            .setPlaylist(playlist)
            .setCurrentMediaItemIndex(if (s.cues.isEmpty()) 0 else index)
            // The bar fills as the line plays (asked 2026-12-02). It is marked seekable only because the system animates
            // just seekable bars (the wave was kept); dragging restarts the line, since speech
            // cannot start mid-line (handleSeek with the same index).
            .setContentPositionMs(
                progress?.let { (_, pos) -> PositionSupplier.getExtrapolating(pos, if (s.playing && s.phase != Phase.DONE) 1f else 0f) }
                    ?: PositionSupplier.getConstant(0),
            )
            .setPlayWhenReady(s.playing, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
            .setPlaybackState(
                when {
                    s.cues.isEmpty() -> Player.STATE_IDLE
                    s.phase == Phase.DONE -> Player.STATE_ENDED
                    else -> Player.STATE_READY
                },
            )
            .build()
    }

    /** When the current line or wait began, for the bar while no word has been reported yet. */
    private var lineKey: Pair<Int, Phase>? = null
    private var lineStart = 0L

    /**
     * The current line's length and how far into it we are, in milliseconds, or null when there is nothing to show
     * (listening for the user's line has no set length). Speech has no known length, so it is estimated from the text
     * at about 14 characters a second at normal speed, and the spoken word keeps the bar honest.
     */
    private fun lineProgress(s: RehearsalState): Pair<Long, Long>? {
        val cue = s.current ?: return null
        val key = s.index to s.phase
        val now = android.os.SystemClock.elapsedRealtime()
        if (key != lineKey) { lineKey = key; lineStart = now }
        return when (s.phase) {
            Phase.WAITING -> if (s.listening || s.waitTotalMillis <= 0) null
                else s.waitTotalMillis to (s.waitTotalMillis - s.waitLeftMillis).coerceIn(0, s.waitTotalMillis)
            Phase.SPEAKING -> {
                val speed = (if (cue.mine) s.settings.mySpeed else s.settings.partnerSpeed).coerceAtLeast(0.25f)
                val length = (cue.text.length * 1000L / 14 / speed).toLong().coerceAtLeast(1000)
                val pos = s.word?.let { w -> length * w.first / cue.text.length.coerceAtLeast(1) } ?: (now - lineStart)
                length to pos.coerceIn(0, length)
            }
            else -> null
        }
    }

    override fun handleSetPlayWhenReady(playWhenReady: Boolean): ListenableFuture<*> {
        if (playWhenReady) rehearsal.engine.play() else rehearsal.engine.pause()
        return Futures.immediateVoidFuture()
    }

    override fun handleSeek(mediaItemIndex: Int, positionMs: Long, seekCommand: Int): ListenableFuture<*> {
        // Go by where media3 is sending us; next() and previous() step over lines the user chose to skip.
        val current = snapshot.index
        when {
            mediaItemIndex > current -> if (mediaItemIndex == current + 1) rehearsal.engine.next() else rehearsal.engine.jumpTo(mediaItemIndex)
            mediaItemIndex < current -> if (mediaItemIndex == current - 1) rehearsal.engine.previous() else rehearsal.engine.jumpTo(mediaItemIndex)
            else -> rehearsal.engine.restartLine()
        }
        return Futures.immediateVoidFuture()
    }

    // The rehearsal is already loaded by the session callback (CarLibrary.play); the playlist follows its cues.
    override fun handleSetMediaItems(mediaItems: MutableList<androidx.media3.common.MediaItem>, startIndex: Int, startPositionMs: Long): ListenableFuture<*> =
        Futures.immediateVoidFuture()

    override fun handleAddMediaItems(index: Int, mediaItems: MutableList<androidx.media3.common.MediaItem>): ListenableFuture<*> = Futures.immediateVoidFuture()

    override fun handlePrepare(): ListenableFuture<*> = Futures.immediateVoidFuture()

    override fun handleStop(): ListenableFuture<*> {
        rehearsal.engine.pause()
        return Futures.immediateVoidFuture()
    }
}
