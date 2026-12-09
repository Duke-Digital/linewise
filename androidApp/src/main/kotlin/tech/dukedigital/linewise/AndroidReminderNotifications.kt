package tech.dukedigital.linewise

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.provider.Settings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import tech.dukedigital.linewise.model.ReminderNotifications

/** Whether reminders can show, and asking for it. */
class AndroidReminderNotifications(private val context: Context) : ReminderNotifications {
    private val state = MutableStateFlow(isBlocked())
    override val blocked: StateFlow<Boolean> = state

    /** Set by the activity on screen: asks for the notification permission (Android 13+), true when granted. */
    @Volatile var requester: (suspend () -> Boolean)? = null

    fun refresh() { state.value = isBlocked() }

    private fun isBlocked(): Boolean = context.getSystemService(NotificationManager::class.java)?.areNotificationsEnabled() == false

    override suspend fun request(): Boolean {
        if (isBlocked()) requester?.invoke()
        refresh()
        return !state.value
    }

    override fun openSettings() {
        context.startActivity(
            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }
}
