package io.github.spavicic.depthruler.ui

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.spavicic.depthruler.measure.Format
import io.github.spavicic.depthruler.measure.MeasureMode
import io.github.spavicic.depthruler.measure.MeasureUiState
import io.github.spavicic.depthruler.measure.ScreenPoint

private val Accent = Color(0xFF4FC3F7)
private val LabelBg = Color(0xCC000000)

/**
 * Draws points, segments, labels and the centre reticle on top of the camera view.
 * Coordinates are view pixels, so this must have the same size and position as the GLSurfaceView.
 */
@Composable
fun MeasureOverlay(state: MeasureUiState, modifier: Modifier = Modifier) {
    val textMeasurer = rememberTextMeasurer()
    Canvas(modifier) {
        val stroke = 3.dp.toPx()
        val pts = state.points

        // Segments with length labels.
        val segmentCount = state.segmentLengths.size
        for (i in 0 until segmentCount) {
            val a = pts.getOrNull(i) ?: continue
            val b = pts.getOrNull((i + 1) % pts.size) ?: continue
            if (!a.visible || !b.visible) continue
            drawLine(Accent, a.offset, b.offset, stroke, StrokeCap.Round)
            label(textMeasurer, Format.length(state.segmentLengths[i]), midpoint(a, b))
        }

        // Live rubber band to the reticle.
        val last = pts.lastOrNull()
        val live = state.livePoint
        if (last != null && live != null && last.visible && live.visible) {
            drawLine(
                color = Color.White,
                start = last.offset,
                end = live.offset,
                strokeWidth = stroke,
                cap = StrokeCap.Round,
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(18f, 12f)),
            )
            state.liveLength?.let { label(textMeasurer, Format.length(it), midpoint(last, live)) }
        }

        // Points.
        for (p in pts) {
            if (!p.visible) continue
            drawCircle(Color.White, radius = 7.dp.toPx(), center = p.offset)
            drawCircle(Accent, radius = 4.dp.toPx(), center = p.offset)
        }

        // Area label at the polygon centroid (screen space).
        if (state.mode == MeasureMode.AREA && state.areaM2 != null) {
            val visible = pts.filter { it.visible }
            if (visible.isNotEmpty()) {
                val c = Offset(visible.map { it.x }.average().toFloat(), visible.map { it.y }.average().toFloat())
                label(textMeasurer, Format.area(state.areaM2), c, emphasised = true)
            }
        }

        reticle(state.reticleHit)
    }
}

private val ScreenPoint.offset get() = Offset(x, y)

private fun midpoint(a: ScreenPoint, b: ScreenPoint) = Offset((a.x + b.x) / 2f, (a.y + b.y) / 2f)

private fun DrawScope.reticle(hit: Boolean) {
    val c = center
    val color = if (hit) Accent else Color.White.copy(alpha = 0.6f)
    drawCircle(color, radius = 18.dp.toPx(), center = c, style = Stroke(width = 2.dp.toPx()))
    drawCircle(color, radius = 3.dp.toPx(), center = c)
}

private fun DrawScope.label(
    measurer: TextMeasurer,
    text: String,
    at: Offset,
    emphasised: Boolean = false,
) {
    val layout = measurer.measure(
        text,
        TextStyle(
            color = Color.White,
            fontSize = if (emphasised) 18.sp else 14.sp,
            fontWeight = if (emphasised) FontWeight.Bold else FontWeight.Medium,
        ),
    )
    val pad = 6.dp.toPx()
    val w = layout.size.width + 2 * pad
    val h = layout.size.height + pad
    val topLeft = Offset(at.x - w / 2f, at.y - h / 2f)
    drawRoundRect(LabelBg, topLeft, Size(w, h), CornerRadius(h / 2f))
    drawText(layout, topLeft = Offset(topLeft.x + pad, topLeft.y + pad / 2f))
}
