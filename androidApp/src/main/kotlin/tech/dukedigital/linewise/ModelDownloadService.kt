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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.sample
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import tech.dukedigital.linewise.ui.voices.modelChannelName
import tech.dukedigital.linewise.ui.voices.modelNotificationText
import tech.dukedigital.linewise.ui.voices.modelPauseLabel
import tech.dukedigital.linewise.voices.ModelDownloader
import tech.dukedigital.linewise.voices.ModelState

/**
 * Keeps a voice-model download going while the app is in the background, with its progress
 * and a Pause button in a notification. Started by [LinewiseApplication] when a download starts; stops itself when
 * it is paused, fails or finishes.
 */
class ModelDownloadService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val model: ModelDownloader get() = (application as LinewiseApplication).container.voiceModel!!
    private val notifications by lazy { getSystemService(NotificationManager::class.java) }
    private var watch: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val name = runBlocking { modelChannelName() }
        notifications.createNotificationChannel(NotificationChannel(CHANNEL, name, NotificationManager.IMPORTANCE_LOW))
    }

    @OptIn(kotlinx.coroutines.FlowPreview::class)
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_PAUSE) {
            model.pause()
            if (watch == null) stopSelf()
            return START_NOT_STICKY
        }
        if (watch == null) {
            val first = runBlocking { progress(model.state.value) }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(ID, first, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            } else {
                startForeground(ID, first)
            }
            watch = scope.launch {
                // Progress changes with every piece of the file; a notification twice a second is plenty.
                model.state.sample(500).collect { s ->
                    if (s is ModelState.Downloading || s is ModelState.Checking) notifications.notify(ID, progress(s)) else finish()
                }
            }
        }
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        model.pause()
        finish()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun finish() {
        watch?.cancel()
        watch = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private suspend fun progress(s: ModelState): Notification {
        val (done, total) = when (s) {
            is ModelState.Downloading -> s.done to s.total
            else -> 0L to 0L
        }
        val pause = PendingIntent.getService(
            this, 0, Intent(this, ModelDownloadService::class.java).setAction(ACTION_PAUSE),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val open = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val text = modelNotificationText(s)
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentIntent(open)
            .setShowWhen(false)
            .setContentTitle(text.first)
            .setContentText(text.second)
            .setProgress(1000, if (total > 0) (done * 1000 / total).toInt() else 0, total == 0L)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(Notification.CATEGORY_PROGRESS)
            .addAction(Notification.Action.Builder(null, modelPauseLabel(), pause).build())
            .build()
    }

    companion object {
        private const val CHANNEL = "model-download"
        private const val ID = 1101
        private const val ACTION_PAUSE = "tech.dukedigital.linewise.action.PAUSE_MODEL_DOWNLOAD"

        fun start(context: Context) {
            runCatching { context.startForegroundService(Intent(context, ModelDownloadService::class.java)) }
        }
    }
}
