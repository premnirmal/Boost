package app.aaps.ui.compose.overview.graphs

import androidx.compose.ui.graphics.Color
import app.aaps.core.interfaces.overview.graph.GraphDataPoint
import kotlin.test.Test
import kotlin.test.assertEquals

class ActivityGraphDataTest {

    private val timeRange = 0L to 600_000L

    @Test
    fun heartRateSegmentsKeepGapsBetweenReadings() {
        val segments = listOf(
            listOf(GraphDataPoint(60_000L, 70.0), GraphDataPoint(120_000L, 75.0)),
            listOf(GraphDataPoint(480_000L, 80.0), GraphDataPoint(540_000L, 85.0))
        )

        assertEquals(
            listOf(listOf(1.0 to 70.0, 2.0 to 75.0), listOf(8.0 to 80.0, 9.0 to 85.0)),
            projectHeartRateSegments(segments, timeRange)
        )
    }

    @Test
    fun activityPointsAreSortedAndLimitedToTheGraphWindow() {
        val points = listOf(
            GraphDataPoint(660_000L, 90.0), GraphDataPoint(120_000L, 75.0),
            GraphDataPoint(-60_000L, 60.0), GraphDataPoint(60_000L, 70.0)
        )

        assertEquals(listOf(1.0 to 70.0, 2.0 to 75.0), projectActivityPoints(points, timeRange))
    }

    @Test
    fun segmentsOutsideTheWindowDoNotCreateAnEmptyDataSeries() {
        val segments = listOf(
            listOf(GraphDataPoint(-60_000L, 60.0)),
            listOf(GraphDataPoint(60_000L, 70.0), GraphDataPoint(120_000L, 75.0))
        )

        assertEquals(listOf(listOf(1.0 to 70.0, 2.0 to 75.0)), projectHeartRateSegments(segments, timeRange))
    }

    @Test
    fun fullWidthChartsKeepSubMinutePositionsAndExactWindowEdges() {
        val range = 30_001L to 150_002L
        val readings = listOf(
            GraphDataPoint(30_000L, 60.0),
            GraphDataPoint(60_001L, 70.0),
            GraphDataPoint(150_002L, 80.0),
            GraphDataPoint(150_003L, 90.0)
        )

        assertEquals(
            listOf(0.5 to 70.0, (120_001 / 60000.0) to 80.0),
            projectActivityPoints(readings, range, preciseTime = true)
        )
    }

    @Test
    fun fullWidthChartsShareTimeTicksWhilePanningAndZooming() {
        val hour = 3_600_000L
        assertEquals(listOf(hour, 2 * hour, 3 * hour, 4 * hour, 5 * hour, 6 * hour), chartTimeTicks(30_001L, 6 * hour + 30_001L, 1080f))
        assertEquals(listOf(2 * hour, 3 * hour, 4 * hour, 5 * hour, 6 * hour, 7 * hour), chartTimeTicks(hour + 30_001L, 7 * hour + 30_001L, 1080f))
        assertEquals(listOf(0L, hour / 2, hour), chartTimeTicks(0L, hour, 300f))
        assertEquals(listOf(0L, hour / 4, hour / 2), chartTimeTicks(0L, hour / 2, 300f))
    }

    @Test
    fun heartRateUsesTheBoostRedShadesInBothThemes() {
        assertEquals(Color(0xFF880E4F), activityHeartRateColor(isDark = false))
        assertEquals(Color(0xFFFF6B81), activityHeartRateColor(isDark = true))
    }
}
