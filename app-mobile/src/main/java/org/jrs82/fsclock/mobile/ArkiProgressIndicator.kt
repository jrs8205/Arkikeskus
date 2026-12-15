package org.jrs82.fsclock.mobile

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.progressSemantics
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.PI

/** Latausrenkaan aiempi liike: kaari pitenee kierroksen alkupuolella ja lyhenee loppupuolella. */
@Composable
internal fun ArkiProgressIndicator(
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.primary,
    strokeWidth: Dp = 4.dp,
) {
    val turns = rememberInfiniteTransition(label = "loading").animateFloat(
        initialValue = 0f, targetValue = 5f,
        animationSpec = infiniteRepeatable(tween(durationMillis = 5 * 1332, easing = LinearEasing)),
        label = "rotation",
    )
    Canvas(modifier.progressSemantics().size(40.dp)) {
        val turn = turns.value
        val completed = turn.toInt()
        val phase = turn - completed
        val head = 290f * FastOutSlowInEasing.transform((phase * 2f).coerceAtMost(1f))
        val tail = 290f * FastOutSlowInEasing.transform((phase * 2f - 1f).coerceAtLeast(0f))
        val width = strokeWidth.toPx()
        val diameter = size.width - width
        // Yksi kierros siirtää alkukohtaa 286° + 290°. Neliöpään puolikas ulottuu kaaren alkukohdan taakse.
        val capAngle = (180 / PI).toFloat() * (strokeWidth / 40.dp)
        drawArc(color, startAngle = -90f + completed * 216f + phase * 286f + tail + capAngle,
            sweepAngle = (head - tail).coerceAtLeast(0.1f), useCenter = false,
            topLeft = Offset(width / 2, width / 2), size = Size(diameter, diameter),
            style = Stroke(width, cap = StrokeCap.Square))
    }
}
