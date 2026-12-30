package app.aaps.pump.omnipod.common.alerts

import app.aaps.core.keys.interfaces.TextRef
import app.aaps.pump.omnipod.common.R
import app.aaps.pump.omnipod.common.bledriver.pod.definition.AlarmType
import app.aaps.pump.omnipod.common.bledriver.pod.definition.AlertType
import app.aaps.pump.omnipod.common.bledriver.pod.definition.PdmFaultCategory

/** What an alert means for the insulin delivery. It decides how loud the alert is. */
enum class PodAlertEffect {

    /** The insulin does not flow as AAPS thinks, or AAPS cannot tell. An alarm with sound. */
    NOW,

    /** The insulin still flows, but it stops soon. A card without sound, because the pod beeps itself. */
    SOON,

    /** Something for the user to plan. A card without sound. */
    ACTION
}

/**
 * The kinds of the alerts of an Omnipod Dash and an Omnipod 5. One list for both drivers, because they read the same
 * alert slots ([AlertType]) and the same faults ([AlarmType]). Eros does not use them.
 */
enum class OmnipodAlertKind(
    /** The start time of the alert is stored under it. Never change one. */
    val key: String,
    private val titleRes: Int,
    val effect: PodAlertEffect
) {

    // Pod faults ([AlarmType], grouped by PdmFaultCategory). The pod has stopped for good.
    OCCLUSION("occlusion", R.string.omnipod_common_alert_kind_occlusion, PodAlertEffect.NOW),
    EMPTY_RESERVOIR("empty_reservoir", R.string.omnipod_common_alert_kind_empty_reservoir, PodAlertEffect.NOW),
    POD_EXPIRED("pod_expired", R.string.omnipod_common_alert_kind_pod_expired, PodAlertEffect.NOW),

    /**
     * `ALARM_ALERT0` to `ALARM_ALERT7`: an alert slot that was not answered stopped the pod. Not expected, because
     * AAPS does not program the slot that does this (`AUTO_OFF`). Kept so that every fault has a kind and rings.
     */
    POD_SHUT_OFF("pod_shut_off", R.string.omnipod_common_alert_kind_pod_shut_off, PodAlertEffect.NOW),

    /** Every other fault code. The code is in the text. */
    POD_ERROR("pod_error", R.string.omnipod_common_alert_kind_pod_error, PodAlertEffect.NOW),

    // The pod's alert slots ([AlertType]). The insulin still flows.
    LOW_RESERVOIR("low_reservoir", R.string.omnipod_common_alert_low_reservoir, PodAlertEffect.SOON),

    /** The `EXPIRATION` slot: plan a pod change. Not during the activation, where the slot is the timer to finish it. */
    POD_EXPIRES("pod_expires", R.string.omnipod_common_alert_expiration_advisory, PodAlertEffect.SOON),

    /** The `EXPIRATION_IMMINENT` slot: the insulin stops soon. A kind of its own, so it is not silenced with the first. */
    POD_SHUTS_OFF_SOON("pod_shuts_off_soon", R.string.omnipod_common_alert_kind_pod_shuts_off_soon, PodAlertEffect.SOON),

    /** The `USER_SET_EXPIRATION` slot: the reminder the user set. */
    EXPIRY_REMINDER("expiry_reminder", R.string.omnipod_common_alert_kind_expiry_reminder, PodAlertEffect.ACTION),

    /** The `AUTO_OFF` slot. Not expected, because AAPS does not program it. Kept so that every slot has a kind. */
    AUTO_OFF_SOON("auto_off_soon", R.string.omnipod_common_alert_shutdown_imminent, PodAlertEffect.SOON),

    /** The pod is suspended and nobody means it to be, or it reports one of the two suspend slots. */
    DELIVERY_SUSPENDED("delivery_suspended", R.string.omnipod_common_alert_delivery_suspended, PodAlertEffect.NOW),

    /** The `MULTI_COMMAND` slot and a slot AAPS does not know. Not known to do no harm, so NOW until seen on a pod. */
    UNKNOWN_POD_ALERT("unknown_pod_alert", R.string.omnipod_common_alert_unknown_alert, PodAlertEffect.NOW),

    // Raised by the driver, not reported by the pod.
    /** A dose command whose result is not known yet. Resolved when a status read settles it. */
    DELIVERY_NOT_CONFIRMED("delivery_not_confirmed", R.string.omnipod_common_alert_kind_delivery_not_confirmed, PodAlertEffect.NOW),

    /** The pod time is wrong and AAPS could not set it: the basal runs at the wrong time of day. */
    TIME_DIFFERENCE("time_difference", R.string.omnipod_common_alert_kind_time_difference, PodAlertEffect.NOW),

    /** Omnipod 5 only: this phone has no certificate of the pod, so AAPS cannot reach it and cannot dose. */
    CERTIFICATE_MISSING("certificate_missing", R.string.omnipod_common_alert_kind_certificate_missing, PodAlertEffect.NOW);

    val title: TextRef get() = TextRef.AndroidRes(titleRes)

    /** Whether it rings, and rings again when the user closed it and the cause is still there. */
    val rings: Boolean get() = effect == PodAlertEffect.NOW

    /** Whether it is a fault: the pod has stopped for good. */
    val isFault: Boolean get() = this == OCCLUSION || this == EMPTY_RESERVOIR || this == POD_EXPIRED || this == POD_SHUT_OFF || this == POD_ERROR

    /** Whether the pod reports it (a fault or a slot), and not the driver. */
    val fromPod: Boolean get() = this != DELIVERY_NOT_CONFIRMED && this != TIME_DIFFERENCE && this != CERTIFICATE_MISSING

    companion object {

        /** The kind a fault of the pod is shown as, or null for [AlarmType.NONE]. */
        fun of(fault: AlarmType): OmnipodAlertKind? =
            if (fault == AlarmType.NONE) null
            else when (fault.pdmFaultCategory) {
                PdmFaultCategory.OCCLUDED        -> OCCLUSION
                PdmFaultCategory.RESERVOIR_EMPTY -> EMPTY_RESERVOIR
                PdmFaultCategory.POD_EXPIRED     -> POD_EXPIRED
                PdmFaultCategory.AUTO_OFF        -> POD_SHUT_OFF
                // UNKNOWN has no category: the pod reported a fault AAPS cannot read
                PdmFaultCategory.POD_ERROR, null -> POD_ERROR
            }

        /** The kind an alert slot of the pod is shown as. */
        fun of(slot: AlertType): OmnipodAlertKind = when (slot) {
            AlertType.LOW_RESERVOIR       -> LOW_RESERVOIR
            AlertType.EXPIRATION          -> POD_EXPIRES
            AlertType.EXPIRATION_IMMINENT -> POD_SHUTS_OFF_SOON
            AlertType.USER_SET_EXPIRATION -> EXPIRY_REMINDER
            AlertType.AUTO_OFF            -> AUTO_OFF_SOON
            AlertType.SUSPEND_IN_PROGRESS,
            AlertType.SUSPEND_ENDED       -> DELIVERY_SUSPENDED

            AlertType.MULTI_COMMAND,
            AlertType.UNKNOWN             -> UNKNOWN_POD_ALERT
        }
    }
}
