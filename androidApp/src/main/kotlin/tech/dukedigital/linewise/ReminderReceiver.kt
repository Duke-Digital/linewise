package tech.dukedigital.linewise

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import tech.dukedigital.linewise.data.ReminderRepository
import tech.dukedigital.linewise.model.Reminders
import tech.dukedigital.linewise.rehearsal.RehearsalScope

/** A reminder's alarm went off: show its notification, then set its next alarm. */
class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_FIRE) return
        val id = intent.data?.schemeSpecificPart ?: return
        val app = context.applicationContext as LinewiseApplication
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val repo = ReminderRepository(app.db, Dispatchers.IO)
                val r = repo.load(id)
                val today = java.time.LocalDate.now().toEpochDay()
                if (r != null && r.enabled && !Reminders.finished(r, today)) {
                    val script = app.db.scriptQueries.selectById(r.script.value).executeAsOneOrNull()
                    // Already practised today: nothing to remind, so it stays quiet until next time.
                    val linesToday = app.db.practiceDayQueries.selectSince(r.script.value, today).executeAsList()
                        .firstOrNull { it.day == today }?.lines ?: 0L
                    if (Reminders.alreadyPractised(linesToday)) android.util.Log.i("Linewise.Remind", "Reminder $id skipped: practised today")
                    else if (script != null) show(app, r.id, r.script.value, script.title, r.label ?: script.title, r.scope)
                }
                ReminderScheduler.schedule(app, repo.all.first())
            } finally {
                pending.finish()
            }
        }
    }

    private suspend fun show(context: Context, reminderId: String, scriptId: String, title: String, part: String, scope: RehearsalScope) {
        val notifications = context.getSystemService(NotificationManager::class.java) ?: return
        notifications.createNotificationChannel(
            NotificationChannel(CHANNEL, tech.dukedigital.linewise.ui.reminders.reminderChannelName(), NotificationManager.IMPORTANCE_DEFAULT),
        )
        val open = PendingIntent.getActivity(
            context, reminderId.hashCode(),
            Intent(context, MainActivity::class.java).setAction(ACTION_OPEN)
                .putExtra(EXTRA_SCRIPT, scriptId)
                .putExtra(EXTRA_SCOPE, tech.dukedigital.linewise.model.ScopeText.encode(scope))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val n = Notification.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(tech.dukedigital.linewise.ui.reminders.reminderText(part))
            .setContentIntent(open)
            .setAutoCancel(true)
            .setCategory(Notification.CATEGORY_REMINDER)
            .addAction(Notification.Action.Builder(null, tech.dukedigital.linewise.ui.reminders.reminderActionLabel(), open).build())
            .build()
        runCatching { notifications.notify(reminderId.hashCode(), n) }
    }

    companion object {
        const val ACTION_FIRE = "tech.dukedigital.linewise.REMINDER"
        /** The notification's tap: open a rehearsal of the reminder's part. */
        const val ACTION_OPEN = "tech.dukedigital.linewise.OPEN_REMINDER"
        const val EXTRA_SCRIPT = "script"
        const val EXTRA_SCOPE = "scope"
        private const val CHANNEL = "reminders"
    }
}

/**
 * Alarms do not survive a restart, and a change of clock or time zone moves every reminder's next time: set them all
 * again. Exported for the system's broadcasts; anything else that sends here only causes a harmless reschedule.
 */
class ReminderRescheduleReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as LinewiseApplication
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                ReminderScheduler.schedule(app, ReminderRepository(app.db, Dispatchers.IO).all.first())
            } finally {
                pending.finish()
            }
        }
    }
}
