package app.aaps.pump.omnipod.common.alerts

import app.aaps.pump.omnipod.common.bledriver.pod.definition.AlarmType
import app.aaps.pump.omnipod.common.bledriver.pod.definition.AlertType
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

/** Every fault and every alert slot of the pod has a kind, and each kind that stops or hides the insulin rings. */
class OmnipodAlertKindTest {

    @Test
    fun everyFaultHasAKind() {
        AlarmType.entries.filter { it != AlarmType.NONE }.forEach { fault ->
            assertThat(OmnipodAlertKind.of(fault)).isNotNull()
        }
        assertThat(OmnipodAlertKind.of(AlarmType.NONE)).isNull()
    }

    @Test
    fun theFaultGroupsHaveTheirKinds() {
        assertThat(OmnipodAlertKind.of(AlarmType.ALARM_OCCLUDED)).isEqualTo(OmnipodAlertKind.OCCLUSION)
        assertThat(OmnipodAlertKind.of(AlarmType.ALARM_EMPTY_RESERVOIR)).isEqualTo(OmnipodAlertKind.EMPTY_RESERVOIR)
        assertThat(OmnipodAlertKind.of(AlarmType.ALARM_PUMP_EXPIRED)).isEqualTo(OmnipodAlertKind.POD_EXPIRED)
        assertThat(OmnipodAlertKind.of(AlarmType.ALARM_ALERT0)).isEqualTo(OmnipodAlertKind.POD_SHUT_OFF)
        assertThat(OmnipodAlertKind.of(AlarmType.ALARM_ALERT7)).isEqualTo(OmnipodAlertKind.POD_SHUT_OFF)
        // A fault AAPS cannot read is still a stopped pod
        assertThat(OmnipodAlertKind.of(AlarmType.UNKNOWN)).isEqualTo(OmnipodAlertKind.POD_ERROR)
    }

    @Test
    fun everySlotHasAKind() {
        AlertType.entries.forEach { slot -> assertThat(OmnipodAlertKind.of(slot)).isNotNull() }
        assertThat(OmnipodAlertKind.of(AlertType.EXPIRATION)).isEqualTo(OmnipodAlertKind.POD_EXPIRES)
        assertThat(OmnipodAlertKind.of(AlertType.EXPIRATION_IMMINENT)).isEqualTo(OmnipodAlertKind.POD_SHUTS_OFF_SOON)
        assertThat(OmnipodAlertKind.of(AlertType.USER_SET_EXPIRATION)).isEqualTo(OmnipodAlertKind.EXPIRY_REMINDER)
        assertThat(OmnipodAlertKind.of(AlertType.SUSPEND_ENDED)).isEqualTo(OmnipodAlertKind.DELIVERY_SUSPENDED)
        assertThat(OmnipodAlertKind.of(AlertType.UNKNOWN)).isEqualTo(OmnipodAlertKind.UNKNOWN_POD_ALERT)
    }

    @Test
    fun theKeysAreUniqueAndStable() {
        assertThat(OmnipodAlertKind.entries.map { it.key }).containsNoDuplicates()
        // Stored with the start time of the alert: never change these
        assertThat(OmnipodAlertKind.OCCLUSION.key).isEqualTo("occlusion")
        assertThat(OmnipodAlertKind.DELIVERY_SUSPENDED.key).isEqualTo("delivery_suspended")
    }

    @Test
    fun whatStopsOrHidesTheInsulinRings() {
        assertThat(OmnipodAlertKind.entries.filterNot { it.rings }).containsExactly(
            OmnipodAlertKind.LOW_RESERVOIR, OmnipodAlertKind.POD_EXPIRES, OmnipodAlertKind.POD_SHUTS_OFF_SOON,
            OmnipodAlertKind.AUTO_OFF_SOON, OmnipodAlertKind.EXPIRY_REMINDER
        )
        OmnipodAlertKind.entries.filter { it.isFault }.forEach { assertThat(it.rings).isTrue() }
    }
}
