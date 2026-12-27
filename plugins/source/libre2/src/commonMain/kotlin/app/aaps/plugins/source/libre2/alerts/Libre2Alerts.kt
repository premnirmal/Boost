package app.aaps.plugins.source.libre2.alerts

import app.aaps.core.interfaces.notifications.NotificationHandle
import app.aaps.core.interfaces.notifications.NotificationManager
import app.aaps.core.keys.interfaces.TextRef
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn

/** One alert to show. [key] is one per kind and sensor. */
data class Libre2Alert(val kind: Libre2AlertKind, val key: String, val text: TextRef, val raisedAt: Long)

/** Where the driver raises its alerts. */
interface Libre2Alerts {

    /** Shows [alert]. It takes the place of the one with the same key. */
    fun raise(alert: Libre2Alert)

    /** Removes the alert with [key], when it is still there. */
    fun resolve(key: String)

    /** Removes all alerts of the driver. */
    fun resolveAll()
}

/**
 * Shows the alerts as AAPS notifications. Two sensors can have the same problem, so each notification is removed by its
 * own handle and not by its id. The driver raises and resolves from one coroutine at a time, so there is no lock.
 */
@SingleIn(AppScope::class)
@Inject
class Libre2NotificationAlerts(private val notificationManager: NotificationManager) : Libre2Alerts {

    private val shown = mutableMapOf<String, NotificationHandle>()

    override fun raise(alert: Libre2Alert) {
        resolve(alert.key)
        shown[alert.key] = notificationManager.post(id = alert.kind.notification, textRef = alert.text, date = alert.raisedAt)
    }

    override fun resolve(key: String) {
        shown.remove(key)?.let { notificationManager.dismiss(it) }
    }

    override fun resolveAll() {
        shown.keys.toList().forEach(::resolve)
    }
}
