package app.aaps.plugins.source.libre2.alerts

import app.aaps.core.interfaces.notifications.NotificationId
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.plugins.source.libre2.Libre2Strings

/**
 * The kinds of the Libre 2 alerts.
 *
 * A Libre 2 sensor raises no alarm of its own over Bluetooth. The driver finds each problem from what the sensor sends:
 * the sensor state of the NFC scan, the quality of the values, the end of wear, and a link that the sensor refuses.
 * The glucose alarms have no kind: AAPS's own BG alarms raise those.
 *
 * @property notification how loud the alert is comes from it.
 * @property text the text of the alert. The first placeholder is the end of the serial number of the sensor.
 */
enum class Libre2AlertKind(val notification: NotificationId, val text: TextRef) {

    /** The sensor gives no usable value, or it has failed. */
    SENSOR_ERROR(NotificationId.LIBRE2_SENSOR_ERROR, Libre2Strings.libre2_alert_sensor_error_text),

    /** The sensor refuses the Bluetooth link. No reading until the user scans it again. */
    PAIRING_LOST(NotificationId.LIBRE2_PAIRING_LOST, Libre2Strings.libre2_alert_pairing_lost_text),

    /** The sensor ends in about 1 hour. The user has to start a new one. */
    SENSOR_ENDING(NotificationId.LIBRE2_SENSOR_EXPIRING, Libre2Strings.libre2_sensor_expiring),

    /** The wear time is over, but the sensor still gives values, for some hours at most. No reading after that. */
    SENSOR_OVERTIME(NotificationId.LIBRE2_SENSOR_OVERTIME, Libre2Strings.libre2_sensor_overtime),

    /** The wear time is over and the sensor gives no more values. No reading. */
    SENSOR_ENDED(NotificationId.LIBRE2_SENSOR_EXPIRED, Libre2Strings.libre2_sensor_expired)
}
