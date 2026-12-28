package com.melaik.wifiguard.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import kotlin.math.cos
import kotlin.math.sin

private const val ARC_START = 205f
private const val ARC_SWEEP = 130f
private val DOTS_PER_ARC = listOf(4, 7, 11)

/** The Wi-Fi symbol, with one lit dot on its arcs for every device apart from the router. */
@Composable
fun SignalMap(deviceCount: Int, scanning: Boolean, modifier: Modifier = Modifier) {
    val track = MaterialTheme.colorScheme.outlineVariant
    val lit = MaterialTheme.colorScheme.primary
    val router = MaterialTheme.colorScheme.onBackground
    val pulse = if (scanning) {
        val transition = rememberInfiniteTransition(label = "scan")
        val value by transition.animateFloat(
            0f,
            1f,
            infiniteRepeatable(tween(1_800, easing = LinearEasing), RepeatMode.Restart),
            label = "pulse",
        )
        value
    } else {
        null
    }

    Canvas(modifier) {
        val center = Offset(size.width / 2, size.height - 12.dp.toPx())
        val outer = size.height - 28.dp.toPx()

        fun arc(radius: Float, color: androidx.compose.ui.graphics.Color, width: Float) = drawArc(
            color = color,
            startAngle = ARC_START,
            sweepAngle = ARC_SWEEP,
            useCenter = false,
            topLeft = Offset(center.x - radius, center.y - radius),
            size = Size(radius * 2, radius * 2),
            style = Stroke(width, cap = StrokeCap.Round),
        )

        val radii = listOf(0.36f, 0.68f, 1f).map { it * outer }
        radii.forEach { arc(it, track, 2.dp.toPx()) }
        if (pulse != null) arc(outer * pulse, lit.copy(alpha = 1f - pulse), 4.dp.toPx())

        var left = deviceCount.coerceAtMost(DOTS_PER_ARC.sum())
        DOTS_PER_ARC.forEachIndexed { index, room ->
            val here = left.coerceAtMost(room)
            left -= here
            for (i in 0 until here) {
                val angle = Math.toRadians((ARC_START + ARC_SWEEP * (i + 1) / (here + 1)).toDouble())
                drawCircle(
                    lit,
                    7.dp.toPx(),
                    Offset(center.x + radii[index] * cos(angle).toFloat(), center.y + radii[index] * sin(angle).toFloat()),
                )
            }
        }
        drawCircle(router, 9.dp.toPx(), center)
    }
}
