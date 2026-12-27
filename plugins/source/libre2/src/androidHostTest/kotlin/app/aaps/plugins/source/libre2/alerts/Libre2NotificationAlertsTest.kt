package app.aaps.plugins.source.libre2.alerts

import app.aaps.core.interfaces.notifications.NotificationHandle
import app.aaps.core.interfaces.notifications.NotificationId
import app.aaps.core.interfaces.notifications.NotificationLevel
import app.aaps.core.interfaces.notifications.NotificationManager
import app.aaps.core.keys.interfaces.TextRef
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.doReturnConsecutively
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.times
import org.mockito.kotlin.verify

class Libre2NotificationAlertsTest {

    private val first = NotificationHandle(1)
    private val second = NotificationHandle(2)
    private val manager: NotificationManager = mock {
        on { post(any(), any<TextRef>(), any(), any(), any(), any(), anyOrNull(), any(), anyOrNull()) } doReturnConsecutively listOf(first, second)
    }
    private val sut = Libre2NotificationAlerts(manager)

    private fun alert(key: String, kind: Libre2AlertKind = Libre2AlertKind.SENSOR_ERROR) = Libre2Alert(kind, key, kind.text, 5_000L)

    @Test
    fun anAlertIsPostedWithTheTimeItWasRaised() {
        sut.raise(alert("a", Libre2AlertKind.PAIRING_LOST))

        verify(manager).post(
            eq(NotificationId.LIBRE2_PAIRING_LOST), eq(Libre2AlertKind.PAIRING_LOST.text), eq(NotificationLevel.IMPORTANT),
            eq(0), eq(5_000L), eq(0L), eq(null), eq(emptyList()), eq(null)
        )
    }

    @Test
    fun twoSensorsWithTheSameProblemAreResolvedOneByOne() {
        sut.raise(alert("a"))
        sut.raise(alert("b"))
        sut.resolve("b")

        verify(manager).dismiss(second)
        verify(manager, never()).dismiss(first)
    }

    @Test
    fun raisingTheSameKeyAgainReplacesTheNotification() {
        sut.raise(alert("a"))
        sut.raise(alert("a"))
        verify(manager).dismiss(first)

        sut.resolve("a")
        sut.resolve("a")
        verify(manager, times(1)).dismiss(second)
    }

    @Test
    fun resolveAllRemovesEachOne() {
        sut.raise(alert("a"))
        sut.raise(alert("b"))
        sut.resolveAll()

        verify(manager).dismiss(first)
        verify(manager).dismiss(second)
    }

    /** Two linked sensors can have the same problem, and each kind needs its own notification. */
    @Test
    fun eachKindHasItsOwnIdThatCanBeShownTwice() {
        assertThat(Libre2AlertKind.entries.map { it.notification }).containsNoDuplicates()
        Libre2AlertKind.entries.forEach { assertThat(it.notification.allowMultiple).isTrue() }
    }
}
