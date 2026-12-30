package app.aaps.pump.omnipod.common.alerts

import app.aaps.core.interfaces.di.ApplicationScope
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.notifications.AlarmSound
import app.aaps.core.interfaces.notifications.NotificationAction
import app.aaps.core.interfaces.notifications.NotificationHandle
import app.aaps.core.interfaces.notifications.NotificationId
import app.aaps.core.interfaces.notifications.NotificationLevel
import app.aaps.core.interfaces.notifications.NotificationManager
import app.aaps.core.interfaces.resources.ResourceHelper
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.pump.omnipod.common.R
import app.aaps.pump.omnipod.common.bledriver.pod.definition.AlarmType
import app.aaps.pump.omnipod.common.bledriver.pod.definition.AlertType
import app.aaps.pump.omnipod.common.bledriver.pod.definition.PdmFaultCategory
import app.aaps.pump.omnipod.common.keys.DashStringNonPreferenceKey
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * What the alerts need to know of the pod. The driver makes it from its pod state after each answer of the pod, and
 * in `onStart` from the stored pod state.
 */
data class PodAlertState(
    /** The pod's unique id, or null when there is no pod. The stored start times belong to this pod. */
    val podId: Long?,
    /** False while a pod change runs: the pod uses some slots for other things then. */
    val activationComplete: Boolean,
    /** The pod's fault, or null (or [AlarmType.NONE]) when there is none. */
    val fault: AlarmType?,
    /** The PDM-style reference of the fault ("Ref: ..."), shown for support calls. */
    val faultRef: String?,
    /** The alert slots the pod reports as active. */
    val activeSlots: Set<AlertType>,
    /** The delivery status the pod reports is SUSPENDED. Not the driver's own flag. */
    val suspended: Boolean,
    /** A profile write, a time change or a pod change runs now: a suspend is a step of it. */
    val deliveryChangeRunning: Boolean,
    /**
     * A deactivation waits in the queue or runs: the pod goes out, so what it reports now is no news. No new alert
     * rings; one that already rang stays until the pod is gone.
     */
    val deactivating: Boolean
)

/** An alert that holds now. [title] and [text] say what the user sees, [raisedAt] when it started. */
data class PodAlert(
    val kind: OmnipodAlertKind,
    val title: TextRef,
    val text: TextRef?,
    val raisedAt: Long,
    /** The slots that the button on the card silences on the pod. Empty when no slot is behind the alert. */
    val slotsToSilence: Set<AlertType>
)

/**
 * How the Omnipod Dash and Omnipod 5 drivers tell the user what the pod reports, as AAPS notifications.
 *
 * Every alert lasts as long as its cause: the pod holds a fault until it is deactivated and a slot until it is
 * silenced, and reports both in each status ([update]). The driver's own three ([deliveryNotConfirmed],
 * [timeDifference], [certificateMissing]) last until the driver knows that they are over.
 *
 * A status that reports the same alert again does not ring again. When the user closed the card of an alert that rings
 * ([OmnipodAlertKind.rings]) and its cause is still there, it rings again after [RING_AGAIN_MS].
 *
 * When an alert started is kept in [DashStringNonPreferenceKey.AlertsRaisedAt], with the pod's id, so the same
 * occurrence keeps its time after an app restart, and its fault is not written to the history twice.
 */
@SingleIn(AppScope::class)
@Inject
class OmnipodAlerts(
    private val notificationManager: NotificationManager,
    private val rh: ResourceHelper,
    private val preferences: Preferences,
    private val dateUtil: DateUtil,
    private val aapsLogger: AAPSLogger,
    @ApplicationScope private val appScope: CoroutineScope
) {

    /** An active alert and its card. [closedAt] is when the card was first found closed by the user, else null. */
    private class Shown(val alert: PodAlert, val handle: NotificationHandle, var closedAt: Long? = null)

    private val shown = mutableMapOf<OmnipodAlertKind, Shown>()

    /** The alerts that hold now, also those with a card that the user closed. In the order they started to show. */
    val active: List<PodAlert> @Synchronized get() = shown.values.map { it.alert }

    /** The pod of the last [update]. The driver's own alerts are stored under it. */
    @Volatile private var podId: Long? = null

    /** The fault given to the driver to announce. Once per pod and kind. */
    private var faultAnnounced: Pair<Long, OmnipodAlertKind>? = null

    /**
     * Raises what the pod reports in [state] and resolves what it no longer reports. A fault has the title and text of
     * [faultTexts], in the words of the user's own device. [silence] silences the given
     * slots on the pod through the command queue, and returns whether the pod took it. It is the action of each slot's
     * alert. Its alert is resolved by the next [update] that no longer shows the slot, not by the action.
     *
     * Returns the fault that the driver must write to the history as an announcement: a fault that is new, also when it
     * does not ring because it was found while [PodAlertState.deactivating]. Once for each fault; else null.
     */
    @Synchronized
    fun update(state: PodAlertState, faultTexts: PodFaultTexts, silence: suspend (Set<AlertType>) -> Boolean): AlarmType? {
        if (state.podId == null) {
            podRemoved()
            return null
        }
        podId = state.podId
        val wanted = podAlerts(state)
        var newFault: AlarmType? = null
        OmnipodAlertKind.entries.filter { it.fromPod }.forEach { kind ->
            val slots = wanted[kind]
            if (slots != null && kind.isFault && isNews(kind, state.podId)) newFault = state.fault
            when {
                slots == null                              -> end(kind)
                // The user changes the pod already: only what rang before stays
                state.deactivating && active(kind) == null -> Unit

                kind.isFault                               -> {
                    // UNKNOWN has no PDM category: it is a pod error
                    val category = state.fault?.pdmFaultCategory ?: PdmFaultCategory.POD_ERROR
                    raise(kind, title = faultTexts.title(category), text = faultTexts.text(category, state.faultRef))
                }

                // UNKNOWN is 0xff on the wire, which names every slot: never send it
                else                                       -> raise(kind, text = null, slots = slots - AlertType.UNKNOWN, silence = silence)
            }
        }
        ringAgain(silence)
        return newFault
    }

    /** Whether the fault [kind] of the pod [pod] was not given to the driver yet. It counts as given after this. */
    private fun isNews(kind: OmnipodAlertKind, pod: Long): Boolean {
        val fault = pod to kind
        if (faultAnnounced == fault) return false
        faultAnnounced = fault
        // It rang before the app started again
        return active(kind) == null && kind.key !in storedRaisedAt()
    }

    /**
     * The result of a dose command is not known, or is known again. [text] says which command, with its amount. While
     * [active], the alert stays; the driver ends it when a status read settled the command.
     */
    @Synchronized
    fun deliveryNotConfirmed(active: Boolean, text: TextRef? = null) {
        if (active) raise(OmnipodAlertKind.DELIVERY_NOT_CONFIRMED, text)
        else end(OmnipodAlertKind.DELIVERY_NOT_CONFIRMED)
    }

    /**
     * The pod time is wrong and AAPS could not set it, or it is right again. The text says that the loop waits for the
     * time update, as the loop is not allowed to run until then.
     */
    @Synchronized
    fun timeDifference(active: Boolean) {
        if (active) raise(OmnipodAlertKind.TIME_DIFFERENCE, TextRef.AndroidRes(R.string.omnipod_common_automatic_time_update_failed))
        else end(OmnipodAlertKind.TIME_DIFFERENCE)
    }

    /** This phone has no certificate of the pod in use, or it has one again. [text] says which one, and what to do. */
    @Synchronized
    fun certificateMissing(active: Boolean, text: TextRef? = null) {
        if (active) raise(OmnipodAlertKind.CERTIFICATE_MISSING, text)
        else end(OmnipodAlertKind.CERTIFICATE_MISSING)
    }

    /**
     * Whether a status read is needed to judge a stop of the pod: the pod reported [podSuspended], but "delivery
     * suspended" is not raised. A failed profile write, time change or resume can leave the pod stopped. The driver's
     * status read in that command came while the command still ran, and then a stop is a step of the change, not an
     * alert. Without one more read after the command, the alert would wait for the next read of the loop.
     */
    @Synchronized
    fun suspendedNotRaised(podSuspended: Boolean): Boolean = podSuspended && active(OmnipodAlertKind.DELIVERY_SUSPENDED) == null

    /** The driver stops: none of its alerts is left. They come back with the stored pod state at the next start. */
    @Synchronized
    fun resolveAll() {
        shown.values.forEach { notificationManager.dismiss(it.handle) }
        shown.clear()
    }

    /** The pod was deactivated or discarded: nothing of it is left. */
    @Synchronized
    fun podRemoved() {
        if (shown.isNotEmpty()) aapsLogger.debug(LTag.PUMP, "Pod removed: its alerts are resolved")
        resolveAll()
        preferences.put(DashStringNonPreferenceKey.AlertsRaisedAt, "")
        podId = null
        faultAnnounced = null
    }

    /** The kinds the pod's state asks for, with the slots behind each. A fault has none. */
    private fun podAlerts(state: PodAlertState): Map<OmnipodAlertKind, Set<AlertType>> {
        val wanted = mutableMapOf<OmnipodAlertKind, Set<AlertType>>()
        val faultKind = state.fault?.let { OmnipodAlertKind.of(it) }
        if (faultKind != null) {
            // The pod has stopped for good and alarms until it is deactivated: what else it reports does not matter
            wanted[faultKind] = emptySet()
            return wanted
        }
        // During a pod change the pod uses the EXPIRATION slot as the timer to finish the setup, and a suspend is a
        // step of the change
        if (!state.activationComplete) return wanted
        state.activeSlots.forEach { slot ->
            val kind = OmnipodAlertKind.of(slot)
            wanted[kind] = (wanted[kind] ?: emptySet()) + slot
        }
        // While a change of the delivery runs, a stop is a step of it and does not ring. A stop that rang before the
        // change stays: it ends when the pod delivers again, not when a try to start it begins. Else a write that
        // fails again would raise it as a new alert, without the silence the user gave.
        val stopCounts = !state.deliveryChangeRunning || active(OmnipodAlertKind.DELIVERY_SUSPENDED) != null
        if (state.suspended && stopCounts && OmnipodAlertKind.DELIVERY_SUSPENDED !in wanted)
            wanted[OmnipodAlertKind.DELIVERY_SUSPENDED] = emptySet()
        return wanted
    }

    private fun raise(
        kind: OmnipodAlertKind,
        text: TextRef?,
        title: TextRef = kind.title,
        slots: Set<AlertType> = emptySet(),
        silence: (suspend (Set<AlertType>) -> Boolean)? = null
    ) {
        val before = shown[kind]
        val alert = PodAlert(kind, title, text, before?.alert?.raisedAt ?: raisedAt(kind), slots)
        // A pod repeats itself in each status. The same card is not posted twice: that would start the sound again.
        if (before?.alert == alert) return
        if (before == null) aapsLogger.debug(LTag.PUMP, "Pod alert: ${kind.name}")
        before?.let { notificationManager.dismiss(it.handle) }
        show(alert, silence)
    }

    private fun show(alert: PodAlert, silence: (suspend (Set<AlertType>) -> Boolean)?) {
        val title = rh.gs(alert.title)
        val button = silence?.takeIf { alert.slotsToSilence.isNotEmpty() }?.let {
            NotificationAction(TextRef.AndroidRes(R.string.omnipod_common_alert_action_silence)) { silenceOnPod(alert, it) }
        }
        shown[alert.kind] = Shown(
            alert,
            notificationManager.post(
                id = NotificationId.OMNIPOD_ALERT,
                text = alert.text?.let { rh.gs(R.string.omnipod_common_pdm_notification_format, title, rh.gs(it)) } ?: title,
                level = if (alert.kind.rings) NotificationLevel.URGENT else NotificationLevel.IMPORTANT,
                date = alert.raisedAt,
                sound = if (alert.kind.rings) AlarmSound.BOLUS_ERROR else null,
                actions = listOfNotNull(button)
            )
        )
    }

    /** The button on the card, which closes the card. When the pod did not take it, the alert is shown again. */
    private fun silenceOnPod(alert: PodAlert, silence: suspend (Set<AlertType>) -> Boolean) {
        appScope.launch {
            if (!silence(alert.slotsToSilence)) showAgain(alert, silence)
        }
    }

    @Synchronized
    private fun showAgain(alert: PodAlert, silence: suspend (Set<AlertType>) -> Boolean) {
        val current = shown[alert.kind] ?: return
        aapsLogger.warn(LTag.PUMP, "Pod alert not silenced on the pod: ${alert.kind.name}")
        notificationManager.dismiss(current.handle)
        show(current.alert, silence)
    }

    /** Rings again for each alert that rings, whose cause is still there and whose card the user closed some time ago. */
    private fun ringAgain(silence: suspend (Set<AlertType>) -> Boolean) {
        val open = notificationManager.notifications.value.map { it.instanceKey }.toSet()
        val now = dateUtil.now()
        shown.values.filter { it.alert.kind.rings && it.handle.instanceKey !in open }.forEach { closed ->
            val since = closed.closedAt ?: now.also { closed.closedAt = it }
            if (now - since >= RING_AGAIN_MS) {
                aapsLogger.debug(LTag.PUMP, "Pod alert rings again: ${closed.alert.kind.name}")
                show(closed.alert, silence)
            }
        }
    }

    private fun end(kind: OmnipodAlertKind) {
        shown.remove(kind)?.let {
            aapsLogger.debug(LTag.PUMP, "Pod alert ended: ${kind.name}")
            notificationManager.dismiss(it.handle)
        }
        storeRaisedAt(kind, null)
    }

    private fun active(kind: OmnipodAlertKind): PodAlert? = shown[kind]?.alert

    /** The stored start of this occurrence, else now, which is then stored. */
    private fun raisedAt(kind: OmnipodAlertKind): Long {
        storedRaisedAt()[kind.key]?.let { return it }
        return dateUtil.now().also { storeRaisedAt(kind, it) }
    }

    /**
     * The stored start times of this pod's alerts. Written as `podId|key=time,key=time`: the times of another pod (the
     * pod changed while the app did not run) are not used.
     */
    private fun storedRaisedAt(): Map<String, Long> {
        val stored = preferences.get(DashStringNonPreferenceKey.AlertsRaisedAt)
        val pod = stored.substringBefore('|', missingDelimiterValue = "")
        if (pod.isEmpty() || pod != podId?.toString()) return emptyMap()
        return stored.substringAfter('|').split(',').mapNotNull { entry ->
            val key = entry.substringBefore('=')
            val time = entry.substringAfter('=', missingDelimiterValue = "").toLongOrNull()
            if (key.isEmpty() || time == null) null else key to time
        }.toMap()
    }

    private fun storeRaisedAt(kind: OmnipodAlertKind, raisedAt: Long?) {
        val pod = podId ?: return
        val current = storedRaisedAt()
        if (raisedAt == null && kind.key !in current) return
        val updated = if (raisedAt == null) current - kind.key else current + (kind.key to raisedAt)
        preferences.put(
            DashStringNonPreferenceKey.AlertsRaisedAt,
            if (updated.isEmpty()) "" else "$pod|" + updated.entries.joinToString(",") { "${it.key}=${it.value}" }
        )
    }

    companion object {

        /** How long a ringing alert stays silent after the user closed it: the time of the old "pod suspended" reminder. */
        const val RING_AGAIN_MS = 15 * 60 * 1000L
    }
}
