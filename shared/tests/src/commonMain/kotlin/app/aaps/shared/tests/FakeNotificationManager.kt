package app.aaps.shared.tests

import app.aaps.core.interfaces.notifications.AapsNotification
import app.aaps.core.interfaces.notifications.AlarmSound
import app.aaps.core.interfaces.notifications.NotificationAction
import app.aaps.core.interfaces.notifications.NotificationHandle
import app.aaps.core.interfaces.notifications.NotificationId
import app.aaps.core.interfaces.notifications.NotificationLevel
import app.aaps.core.interfaces.notifications.NotificationManager
import app.aaps.core.keys.interfaces.TextRef
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * A [NotificationManager] for a driver's tests: it keeps the cards that are open, as the real one does, and remembers
 * every card that was posted. A [TextRef] is kept as its own `toString`.
 */
class FakeNotificationManager : NotificationManager {

    private val _notifications = MutableStateFlow<List<AapsNotification>>(emptyList())
    override val notifications: StateFlow<List<AapsNotification>> = _notifications

    /** Every card posted, in order, also those that are closed again. */
    val posted = mutableListOf<AapsNotification>()

    override fun cleanUp() = Unit

    override fun post(
        id: NotificationId,
        text: String,
        level: NotificationLevel,
        validMinutes: Int,
        sound: AlarmSound?,
        actions: List<NotificationAction>,
        validityCheck: (() -> Boolean)?
    ): NotificationHandle = add(id, text, level, 0L, sound, actions)

    override fun post(
        id: NotificationId,
        text: String,
        level: NotificationLevel,
        date: Long,
        validTo: Long,
        sound: AlarmSound?,
        actions: List<NotificationAction>,
        validityCheck: (() -> Boolean)?
    ): NotificationHandle = add(id, text, level, date, sound, actions)

    override fun post(
        id: NotificationId,
        textRef: TextRef,
        level: NotificationLevel,
        validMinutes: Int,
        date: Long,
        validTo: Long,
        sound: AlarmSound?,
        actions: List<NotificationAction>,
        validityCheck: (() -> Boolean)?
    ): NotificationHandle = add(id, textRef.toString(), level, date, sound, actions)

    private fun add(
        id: NotificationId, text: String, level: NotificationLevel, date: Long, sound: AlarmSound?, actions: List<NotificationAction>
    ): NotificationHandle {
        val key = if (id.allowMultiple) FIRST_KEY + posted.size else id.ordinal
        val card = AapsNotification(id = id, instanceKey = key, text = text, level = level, date = date, sound = sound, actions = actions)
        posted += card
        _notifications.value = _notifications.value.filterNot { it.instanceKey == key } + card
        return NotificationHandle(key)
    }

    override fun dismiss(id: NotificationId) {
        _notifications.value = _notifications.value.filterNot { it.id == id }
    }

    override fun dismiss(handle: NotificationHandle) {
        _notifications.value = _notifications.value.filterNot { it.instanceKey == handle.instanceKey }
    }

    override fun muteAllAlarms() {
        _notifications.value = _notifications.value.filterNot { it.level == NotificationLevel.URGENT && it.sound != null }
    }

    private companion object {

        const val FIRST_KEY = 10_000
    }
}
