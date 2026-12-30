package app.aaps.pump.omnipod.omnipod5.history

import android.content.Context
import androidx.room.Room
import app.aaps.pump.omnipod.common.definition.OmnipodCommandType
import app.aaps.pump.omnipod.common.history.data.InitialResult
import app.aaps.pump.omnipod.omnipod5.history.database.HistoryRecordEntity
import app.aaps.pump.omnipod.omnipod5.history.database.O5HistoryDatabase
import com.google.common.truth.Truth.assertThat
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * The ids of the history records, with the real database. They are the pump ids of the AAPS records, so an id must not
 * come back after a new install or on a new phone.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class O5HistoryRecordIdTest {

    private lateinit var database: O5HistoryDatabase
    private lateinit var history: O5History

    @Before
    fun setUp() {
        val context: Context = RuntimeEnvironment.getApplication()
        database = Room.inMemoryDatabaseBuilder(context, O5HistoryDatabase::class.java).build()
        history = O5History(database.historyRecordDao(), HistoryMapper())
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun theFirstIdOfANewFileIsTheCurrentTime() {
        val before = System.currentTimeMillis()
        val first = createRecord()
        val after = System.currentTimeMillis()

        assertThat(first).isAtLeast(before)
        assertThat(first).isAtMost(after)
        assertThat(createRecord()).isEqualTo(first + 1)
        assertThat(createRecord()).isEqualTo(first + 2)
    }

    @Test
    fun aFileWithIdsFrom1GoesOnFromTheCurrentTimeAndKeepsItsRecords() {
        val dao = database.historyRecordDao()
        dao.save(oldRecord(id = 573)).blockingGet()
        dao.save(oldRecord(id = 574)).blockingGet()
        val before = System.currentTimeMillis()

        val next = createRecord()

        assertThat(next).isAtLeast(before)
        assertThat(createRecord()).isEqualTo(next + 1)
        assertThat(dao.allSince(0).blockingGet().map { it.id }).containsExactly(573L, 574L, next, next + 1)
    }

    @Test
    fun theIdsDoNotStartAt1AfterTheHistoryIsCleared() {
        val first = createRecord()
        history.delete(history.getRecords().blockingGet().single()).blockingAwait()

        assertThat(createRecord()).isAtLeast(first)
    }

    private fun createRecord(): Long = history.createRecord(OmnipodCommandType.CANCEL_TEMPORARY_BASAL).blockingGet()

    private fun oldRecord(id: Long) = HistoryRecordEntity(
        id = id,
        createdAt = 1_000L + id,
        date = 1_000L + id,
        commandType = OmnipodCommandType.CANCEL_TEMPORARY_BASAL,
        initialResult = InitialResult.SENT,
        tempBasalRecord = null,
        bolusRecord = null,
        basalProfileRecord = null,
        totalAmountDelivered = null,
        resolvedResult = null,
        resolvedAt = null
    )
}
