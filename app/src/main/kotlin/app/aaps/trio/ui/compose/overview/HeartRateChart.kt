package app.aaps.trio.ui.compose.overview

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.aaps.core.interfaces.overview.graph.GraphDataPoint
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.ui.compose.AapsSpacing
import app.aaps.ui.compose.overview.graphs.chartTimeTicks
import app.aaps.ui.compose.overview.graphs.niceScale
import java.text.NumberFormat
import kotlin.math.ceil
import app.aaps.core.ui.R as CoreUiR

// Space above the plot, so the top grid label is not cut off.
private val HEART_RATE_TOP_PADDING = 6.dp

/**
 * The heart rate in effect at [timestamp], or null when there is no reading then.
 *
 * Each segment is a step line: a point's value holds until the next point, and the last point
 * of a segment only marks where the segment ends. A time just outside a segment still counts
 * when it is within [toleranceMillis] of the segment edge, because glucose readings and heart
 * rate readings are not taken at the same moment.
 */
internal fun heartRateAt(
    segments: List<List<GraphDataPoint>>,
    timestamp: Long,
    toleranceMillis: Long = INSPECT_STATUS_WINDOW_MILLIS
): Double? {
    val segment = segments.firstOrNull { it.isNotEmpty() && timestamp in it.first().timestamp..it.last().timestamp }
        ?: segments.firstOrNull { it.isNotEmpty() && timestamp in (it.first().timestamp - toleranceMillis)..(it.last().timestamp + toleranceMillis) }
        ?: return null
    return (segment.lastOrNull { it.timestamp <= timestamp } ?: segment.first()).value
}

/** Step between horizontal grid lines, so the band shows a few round heart rate values. */
internal fun heartRateGridStep(span: Double): Double = when {
    span <= 20.0  -> 5.0
    span <= 50.0  -> 10.0
    span <= 100.0 -> 20.0
    else          -> 50.0
}

/**
 * Heart rate band under the Trio glucose chart. It is drawn on a Canvas from the same viewport
 * as the glucose chart ([viewportStartMillis] to [viewportEndMillis]), so it pans and zooms in
 * the same frame. Grid, labels, current time line and clock change lines match the glucose chart.
 *
 * @param selectedMillis time of the reading or dose selected on the glucose chart, drawn as a line here too
 */
@Composable
internal fun HeartRateChart(
    segments: List<List<GraphDataPoint>>,
    viewportStartMillis: Long,
    viewportEndMillis: Long,
    nowTimestamp: Long,
    clockChanges: List<Long>,
    selectedMillis: Long?,
    selectedColor: Color,
    heartRateColor: Color,
    height: Dp,
    dateUtil: DateUtil,
    modifier: Modifier = Modifier
) {
    val textMeasurer = rememberTextMeasurer()
    val labelColor = MaterialTheme.colorScheme.onSurfaceVariant
    val gridColor = MaterialTheme.colorScheme.outline
    val noDataText = stringResource(CoreUiR.string.no_data)
    val numberFormat = remember { NumberFormat.getIntegerInstance() }

    Canvas(modifier = modifier.fillMaxWidth().height(height)) {
        val durationMillis = (viewportEndMillis - viewportStartMillis).coerceAtLeast(1L)
        fun xFor(millis: Long): Float = ((millis - viewportStartMillis).toFloat() / durationMillis) * size.width

        val axisLabelHeight = textMeasurer.measure("00", style = TextStyle(fontSize = 10.sp)).size.height.toFloat()
        val plotBottom = size.height - (BOTTOM_LABEL_GAP.toPx() + axisLabelHeight + BOTTOM_SAFETY_MARGIN.toPx())
        val plotTop = HEART_RATE_TOP_PADDING.toPx()
        val plotHeight = (plotBottom - plotTop).coerceAtLeast(1f)

        // Time grid lines and labels, as on the glucose chart
        for (tick in chartTimeTicks(viewportStartMillis, viewportEndMillis, size.width)) {
            val x = xFor(tick)
            if (tick !in clockChanges) {
                drawLine(
                    color = gridColor.copy(alpha = 0.2f),
                    start = Offset(x, 0f),
                    end = Offset(x, plotBottom),
                    strokeWidth = 1.dp.toPx(),
                )
            }
            val label = textMeasurer.measure(dateUtil.timeString(tick), style = TextStyle(fontSize = 10.sp, color = labelColor))
            drawText(label, topLeft = Offset(x - label.size.width / 2f, plotBottom + BOTTOM_LABEL_GAP.toPx()))
        }

        // Only the segments that reach into the viewport. The point just before and just after
        // the viewport is kept, so the step line reaches both edges.
        val visibleSegments = segments
            .filter { it.isNotEmpty() && it.first().timestamp <= viewportEndMillis && it.last().timestamp >= viewportStartMillis }
            .map { segment -> segment.sliceByMillis(viewportStartMillis, viewportEndMillis, includeBounds = true) { it.timestamp } }
            .filter { it.isNotEmpty() }

        // Where the selected time meets the heart rate line, when there is a reading then
        var selectedDot: Offset? = null
        if (visibleSegments.isEmpty()) {
            val label = textMeasurer.measure(noDataText, style = TextStyle(fontSize = 12.sp, color = labelColor))
            drawText(
                label,
                topLeft = Offset((size.width - label.size.width) / 2f, plotTop + (plotHeight - label.size.height) / 2f)
            )
        } else {
            val values = visibleSegments.flatten().map { it.value }
            val scale = niceScale(values.min(), values.max())
            val ySpan = (scale.max - scale.min).coerceAtLeast(1.0)
            fun yFor(value: Double): Float = plotBottom - ((value - scale.min) / ySpan).toFloat() * plotHeight

            // Horizontal grid lines with value labels
            val yStep = heartRateGridStep(ySpan)
            var yValue = ceil(scale.min / yStep) * yStep
            while (yValue <= scale.max) {
                val y = yFor(yValue)
                drawLine(
                    color = gridColor.copy(alpha = 0.2f),
                    start = Offset(0f, y),
                    end = Offset(size.width, y),
                    strokeWidth = 1.dp.toPx(),
                )
                val label = textMeasurer.measure(numberFormat.format(yValue), style = TextStyle(fontSize = 10.sp, color = labelColor))
                drawText(label, topLeft = Offset(Y_LABEL_INSET.toPx(), (y - label.size.height / 2f).coerceAtLeast(0f)))
                yValue += yStep
            }

            // Step line: hold each value until the next point, break the line between segments
            clipRect(left = 0f, top = 0f, right = size.width, bottom = plotBottom) {
                visibleSegments.forEach { segment ->
                    val path = Path()
                    segment.forEachIndexed { index, point ->
                        val x = xFor(point.timestamp)
                        val y = yFor(point.value)
                        if (index == 0) {
                            path.moveTo(x, y)
                        } else {
                            path.lineTo(x, yFor(segment[index - 1].value))
                            path.lineTo(x, y)
                        }
                    }
                    drawPath(path, color = heartRateColor, style = Stroke(width = 1.5.dp.toPx()))
                }
            }

            selectedDot = selectedMillis?.let { millis ->
                heartRateAt(segments, millis)?.let { Offset(xFor(millis), yFor(it)) }
            }
        }

        // Current time line
        if (nowTimestamp in viewportStartMillis..viewportEndMillis) {
            val x = xFor(nowTimestamp)
            drawLine(
                color = labelColor.copy(alpha = 0.7f),
                start = Offset(x, 0f),
                end = Offset(x, plotBottom),
                strokeWidth = 1.5.dp.toPx(),
            )
        }

        clockChanges.forEach { timestamp ->
            val x = xFor(timestamp)
            drawLine(
                color = labelColor,
                start = Offset(x, 0f),
                end = Offset(x, plotBottom),
                strokeWidth = 1.dp.toPx(),
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(AapsSpacing.small.toPx(), AapsSpacing.small.toPx())),
            )
        }

        // Selection line through the band, continuing the one on the glucose chart
        selectedMillis?.let { millis ->
            val x = xFor(millis)
            if (x in 0f..size.width) {
                drawLine(
                    color = selectedColor,
                    start = Offset(x, 0f),
                    end = Offset(x, plotBottom),
                    strokeWidth = 2.dp.toPx(),
                )
                selectedDot?.let { dot ->
                    drawCircle(heartRateColor, radius = 5.dp.toPx(), center = dot)
                    drawCircle(Color.White, radius = 2.dp.toPx(), center = dot)
                }
            }
        }
    }
}
