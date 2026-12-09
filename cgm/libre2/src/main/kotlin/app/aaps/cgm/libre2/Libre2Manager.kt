package app.aaps.cgm.libre2

import android.content.Context
import android.nfc.Tag
import app.aaps.cgm.libre2.ble.Libre2BleListener
import app.aaps.cgm.libre2.ble.Libre2BleManager
import app.aaps.cgm.libre2.ble.Libre2ConnectionState
import app.aaps.cgm.libre2.keys.Libre2BooleanKey
import app.aaps.cgm.libre2.nativelib.Libre2Native
import app.aaps.cgm.libre2.nativelib.Libre2Result
import app.aaps.cgm.libre2.nfc.Libre2Nfc
import app.aaps.cgm.libre2.nfc.NfcFailure
import app.aaps.core.data.model.GV
import app.aaps.core.data.model.SourceSensor
import app.aaps.core.data.ue.Sources
import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.keys.interfaces.Preferences
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException

/** Result of one NFC scan, for the UI. */
sealed class Libre2ScanOutcome {
    data class Success(val serial: String, val activated: Boolean, val streaming: Boolean, val readings: Int) : Libre2ScanOutcome()
    data class Failure(val reason: String) : Libre2ScanOutcome()
}

/**
 * Owns the Libre 2 sensor: reads it over NFC, keeps the Bluetooth link and stores the values.
 *
 * Values are only written to the database while [setActive] is true, that is while the plugin is
 * the selected BG source. The native algorithm state is saved after every result, because the
 * algorithm smooths over time and needs its history.
 *
 * The sensor sends a value every minute. By default every one-minute value is stored, with the
 * trend arrow of the sensor. When [Libre2BooleanKey.FiveMinuteValues] is on, only one value every
 * five minutes is kept, with Trio's trend arrow, like the Trio iOS app (see [Libre2FiveMinuteFilter]).
 * The database, Nightscout, Health Connect and the screen all get the stored values.
 */
@SingleIn(AppScope::class)
@Inject
class Libre2Manager(
    context: Context,
    private val aapsLogger: AAPSLogger,
    private val dateUtil: DateUtil,
    private val preferences: Preferences,
    private val persistenceLayer: PersistenceLayer,
    private val store: Libre2SensorStore,
    private val healthConnect: Libre2HealthConnect
) : Libre2BleListener {

    private val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
    private val mutex = Mutex()
    private val nfc = Libre2Nfc(aapsLogger)
    private val ble = Libre2BleManager(context.applicationContext, aapsLogger, this)

    // Used only when the five-minute setting is on. It always sees every value, so it has the
    // trend history and the time of the last stored value when the setting is turned on. Guarded by [mutex].
    private val filter = Libre2FiveMinuteFilter()
    private var filterSeeded = false

    // Lazy, so building the DI graph does not read the disk.
    private val _sensor by lazy { MutableStateFlow(store.load()) }
    val sensor: StateFlow<Libre2Sensor?> by lazy { _sensor.asStateFlow() }

    private val _lastReading = MutableStateFlow<Libre2Reading?>(null)
    val lastReading: StateFlow<Libre2Reading?> = _lastReading.asStateFlow()

    val connectionState: StateFlow<Libre2ConnectionState> = ble.state
    val lastFrameTime: StateFlow<Long> = ble.lastFrameTime

    @Volatile private var active = false

    private val _pendingTag = MutableStateFlow<Tag?>(null)

    /** A tag the system gave to the app while it was opened by NFC. The Libre 2 screen reads it once. */
    val pendingTag: StateFlow<Tag?> = _pendingTag.asStateFlow()

    fun offerTag(tag: Tag) {
        _pendingTag.value = tag
    }

    fun clearPendingTag() {
        _pendingTag.value = null
    }

    /** Called by the plugin. When active, values go to the database and Bluetooth runs. */
    fun setActive(value: Boolean) {
        active = value
        if (value) startBle() else ble.disconnect()
    }

    fun reconnect() {
        if (active) startBle()
    }

    private fun startBle() {
        val current = _sensor.value
        if (current != null && current.streamingEnabled && current.sensorState in 1..3) ble.connect(current)
        else ble.disconnect()
    }

    /** Forgets the sensor and its algorithm state. A new NFC scan is needed after this. */
    fun removeSensor() {
        ble.disconnect()
        scope.launch {
            mutex.withLock {
                store.clear()
                filter.reset()
                _sensor.value = null
                _lastReading.value = null
            }
        }
    }

    // ---- NFC ----

    /** Reads the sensor in [tag]. Blocks; call from a background thread while the tag is near. */
    suspend fun scan(tag: Tag): Libre2ScanOutcome = withContext(Dispatchers.IO) {
        val now = dateUtil.now()
        val scan = try {
            val known = _sensor.value
            val needsStreaming = known == null || !known.sameSensor(tag.id) || !known.streamingEnabled
            nfc.scan(tag, enableStreaming = needsStreaming, nowMillis = now)
        } catch (e: NfcFailure) {
            return@withContext Libre2ScanOutcome.Failure(e.message ?: "NFC")
        } catch (e: IOException) {
            return@withContext Libre2ScanOutcome.Failure(e.message ?: "NFC")
        }

        mutex.withLock {
            val old = _sensor.value
            val sameSensor = old != null && old.sameSensor(scan.uid)
            if (!sameSensor) {
                store.clear()
                filter.reset()
            }
            val streaming = scan.streaming
            var updated = Libre2Sensor(
                uid = scan.uid,
                info = scan.info,
                generation = scan.generation,
                serial = scan.serial,
                start = if (sameSensor) old.start else 0,
                warmupMinutes = scan.warmupMinutes,
                wearMinutes = scan.wearMinutes,
                address = streaming?.address ?: old?.takeIf { sameSensor }?.address,
                enableCode = streaming?.enableCode ?: old?.takeIf { sameSensor }?.enableCode ?: 0,
                unlockCount = if (sameSensor && streaming == null) old.unlockCount else 0,
                provisioning = streaming?.provisioning ?: old?.takeIf { sameSensor }?.provisioning,
                sensorState = scan.sensorState
            )

            var result = Libre2Result.parse(Libre2Native.processScan(scan.info, scan.fram, store.loadState(), Libre2Native.algorithmNow(now), updated.start.toInt()))
            if (result != null && result.status == 1) {
                // First scan of this sensor: the algorithm only made its start state. Run again with it.
                store.saveState(result.state)
                updated = updated.copy(start = result.start)
                result = Libre2Result.parse(Libre2Native.processScan(scan.info, scan.fram, result.state, Libre2Native.algorithmNow(now), result.start.toInt()))
            }
            if (result != null) {
                store.saveState(result.state)
                if (result.start > 0) updated = updated.copy(start = result.start)
            }
            store.save(updated)
            _sensor.value = updated

            val readings = result?.let { Libre2Readings.from(it, now, withHistory = true) } ?: emptyList()
            val insertionTime = if (!sameSensor || scan.activated) updated.start.takeIf { it > 0 }?.let { Libre2Readings.startMillis(it) } else null
            val current = readings.lastOrNull()?.takeIf { result?.hasGlucose == true }
            val history = if (current != null) readings.dropLast(1) else readings
            val stored = storeReadings(history, current, insertionTime)
            aapsLogger.debug(LTag.BGSOURCE, "Libre2: scan ${updated.serial} state=${updated.sensorState} readings=${readings.size} stored=$stored")

            if (active) startBle()
            Libre2ScanOutcome.Success(updated.serial, scan.activated, streaming != null, readings.size)
        }
    }

    // ---- Bluetooth ----

    override fun gen1UnlockPayload(sensor: Libre2Sensor): ByteArray? {
        // Runs on the Bluetooth thread. The count must be saved before it is used.
        val current = _sensor.value?.takeIf { it.sameSensor(sensor.uid) } ?: return null
        val count = current.unlockCount + 1
        val next = current.copy(unlockCount = count)
        store.save(next)
        _sensor.value = next
        return Libre2Native.streamingUnlockPayload(current.uid, current.info, current.enableCode, count)
    }

    override fun onFrame(sensor: Libre2Sensor, frame: ByteArray, plaintext: Boolean) {
        scope.launch {
            mutex.withLock {
                val current = _sensor.value?.takeIf { it.sameSensor(sensor.uid) } ?: return@withLock
                val now = dateUtil.now()
                val result = Libre2Result.parse(
                    Libre2Native.processStream(current.uid, current.info, frame, store.loadState(), Libre2Native.algorithmNow(now), plaintext)
                ) ?: return@withLock
                store.saveState(result.state)
                if (result.start > 0 && result.start != current.start) {
                    val next = current.copy(start = result.start)
                    store.save(next)
                    _sensor.value = next
                }
                // Every frame goes through the native algorithm, because it needs each minute. With
                // the five-minute setting on, the filter decides what is stored.
                storeReadings(emptyList(), Libre2Readings.from(result, now, withHistory = false).lastOrNull(), null)
            }
        }
    }

    // ---- database ----

    /**
     * Stores [history] (older values from an NFC scan) and [current] (the newest value) and returns
     * how many values were stored. Call while holding [mutex].
     *
     * Five-minute setting off (default): [current] and all of [history] are stored as they are.
     * Five-minute setting on: [current] goes through the five-minute filter, and history is only kept
     * when it is not close to a value that is already stored.
     *
     * In both cases a value closer than 20 seconds to another value is skipped.
     */
    private suspend fun storeReadings(history: List<Libre2Reading>, current: Libre2Reading?, sensorInsertionTime: Long?): Int {
        if (!filterSeeded) {
            // After a restart, start the five minutes from the last value in the database.
            try {
                persistenceLayer.getLastGlucoseValue()?.takeIf { it.sourceSensor == SourceSensor.LIBRE_2 }?.let { filter.knownStored(it.timestamp) }
            } catch (e: Exception) {
                aapsLogger.error(LTag.BGSOURCE, "Libre2: reading last value failed", e)
            }
            filterSeeded = true
        }
        val fiveMinutes = preferences.get(Libre2BooleanKey.FiveMinuteValues)
        val newest = current?.let { reading ->
            val filtered = filter.offer(reading)
            if (fiveMinutes) filtered
            else {
                // Raw one-minute value with the sensor's own trend. Tell the filter it was stored.
                filter.knownStored(reading.timestamp)
                reading
            }
        }
        newest?.let { last -> if ((_lastReading.value?.timestamp ?: 0) <= last.timestamp) _lastReading.value = last }
        if (!active || (history.isEmpty() && newest == null && sensorInsertionTime == null)) return 0
        val all = history + listOfNotNull(newest)
        val existing = if (all.isEmpty()) emptyList() else try {
            persistenceLayer.getBgReadingsDataFromTimeToTime(
                all.minOf { it.timestamp } - Libre2FiveMinuteFilter.BACKFILL_GAP_MS,
                all.maxOf { it.timestamp } + Libre2FiveMinuteFilter.BACKFILL_GAP_MS,
                true
            ).map { it.timestamp }
        } catch (e: Exception) {
            aapsLogger.error(LTag.BGSOURCE, "Libre2: reading stored values failed", e)
            emptyList()
        }
        val kept = if (fiveMinutes) filter.backfill(history, existing + listOfNotNull(newest?.timestamp)) else history
        val readings = kept + listOfNotNull(newest)
        val spaced = Libre2Readings.spaced(readings, existing)
        if (spaced.size != readings.size)
            aapsLogger.debug(LTag.BGSOURCE, "Libre2: skipped ${readings.size - spaced.size} duplicate or closely spaced values")
        if (spaced.isEmpty() && sensorInsertionTime == null) return 0
        val values = spaced.map {
            GV(timestamp = it.timestamp, raw = null, value = it.mgdl.toDouble(), trendArrow = it.trend, noise = null, sourceSensor = SourceSensor.LIBRE_2)
        }
        try {
            persistenceLayer.insertCgmSourceData(Sources.BG, values, emptyList(), sensorInsertionTime)
        } catch (e: Exception) {
            aapsLogger.error(LTag.BGSOURCE, "Libre2: saving values failed", e)
        }
        healthConnect.write(spaced)
        return spaced.size
    }
}
