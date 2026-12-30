package app.aaps.pump.omnipod.omnipod5.emulator

import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.pump.ble.DeviceId
import app.aaps.core.interfaces.pump.ble.EmulatedBleCentral
import app.aaps.core.interfaces.pump.emulator.PumpEmulators
import app.aaps.pump.omnipod.common.bledriver.comm.session.Connected
import app.aaps.pump.omnipod.common.bledriver.comm.session.NotConnected
import app.aaps.pump.omnipod.common.bledriver.comm.exceptions.FailedToConnectException
import app.aaps.pump.omnipod.common.bledriver.comm.exceptions.MessageIOException
import app.aaps.pump.omnipod.common.bledriver.comm.exceptions.ScanException
import app.aaps.pump.omnipod.common.bledriver.event.PodEvent
import app.aaps.pump.omnipod.common.bledriver.pod.command.DeactivateCommand
import app.aaps.pump.omnipod.common.bledriver.pod.command.GetStatusCommand
import app.aaps.pump.omnipod.common.bledriver.pod.command.GetVersionCommand
import app.aaps.pump.omnipod.common.bledriver.pod.command.ProgramBolusCommand
import app.aaps.pump.omnipod.common.bledriver.pod.command.base.Command
import app.aaps.pump.omnipod.common.bledriver.pod.definition.PodStatus
import app.aaps.pump.omnipod.common.bledriver.pod.definition.ProgramReminder
import app.aaps.pump.omnipod.common.bledriver.pod.response.DefaultStatusResponse
import app.aaps.pump.omnipod.common.bledriver.pod.response.PodInfoActivationTimeResponse
import app.aaps.pump.omnipod.common.bledriver.pod.response.PodInfoTriggeredAlertsResponse
import app.aaps.pump.omnipod.common.bledriver.pod.response.Response
import app.aaps.pump.omnipod.common.bledriver.pod.response.ResponseType
import app.aaps.pump.omnipod.common.bledriver.pod.response.VersionResponse
import app.aaps.pump.omnipod.emulator.PodEmulatorPeripheral
import app.aaps.pump.omnipod.omnipod5.bledriver.comm.O5BleManagerImpl
import app.aaps.pump.omnipod.omnipod5.bledriver.comm.central.O5CentralRadio
import app.aaps.pump.omnipod.omnipod5.bledriver.pod.security.SecureO5RegistrationStorage
import app.aaps.pump.omnipod.omnipod5.bledriver.pod.state.InMemoryO5PodStateManager
import app.aaps.pump.omnipod.omnipod5.bledriver.pod.state.O5PodStateManager
import app.aaps.pump.omnipod.omnipod5.bledriver.pod.util.P256KeyGenerator
import app.aaps.pump.omnipod.omnipod5.di.O5EmulatedPod
import app.aaps.shared.tests.AAPSLoggerTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.kotlin.mock
import kotlin.time.Duration.Companion.milliseconds

/**
 * The Omnipod 5 driver's real Bluetooth manager and its radio on Bluetooth version 2 ([O5CentralRadio]) against the
 * emulated pod, through a central with no radio: the scan, the larger MTU, the P-256 pairing with its encrypted
 * certificate messages, the EAP-AKA session, the AID setup commands, and plain and signed commands with their answers,
 * whose CRC and sequence number the driver checks. A wrong byte on either side fails here, on the JVM.
 */
class O5EmulatorLinkTest {

    private val aapsLogger = AAPSLoggerTest()
    private val config: Config = mock()
    private val p256KeyGenerator = P256KeyGenerator()

    private lateinit var podState: InMemoryO5PodStateManager
    private lateinit var central: EmulatedBleCentral
    private lateinit var pod: PodEmulatorPeripheral
    private lateinit var manager: O5BleManagerImpl
    private var sequence = 0

    @BeforeEach
    fun setUp() {
        podState = InMemoryO5PodStateManager()
        // The central of the app's emulator mode: its one device is the emulated pod.
        central = O5EmulatedPod.central(aapsLogger, config, PumpEmulators(), p256KeyGenerator)
        pod = central.devices.single() as PodEmulatorPeripheral
        val radio = O5CentralRadio(central, aapsLogger, config, podState, p256KeyGenerator, scanDuration = SCAN_DURATION)
        manager = O5BleManagerImpl(aapsLogger, podState, config, radio, mock<SecureO5RegistrationStorage>(), p256KeyGenerator)
    }

    @Test
    fun `the driver pairs a new pod and both sides hold the same key`() {
        val events = manager.pairNewPod().toList().blockingGet()

        assertTrue(events.any { it is PodEvent.Paired })
        assertEquals(PodEvent.Connected, events.last())
        assertNotNull(podState.ltk)
        assertTrue(podState.ltk!!.contentEquals(pod.emulator.state.ltk))
        assertEquals(pod.emulator.state.address, podState.bluetoothAddress)
        assertEquals(Connected, manager.getStatus())
        assertEquals(O5PodStateManager.BluetoothConnectionState.CONNECTED, podState.bluetoothConnectionState)
    }

    @Test
    fun `a paired pod is not found by a scan for a new pod`() {
        manager.pairNewPod().blockingSubscribe()
        manager.disconnect(true)
        // As after "Discard Pod": the driver has no pod, but the pod is still paired with its controller.
        podState.reset()

        manager.pairNewPod().test().assertError { it is ScanException && it.message == "No pairable OMNIPOD_5 pod found" }
    }

    @Test
    fun `a pod out of range cannot be connected until it is back`() {
        manager.pairNewPod().blockingSubscribe()
        manager.disconnect(false)
        assertTrue(pod.setOutOfRange(true))

        manager.connect(SHORT_CONNECT_TIMEOUT_MS).test().assertError(FailedToConnectException::class.java)
        assertEquals(O5PodStateManager.BluetoothConnectionState.DISCONNECTED, podState.bluetoothConnectionState)

        assertTrue(pod.setOutOfRange(false))
        manager.connect(CONNECT_TIMEOUT_MS).blockingSubscribe()
        assertTrue(send(status(ResponseType.StatusResponseType.DEFAULT_STATUS_RESPONSE)) is DefaultStatusResponse)
    }

    @Test
    fun `a pod whose address came from another phone is found again`() {
        val address = pairAndMoveToAnotherPhone()

        val events = manager.connect(CONNECT_TIMEOUT_MS).toList().blockingGet()

        assertEquals(PodEvent.Connected, events.last())
        assertEquals(address, podState.bluetoothAddress)
        assertTrue(send(status(ResponseType.StatusResponseType.DEFAULT_STATUS_RESPONSE)) is DefaultStatusResponse)
        // The next connect needs no scan.
        manager.disconnect(false)
        assertTrue(manager.connect(CONNECT_TIMEOUT_MS).toList().blockingGet().any { it is PodEvent.BluetoothConnected && it.bluetoothAddress == address })
    }

    @Test
    fun `a moved pod out of range is found when it is back`() {
        val address = pairAndMoveToAnotherPhone()
        assertTrue(pod.setOutOfRange(true))

        val error = connectError(SHORT_CONNECT_TIMEOUT_MS)
        assertTrue(error is ScanException && error.message == "The paired OMNIPOD_5 pod was not found", "$error")
        assertEquals(ADDRESS_ON_THE_OLD_PHONE, podState.bluetoothAddress)

        assertTrue(pod.setOutOfRange(false))
        manager.connect(CONNECT_TIMEOUT_MS).toList().blockingGet()
        assertEquals(address, podState.bluetoothAddress)
    }

    @Test
    fun `a pod that does not have our key is not taken for ours`() {
        pairAndMoveToAnotherPhone()
        pod.emulator.state.ltk = ByteArray(16) { 0x55 }

        assertNotNull(connectError(CONNECT_TIMEOUT_MS))

        assertEquals(ADDRESS_ON_THE_OLD_PHONE, podState.bluetoothAddress)
        assertEquals(NotConnected, manager.getStatus())
    }

    private fun connectError(timeoutMs: Long): Throwable? = manager.connect(timeoutMs).materialize().toList().blockingGet().last().error

    /** As after a settings import on another phone: the pod runs, and its stored address means nothing here. Returns the address that works here. */
    private fun pairAndMoveToAnotherPhone(): String {
        manager.pairNewPod().blockingSubscribe()
        manager.closeLink()
        val address = requireNotNull(podState.bluetoothAddress)
        podState.bluetoothAddress = ADDRESS_ON_THE_OLD_PHONE
        central.isKnown = { it != DeviceId(ADDRESS_ON_THE_OLD_PHONE) }
        return address
    }

    @Test
    fun `the AID setup commands and a plain command get their answers`() {
        manager.pairNewPod().blockingSubscribe()

        val version = send(GetVersionCommand.Builder().setSequenceNumber(next()).setUniqueId(GetVersionCommand.DEFAULT_UNIQUE_ID).build())
        assertEquals(PodStatus.FILLED, (version as VersionResponse).podStatus)
        assertEquals(5, version.productId.toInt())
        manager.sendAidSetupCommands().blockingAwait()
        assertTrue(send(status(ResponseType.StatusResponseType.DEFAULT_STATUS_RESPONSE)) is DefaultStatusResponse)
    }

    @Test
    fun `a signed insulin command is taken by the pod`() {
        manager.pairNewPod().blockingSubscribe()

        val answer = send(
            ProgramBolusCommand.Builder().setUniqueId(podId()).setSequenceNumber(next()).setNonce(NONCE)
                .setNumberOfUnits(2.6).setDelayBetweenPulsesInEighthSeconds(8)
                .setProgramReminder(ProgramReminder(atStart = false, atEnd = false, atInterval = 0)).build()
        )
        assertTrue(answer is DefaultStatusResponse)
        assertNotNull(pod.emulator.state.bolus)
    }

    @Test
    fun `the two status pages only the Omnipod 5 driver asks for are answered`() {
        manager.pairNewPod().blockingSubscribe()

        assertTrue(send(status(ResponseType.StatusResponseType.STATUS_RESPONSE_PAGE_1)) is PodInfoTriggeredAlertsResponse)
        assertTrue(send(status(ResponseType.StatusResponseType.STATUS_RESPONSE_PAGE_5)) is PodInfoActivationTimeResponse)
    }

    @Test
    fun `the open link returns a rejection for an alarm status read after deactivation`() {
        manager.pairNewPod().blockingSubscribe()

        val answer = send(DeactivateCommand.Builder().setUniqueId(podId()).setSequenceNumber(next()).setNonce(NONCE).build())
        assertEquals(PodStatus.DEACTIVATED, (answer as DefaultStatusResponse).podStatus)
        assertEquals(Connected, manager.getStatus())

        manager.sendCommand(status(ResponseType.StatusResponseType.ALARM_STATUS), Response::class).test().assertError { error ->
            error is MessageIOException &&
                error.message.orEmpty().contains("nakErrorType=ILLEGAL_CMD_STATE") &&
                error.message.orEmpty().contains("podStatus=DEACTIVATED")
        }
    }

    @Test
    fun `after a broken link the next connect makes a new session`() {
        manager.pairNewPod().blockingSubscribe()

        assertTrue(pod.breakLink())
        assertEquals(NotConnected, manager.getStatus())
        // The connection learns of the end of its link a moment later, and writes it to the pod state then.
        awaitTrue("the pod state says disconnected") { podState.bluetoothConnectionState == O5PodStateManager.BluetoothConnectionState.DISCONNECTED }

        manager.connect(CONNECT_TIMEOUT_MS).blockingSubscribe()
        assertTrue(send(status(ResponseType.StatusResponseType.DEFAULT_STATUS_RESPONSE)) is DefaultStatusResponse)
    }

    private fun awaitTrue(what: String, condition: () -> Boolean) {
        val end = System.currentTimeMillis() + CONNECT_TIMEOUT_MS
        while (!condition()) {
            check(System.currentTimeMillis() < end) { "Not in $CONNECT_TIMEOUT_MS ms: $what" }
            Thread.sleep(10)
        }
    }

    private fun next(): Short = (sequence++ and 0x0f).toShort()

    private fun podId(): Int = requireNotNull(podState.podId).toInt()

    private fun status(page: ResponseType.StatusResponseType) =
        GetStatusCommand.Builder().setUniqueId(podId()).setSequenceNumber(next()).setStatusResponseType(page).build()

    private fun send(command: Command): Response =
        manager.sendCommand(command, Response::class).toList().blockingGet()
            .filterIsInstance<PodEvent.ResponseReceived>().single().response

    private companion object {

        const val NONCE = 1229869870
        const val ADDRESS_ON_THE_OLD_PHONE = "11111111-2222-3333-4444-555555555555"
        const val CONNECT_TIMEOUT_MS = 5_000L
        const val SHORT_CONNECT_TIMEOUT_MS = 300L

        /** The real scan listens for 5 s. */
        val SCAN_DURATION = 200.milliseconds
    }
}
