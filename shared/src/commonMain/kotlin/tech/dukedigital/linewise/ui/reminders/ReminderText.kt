package tech.dukedigital.linewise.ui.reminders

import org.jetbrains.compose.resources.getString
import tech.dukedigital.linewise.resources.*

/** The words of a reminder's notification, for the platform to show. */
suspend fun reminderChannelName(): String = getString(Res.string.reminder_channel)

/** "Ten minutes on Act 2?"; [part] is the scope's name, or the script's title for the whole script. */
suspend fun reminderText(part: String): String = getString(Res.string.reminder_text, part)

suspend fun reminderActionLabel(): String = getString(Res.string.reminder_action)
