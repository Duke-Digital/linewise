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
import kotlinx.coroutines.flow.sample
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import tech.dukedigital.linewise.ui.voices.makeChannelName
import tech.dukedigital.linewise.ui.voices.makeNotificationText
import tech.dukedigital.linewise.ui.voices.modelCancelLabel
import tech.dukedigital.linewise.voices.MakeState
import tech.dukedigital.linewise.voices.VoiceMaker

/**
 * Keeps "make voices ahead" going with the screen off or the app in the background, with its
 * progress and a Cancel button in a notification, and a note when it finishes out of sight. The CPU is kept awake
 * while it works: a scene can take minutes, and on a slow phone much longer.
 */
class MakeAheadService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val maker: VoiceMaker get() = (application as LinewiseApplication).container.voiceMaker!!
    private val notifications by lazy { getSystemService(NotificationManager::class.java) }
    private var watch: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val name = runBlocking { makeChannelName() }
        notifications.createNotificationChannel(NotificationChannel(CHANNEL, name, NotificationManager.IMPORTANCE_LOW))
        wakeLock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "linewise:make-voices").apply { acquire(4 * 60 * 60 * 1000L) }
    }

    @OptIn(kotlinx.coroutines.FlowPreview::class)
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_CANCEL) {
            maker.cancel()
            if (watch == null) stopSelf()
            return START_NOT_STICKY
        }
        if (watch == null) {
            val first = runBlocking { progress(maker.state.value) }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(ID, first, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            } else {
                startForeground(ID, first)
            }
            watch = scope.launch {
                maker.state.sample(500).collect { s ->
                    when (s) {
                        is MakeState.Running -> notifications.notify(ID, progress(s))
                        is MakeState.Finished -> {
                            if (!(application as LinewiseApplication).onScreen) notifications.notify(ID_DONE, done(s))
                            finish()
                        }
                        MakeState.Idle -> finish()
                    }
                }
            }
        }
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        maker.cancel()
        finish()
    }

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

    private fun open() = PendingIntent.getActivity(
        this, 0,
        Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE,
    )

    private suspend fun progress(s: MakeState): Notification {
        val (done, total) = (s as? MakeState.Running)?.let { it.done to it.total } ?: (0 to 0)
        val cancel = PendingIntent.getService(
            this, 0, Intent(this, MakeAheadService::class.java).setAction(ACTION_CANCEL),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val text = makeNotificationText(s)
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentIntent(open())
            .setShowWhen(false)
            .setContentTitle(text.first)
            .setContentText(text.second)
            .setProgress(total, done, total == 0)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(Notification.CATEGORY_PROGRESS)
            .addAction(Notification.Action.Builder(null, modelCancelLabel(), cancel).build())
            .build()
    }

    private suspend fun done(s: MakeState.Finished): Notification {
        val text = makeNotificationText(s)
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentIntent(open())
            .setContentTitle(text.first)
            .setContentText(text.second)
            .setAutoCancel(true)
            .build()
    }

    companion object {
        private const val CHANNEL = "make-voices"
        private const val ID = 1201
        private const val ID_DONE = 1202
        private const val ACTION_CANCEL = "tech.dukedigital.linewise.action.CANCEL_MAKE_VOICES"

        fun start(context: Context) {
            runCatching { context.startForegroundService(Intent(context, MakeAheadService::class.java)) }
        }
    }
}
