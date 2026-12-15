package app.aaps.trio.ui.compose.overview

import app.aaps.core.interfaces.overview.graph.GraphDataPoint
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class HeartRateChartTest {

    private val minute = 60_000L

    // Built like the overview cache does it: each point holds until the next one, the last point closes the segment.
    private val segments = listOf(
        listOf(GraphDataPoint(0L, 60.0), GraphDataPoint(5 * minute, 80.0), GraphDataPoint(10 * minute, 80.0)),
        listOf(GraphDataPoint(30 * minute, 100.0), GraphDataPoint(35 * minute, 100.0))
    )

    @Test
    fun `a time inside a segment gets the value in effect then`() {
        assertThat(heartRateAt(segments, 0L)).isEqualTo(60.0)
        assertThat(heartRateAt(segments, 4 * minute)).isEqualTo(60.0)
        assertThat(heartRateAt(segments, 5 * minute)).isEqualTo(80.0)
        assertThat(heartRateAt(segments, 10 * minute)).isEqualTo(80.0)
        assertThat(heartRateAt(segments, 32 * minute)).isEqualTo(100.0)
    }

    @Test
    fun `a time in a gap between segments has no heart rate`() {
        assertThat(heartRateAt(segments, 20 * minute, toleranceMillis = 2 * minute)).isNull()
    }

    @Test
    fun `a time just outside a segment edge uses that segment`() {
        assertThat(heartRateAt(segments, 11 * minute, toleranceMillis = 2 * minute)).isEqualTo(80.0)
        assertThat(heartRateAt(segments, 29 * minute, toleranceMillis = 2 * minute)).isEqualTo(100.0)
        assertThat(heartRateAt(segments, -1 * minute, toleranceMillis = 2 * minute)).isEqualTo(60.0)
    }

    @Test
    fun `no readings means no heart rate`() {
        assertThat(heartRateAt(emptyList(), 0L)).isNull()
        assertThat(heartRateAt(listOf(emptyList()), 0L)).isNull()
    }

    @Test
    fun `grid step keeps a few round values in the band`() {
        assertThat(heartRateGridStep(10.0)).isEqualTo(5.0)
        assertThat(heartRateGridStep(40.0)).isEqualTo(10.0)
        assertThat(heartRateGridStep(80.0)).isEqualTo(20.0)
        assertThat(heartRateGridStep(150.0)).isEqualTo(50.0)
    }
}
