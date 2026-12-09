package tech.dukedigital.linewise.model

import tech.dukedigital.linewise.rehearsal.RehearsalScope

/** A reminder's notification was tapped: open a rehearsal of [scope] in [script]. */
data class ReminderLaunch(val script: ScriptId, val scope: RehearsalScope)

/** The phone's notifications, as far as reminders need them; null in the container where there are none. */
interface ReminderNotifications {
    /** True while the phone blocks Linewise's notifications; refreshed when the app comes back to the front. */
    val blocked: kotlinx.coroutines.flow.StateFlow<Boolean>
    /** Asks for permission to notify where the phone needs it; true when reminders can show. */
    suspend fun request(): Boolean
    /** Opens the phone's notification settings for Linewise. */
    fun openSettings()
}

/** A scope as the notification carries it to the app, the same JSON the database keeps. */
object ScopeText {
    fun encode(scope: RehearsalScope): String = tech.dukedigital.linewise.data.StoreJson.encodeToString(RehearsalScope.serializer(), scope)
    fun decode(text: String?): RehearsalScope =
        text?.let { runCatching { tech.dukedigital.linewise.data.StoreJson.decodeFromString(RehearsalScope.serializer(), it) }.getOrNull() }
            ?: RehearsalScope.WholeScript
}
