package app.aaps.pump.omnipod.common.alerts

import app.aaps.core.interfaces.notifications.NotificationHandle
import app.aaps.core.interfaces.notifications.NotificationId
import app.aaps.core.interfaces.notifications.NotificationLevel
import app.aaps.core.interfaces.resources.ResourceHelper
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.pump.omnipod.common.R
import app.aaps.pump.omnipod.common.bledriver.pod.definition.AlarmType
import app.aaps.pump.omnipod.common.bledriver.pod.definition.AlertType
import app.aaps.pump.omnipod.common.bledriver.pod.definition.PdmFaultCategory
import app.aaps.pump.omnipod.common.keys.DashStringNonPreferenceKey
import app.aaps.shared.tests.FakeNotificationManager
import app.aaps.shared.tests.TestBase
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mock
import org.mockito.kotlin.any
import org.mockito.kotlin.doAnswer
import org.mockito.kotlin.eq
import org.mockito.kotlin.whenever

class OmnipodAlertsTest : TestBase() {

    @Mock lateinit var preferences: Preferences
    @Mock lateinit var dateUtil: DateUtil
    @Mock lateinit var rh: ResourceHelper

    private val cards = FakeNotificationManager()
    private var stored = ""
    private var now = START

    /** The slots each silence asked for, in order. */
    private val silenced = mutableListOf<Set<AlertType>>()
    private var podTakesIt = true
    private val silence: suspend (Set<AlertType>) -> Boolean = { silenced += it; podTakesIt }

    private lateinit var sut: OmnipodAlerts

    @BeforeEach
    fun setup() {
        whenever(preferences.get(DashStringNonPreferenceKey.AlertsRaisedAt)).thenAnswer { stored }
        doAnswer { stored = it.getArgument(1); null }.whenever(preferences).put(eq(DashStringNonPreferenceKey.AlertsRaisedAt), any<String>())
        whenever(dateUtil.now()).thenAnswer { now }
        whenever(rh.gs(any<TextRef>())).thenAnswer { it.getArgument<TextRef>(0).let { ref -> (ref as? TextRef.Literal)?.text ?: "kind title" } }
        whenever(rh.gs(eq(R.string.omnipod_common_pdm_notification_format), any(), any())).thenAnswer { "${it.getArgument<Any>(1)}: ${it.getArgument<Any>(2)}" }
        sut = newAlerts()
    }

    private fun newAlerts() = OmnipodAlerts(cards, rh, preferences, dateUtil, aapsLogger, CoroutineScope(Dispatchers.Unconfined))

    /** The app restarts: no card is left, the store is still there. */
    private fun restart() {
        cards.notifications.value.forEach { cards.dismiss(NotificationHandle(it.instanceKey)) }
        cards.posted.clear()
        sut = newAlerts()
    }

    private val open get() = cards.notifications.value
    private val kinds get() = sut.active.map { it.kind }

    /** Words that name the category and carry the ref, so a test sees which were used. */
    private val texts = object : PodFaultTexts {
        override fun title(category: PdmFaultCategory): TextRef = TextRef.Literal("title $category")
        override fun text(category: PdmFaultCategory, ref: String?): TextRef = TextRef.Literal("text $category $ref")
    }

    private fun state(
        podId: Long? = POD,
        activationComplete: Boolean = true,
        fault: AlarmType? = null,
        faultRef: String? = null,
        slots: Set<AlertType> = emptySet(),
        suspended: Boolean = false,
        changeRunning: Boolean = false,
        deactivating: Boolean = false
    ) = PodAlertState(podId, activationComplete, fault, faultRef, slots, suspended, changeRunning, deactivating)

    // ---- faults ---------------------------------------------------------------------------------------------------

    @Test
    fun aFaultIsACriticalConditionWithItsRefAndNoAction() {
        sut.update(state(fault = AlarmType.ALARM_OCCLUDED, faultRef = "17-01234-05606-020"), texts, silence)

        val alert = sut.active.single()
        assertThat(alert.kind).isEqualTo(OmnipodAlertKind.OCCLUSION)
        assertThat(open.single().level).isEqualTo(NotificationLevel.URGENT)
        assertThat(open.single().sound).isNotNull()
        assertThat(alert.raisedAt).isEqualTo(START)
        // A pod in fault alarms until it is deactivated: there is nothing to silence on it
        assertThat(open.single().actions).isEmpty()
        // In the words of the driver's device, with the ref for a support call
        assertThat(alert.title).isEqualTo(TextRef.Literal("title OCCLUDED"))
        assertThat(alert.text).isEqualTo(TextRef.Literal("text OCCLUDED 17-01234-05606-020"))
    }

    @Test
    fun aFaultWithoutAPdmCategoryIsAPodError() {
        sut.update(state(fault = AlarmType.UNKNOWN), texts, silence)

        val alert = sut.active.single()
        assertThat(alert.kind).isEqualTo(OmnipodAlertKind.POD_ERROR)
        assertThat(alert.title).isEqualTo(TextRef.Literal("title POD_ERROR"))
        assertThat(alert.text).isEqualTo(TextRef.Literal("text POD_ERROR null"))
    }

    @Test
    fun aPodAlertHasTheTitleOfItsKind() {
        sut.update(state(slots = setOf(AlertType.LOW_RESERVOIR)), texts, silence)

        assertThat(sut.active.single().title).isEqualTo(OmnipodAlertKind.LOW_RESERVOIR.title)
    }

    @Test
    fun aFaultHidesWhatElseThePodReports() {
        sut.update(state(fault = AlarmType.ALARM_EMPTY_RESERVOIR, slots = setOf(AlertType.LOW_RESERVOIR), suspended = true), texts, silence)

        assertThat(kinds).containsExactly(OmnipodAlertKind.EMPTY_RESERVOIR)
    }

    @Test
    fun aFaultDuringAPodChangeStillRings() {
        sut.update(state(activationComplete = false, fault = AlarmType.ALARM_PUMP_EXPIRED), texts, silence)

        assertThat(kinds).containsExactly(OmnipodAlertKind.POD_EXPIRED)
    }

    @Test
    fun theFaultEndsWhenThePodIsRemoved() {
        sut.update(state(fault = AlarmType.ALARM_OCCLUDED), texts, silence)

        sut.update(state(podId = null), texts, silence)

        assertThat(sut.active).isEmpty()
        assertThat(stored).isEmpty()
    }

    // ---- deactivation ---------------------------------------------------------------------------------------------

    @Test
    fun aFaultThatRingsIsGivenToTheDriverToAnnounceOnce() {
        assertThat(sut.update(state(fault = AlarmType.ALARM_OCCLUDED), texts, silence)).isEqualTo(AlarmType.ALARM_OCCLUDED)
        assertThat(sut.update(state(fault = AlarmType.ALARM_OCCLUDED), texts, silence)).isNull()

        restart()

        // It rings again after a restart, but the history has it already
        assertThat(sut.update(state(fault = AlarmType.ALARM_OCCLUDED), texts, silence)).isNull()
        assertThat(kinds).containsExactly(OmnipodAlertKind.OCCLUSION)
    }

    /** The code of the fault could not be read at first: the history also gets what it was. */
    @Test
    fun aFaultReadLaterIsAnnouncedAsWhatItIs() {
        sut.update(state(fault = AlarmType.UNKNOWN), texts, silence)

        assertThat(sut.update(state(fault = AlarmType.ALARM_OCCLUDED), texts, silence)).isEqualTo(AlarmType.ALARM_OCCLUDED)
        assertThat(kinds).containsExactly(OmnipodAlertKind.OCCLUSION)
        assertThat(open).hasSize(1)
    }

    @Test
    fun aFaultFoundDuringADeactivationDoesNotRingAndIsAnnouncedOnce() {
        val first = sut.update(state(fault = AlarmType.ALARM_OCCLUDED, deactivating = true), texts, silence)
        val again = sut.update(state(fault = AlarmType.ALARM_OCCLUDED, deactivating = true), texts, silence)

        assertThat(cards.posted).isEmpty()
        assertThat(stored).isEmpty()
        assertThat(first).isEqualTo(AlarmType.ALARM_OCCLUDED)
        assertThat(again).isNull()
    }

    @Test
    fun aFaultThatRangBeforeTheDeactivationStaysUntilThePodIsGone() {
        sut.update(state(fault = AlarmType.ALARM_OCCLUDED), texts, silence)

        val toAnnounce = sut.update(state(fault = AlarmType.ALARM_OCCLUDED, deactivating = true), texts, silence)

        assertThat(kinds).containsExactly(OmnipodAlertKind.OCCLUSION)
        assertThat(toAnnounce).isNull()
    }

    @Test
    fun aSlotFoundDuringADeactivationDoesNotRing() {
        val toAnnounce = sut.update(state(slots = setOf(AlertType.LOW_RESERVOIR), suspended = true, deactivating = true), texts, silence)

        assertThat(cards.posted).isEmpty()
        assertThat(toAnnounce).isNull()
    }

    @Test
    fun theNextPodAnnouncesItsOwnFault() {
        sut.update(state(fault = AlarmType.ALARM_OCCLUDED, deactivating = true), texts, silence)
        sut.update(state(podId = null), texts, silence)

        assertThat(sut.update(state(podId = POD + 1, fault = AlarmType.ALARM_OCCLUDED, deactivating = true), texts, silence))
            .isEqualTo(AlarmType.ALARM_OCCLUDED)
    }

    // ---- slots ----------------------------------------------------------------------------------------------------

    @Test
    fun eachSlotRaisesItsKindAndSilencesOnlyItsOwnSlot() {
        sut.update(state(slots = setOf(AlertType.LOW_RESERVOIR, AlertType.USER_SET_EXPIRATION)), texts, silence)

        assertThat(kinds).containsExactly(OmnipodAlertKind.LOW_RESERVOIR, OmnipodAlertKind.EXPIRY_REMINDER)
        val low = sut.active.single { it.kind == OmnipodAlertKind.LOW_RESERVOIR }
        assertThat(low.slotsToSilence).containsExactly(AlertType.LOW_RESERVOIR)
        // The pod beeps itself: the card has no sound
        assertThat(open.map { it.level }.distinct()).containsExactly(NotificationLevel.IMPORTANT)
        open.first().actions.single().action()
        assertThat(silenced).containsExactly(setOf(AlertType.LOW_RESERVOIR))
    }

    @Test
    fun theActionDoesNotEndTheAlertTheNextStatusDoes() {
        sut.update(state(slots = setOf(AlertType.LOW_RESERVOIR)), texts, silence)
        open.single().actions.single().action()

        assertThat(kinds).containsExactly(OmnipodAlertKind.LOW_RESERVOIR)

        sut.update(state(slots = emptySet()), texts, silence)

        assertThat(sut.active).isEmpty()
        assertThat(open).isEmpty()
    }

    @Test
    fun theUnknownSlotIsNeverSent() {
        sut.update(state(slots = setOf(AlertType.UNKNOWN)), texts, silence)

        // 0xff on the wire names every slot
        assertThat(open.single().actions).isEmpty()
    }

    @Test
    fun theExpirySlotDuringAPodChangeIsTheSetupTimerAndNotRaised() {
        sut.update(state(activationComplete = false, slots = setOf(AlertType.EXPIRATION)), texts, silence)

        assertThat(sut.active).isEmpty()
    }

    // ---- suspended ------------------------------------------------------------------------------------------------

    @Test
    fun aSuspendedPodRingsWhenNoChangeRuns() {
        sut.update(state(suspended = true), texts, silence)

        val alert = sut.active.single()
        assertThat(alert.kind).isEqualTo(OmnipodAlertKind.DELIVERY_SUSPENDED)
        assertThat(open.single().level).isEqualTo(NotificationLevel.URGENT)
        assertThat(open.single().sound).isNotNull()
        // No slot behind it: nothing to silence on the pod
        assertThat(open.single().actions).isEmpty()
    }

    @Test
    fun aSuspendThatIsAStepOfAProfileWriteDoesNotRing() {
        sut.update(state(suspended = true, changeRunning = true), texts, silence)

        assertThat(sut.active).isEmpty()
    }

    /** The pod was left stopped, and a new profile write fails again: the same alert stays, with its start time. */
    @Test
    fun aStopThatRangStaysWhileAChangeRunsAndIsNotANewOccurrence() {
        sut.update(state(suspended = true), texts, silence)
        now = START + 300_000

        sut.update(state(suspended = true, changeRunning = true), texts, silence)
        sut.update(state(suspended = true), texts, silence)

        assertThat(cards.posted).hasSize(1)
        assertThat(kinds).containsExactly(OmnipodAlertKind.DELIVERY_SUSPENDED)
        assertThat(sut.active.single().raisedAt).isEqualTo(START)
    }

    @Test
    fun aStopThatRangEndsWhenTheChangeStartsThePod() {
        sut.update(state(suspended = true), texts, silence)

        sut.update(state(suspended = true, changeRunning = true), texts, silence)
        sut.update(state(suspended = false, changeRunning = true), texts, silence)

        assertThat(sut.active).isEmpty()
        assertThat(open).isEmpty()
    }

    /** A profile write that failed left the pod stopped: its read came while it ran, so one more read must judge it. */
    @Test
    fun aStopNotRaisedYetAsksForARead() {
        sut.update(state(suspended = true, changeRunning = true), texts, silence)

        assertThat(sut.suspendedNotRaised(podSuspended = true)).isTrue()
    }

    @Test
    fun aStopThatIsRaisedAlreadyOrAPodThatRunsAsksForNoRead() {
        assertThat(sut.suspendedNotRaised(podSuspended = false)).isFalse()

        sut.update(state(suspended = true), texts, silence)

        assertThat(sut.suspendedNotRaised(podSuspended = true)).isFalse()
    }

    @Test
    fun aSuspendDuringAPodChangeDoesNotRing() {
        sut.update(state(activationComplete = false, suspended = true), texts, silence)

        assertThat(sut.active).isEmpty()
    }

    @Test
    fun theSuspendSlotsRingEvenWhileAChangeRuns() {
        sut.update(state(slots = setOf(AlertType.SUSPEND_ENDED), suspended = true, changeRunning = true), texts, silence)

        val alert = sut.active.single()
        assertThat(alert.kind).isEqualTo(OmnipodAlertKind.DELIVERY_SUSPENDED)
        open.single().actions.single().action()
        assertThat(silenced).containsExactly(setOf(AlertType.SUSPEND_ENDED))
    }

    // ---- start times ----------------------------------------------------------------------------------------------

    @Test
    fun aStatusWithTheSameAlertDoesNotMakeANewOccurrence() {
        sut.update(state(slots = setOf(AlertType.LOW_RESERVOIR)), texts, silence)
        now = START + 5 * 60_000L
        sut.update(state(slots = setOf(AlertType.LOW_RESERVOIR)), texts, silence)

        assertThat(sut.active.single().raisedAt).isEqualTo(START)
    }

    @Test
    fun aRestartRaisesTheSameOccurrenceAgain() {
        sut.update(state(slots = setOf(AlertType.LOW_RESERVOIR)), texts, silence)
        now = START + 60 * 60_000L

        restart()
        sut.update(state(slots = setOf(AlertType.LOW_RESERVOIR)), texts, silence)

        assertThat(sut.active.single().raisedAt).isEqualTo(START)
    }

    @Test
    fun anAlertThatEndedAndCameBackIsANewOccurrence() {
        sut.update(state(slots = setOf(AlertType.LOW_RESERVOIR)), texts, silence)
        sut.update(state(), texts, silence)
        now = START + 60 * 60_000L

        sut.update(state(slots = setOf(AlertType.LOW_RESERVOIR)), texts, silence)

        assertThat(sut.active.single().raisedAt).isEqualTo(now)
    }

    @Test
    fun theTimesOfAnotherPodAreNotUsed() {
        sut.update(state(slots = setOf(AlertType.LOW_RESERVOIR)), texts, silence)
        now = START + 60 * 60_000L

        restart()
        sut.update(state(podId = POD + 1, slots = setOf(AlertType.LOW_RESERVOIR)), texts, silence)

        assertThat(sut.active.single().raisedAt).isEqualTo(now)
    }

    // ---- the driver's own -----------------------------------------------------------------------------------------

    @Test
    fun deliveryNotConfirmedLastsUntilTheDriverEndsIt() {
        sut.update(state(), texts, silence)
        val text = TextRef.Literal("bolus 1.00 U")

        sut.deliveryNotConfirmed(true, text)
        sut.update(state(), texts, silence)

        val alert = sut.active.single()
        assertThat(alert.kind).isEqualTo(OmnipodAlertKind.DELIVERY_NOT_CONFIRMED)
        assertThat(open.single().level).isEqualTo(NotificationLevel.URGENT)
        assertThat(open.single().sound).isNotNull()
        assertThat(alert.text).isEqualTo(text)

        sut.deliveryNotConfirmed(false)

        assertThat(sut.active).isEmpty()
    }

    @Test
    fun theTimeDifferenceIsACondition() {
        sut.update(state(), texts, silence)

        sut.timeDifference(true)
        assertThat(kinds).containsExactly(OmnipodAlertKind.TIME_DIFFERENCE)

        sut.timeDifference(false)
        assertThat(sut.active).isEmpty()
    }

    @Test
    fun theMissingCertificateIsAConditionThatTheReportsOfThePodDoNotEnd() {
        sut.update(state(), texts, silence)

        sut.certificateMissing(true, TextRef.Literal("import it"))
        sut.update(state(), texts, silence)
        assertThat(kinds).containsExactly(OmnipodAlertKind.CERTIFICATE_MISSING)
        assertThat(sut.active.single().text).isEqualTo(TextRef.Literal("import it"))

        sut.certificateMissing(false)
        assertThat(sut.active).isEmpty()
    }

    @Test
    fun stoppingTheDriverLeavesNoAlertButKeepsTheTimes() {
        sut.update(state(slots = setOf(AlertType.LOW_RESERVOIR)), texts, silence)

        sut.resolveAll()

        assertThat(sut.active).isEmpty()
        assertThat(stored).isNotEmpty()
    }

    // ---- cards ----------------------------------------------------------------------------------------------------

    @Test
    fun aCardClosedByTheUserComesBackWhileTheInsulinIsStopped() {
        sut.update(state(suspended = true), texts, silence)
        cards.muteAllAlarms()
        sut.update(state(suspended = true), texts, silence)
        now += OmnipodAlerts.RING_AGAIN_MS - 1
        sut.update(state(suspended = true), texts, silence)
        assertThat(open).isEmpty()

        now += 1
        sut.update(state(suspended = true), texts, silence)

        assertThat(open).hasSize(1)
        assertThat(cards.posted).hasSize(2)
        assertThat(sut.active.single().raisedAt).isEqualTo(START)
    }

    @Test
    fun aClosedWarningDoesNotComeBack() {
        sut.update(state(slots = setOf(AlertType.LOW_RESERVOIR)), texts, silence)
        cards.dismiss(NotificationId.OMNIPOD_ALERT)
        repeat(3) {
            now += OmnipodAlerts.RING_AGAIN_MS
            sut.update(state(slots = setOf(AlertType.LOW_RESERVOIR)), texts, silence)
        }

        assertThat(cards.posted).hasSize(1)
    }

    /** The button closes the card in the app. A pod that did not take the command still has the alert. */
    @Test
    fun aSilenceThatFailedShowsTheCardAgain() {
        podTakesIt = false
        sut.update(state(slots = setOf(AlertType.LOW_RESERVOIR)), texts, silence)
        val button = open.single().actions.single()
        cards.dismiss(NotificationId.OMNIPOD_ALERT)

        button.action()

        assertThat(open).hasSize(1)
    }

    companion object {

        private const val START = 1_700_000_000_000L
        private const val POD = 0x1234567L
    }
}
