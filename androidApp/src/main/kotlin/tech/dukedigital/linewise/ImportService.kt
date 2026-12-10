package tech.dukedigital.linewise

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import tech.dukedigital.linewise.importer.ImportController
import tech.dukedigital.linewise.importer.ImportState
import tech.dukedigital.linewise.ui.library.importCancelLabel
import tech.dukedigital.linewise.ui.library.importChannelName
import tech.dukedigital.linewise.ui.library.importText

/**
 * Keeps an import running while the app is in the background: without it Android
 * caches the process and OCR stalls until the user comes back. Shows the progress as a notification
 * with a cancel button, and the result if it finishes while the app is out of sight.
 * Started by [LinewiseApplication] when an import starts; stops itself when it ends.
 */
class ImportService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val imports: ImportController get() = (application as LinewiseApplication).container.imports
    private val notifications by lazy { getSystemService(NotificationManager::class.java) }
    private var wakeLock: PowerManager.WakeLock? = null
    /** Follows the import while the service is in the foreground; null between imports. */
    private var watch: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val name = runBlocking { importChannelName() }
        // Low importance: progress shows in the shade without a sound or a heads-up banner.
        notifications.createNotificationChannel(NotificationChannel(CHANNEL, name, NotificationManager.IMPORTANCE_LOW))
        // OCR is CPU work, so keep the CPU awake if the screen goes off mid-import. Released when it ends.
        wakeLock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "linewise:import").apply { acquire(30 * 60 * 1000L) }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_CANCEL) {
            imports.cancel()
            if (watch == null) stopSelf()
            return START_NOT_STICKY
        }
        if (watch == null) {
            // Must happen promptly after startForegroundService, so it is built here rather than in the collector.
            val state = imports.state.value as? ImportState.Running ?: ImportState.Running("", 0, 0)
            val first = runBlocking { progress(state) }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(ID_PROGRESS, first, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            } else {
                startForeground(ID_PROGRESS, first)
            }
            watch = scope.launch {
                imports.state.collect { s ->
                    if (s is ImportState.Running) {
                        notifications.notify(ID_PROGRESS, progress(s))
                        // Android drops updates posted faster than about five a second, and the dropped one can be
                        // the last (the switch to working out lines), leaving a stale page count. The state is a
                        // StateFlow, so pausing here means the next update is always the latest state.
                        delay(UPDATE_GAP_MS)
                    } else {
                        if (s != null && !appVisible()) notifications.notify(ID_RESULT, result(s))
                        finish()
                    }
                }
            }
        }
        return START_NOT_STICKY
    }

    /** Android 15+ caps data-sync services at 6 hours a day; an import is minutes, but stop cleanly if it happens. */
    override fun onTimeout(startId: Int, fgsType: Int) = finish()

    override fun onDestroy() {
        scope.cancel()
        wakeLock?.takeIf { it.isHeld }?.release()
        super.onDestroy()
    }

    private fun finish() {
        watch?.cancel()
        watch = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private suspend fun progress(s: ImportState.Running): Notification {
        val text = importText(s)
        val cancel = PendingIntent.getService(
            this, 0, Intent(this, ImportService::class.java).setAction(ACTION_CANCEL),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return builder()
            .setContentTitle(text.title)
            .setContentText(text.detail)
            .setProgress(s.pages, s.page, !s.counting)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(Notification.CATEGORY_PROGRESS)
            .addAction(Notification.Action.Builder(null, importCancelLabel(), cancel).build())
            .build()
    }

    private suspend fun result(s: ImportState): Notification {
        val text = importText(s)
        return builder()
            .setContentTitle(text.title)
            .setContentText(text.detail)
            .setStyle(Notification.BigTextStyle().bigText(text.detail))
            .setAutoCancel(true)
            .build()
    }

    private fun builder(): Notification.Builder {
        val open = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE,
        )
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentIntent(open)
            .setShowWhen(false)
    }

    /**
     * The library card shows the result when the app is on screen; the notification is for when it isn't.
     * (Not the process importance: this service's own foreground state makes that look visible.)
     */
    private fun appVisible(): Boolean = (application as LinewiseApplication).onScreen

    companion object {
        private const val CHANNEL = "imports"
        /**
         * Not 1001: that is Media3's media notification (RehearsalService). Sharing it let the rehearsal's foreground
         * service take over the import's progress notification, which then stayed after the import ended.
         */
        private const val ID_PROGRESS = 1301
        private const val ID_RESULT = 1302
        /** Gap between progress updates: under Android's rate limit, still often enough to look live. */
        private const val UPDATE_GAP_MS = 400L
        private const val ACTION_CANCEL = "tech.dukedigital.linewise.action.CANCEL_IMPORT"

        /** Called while the app is on screen (the user just picked a file), so Android allows the start. */
        fun start(context: Context) {
            runCatching { context.startForegroundService(Intent(context, ImportService::class.java)) }
        }
    }
}
