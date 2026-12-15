package org.jrs82.fsclock.mobile

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp

/** Lähtömuistutuksen pyöreä kahva ja kapea, askelmerkitty ura. Slider hoitaa syötteen ja saavutettavuuden. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ReminderSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    valueRange: ClosedFloatingPointRange<Float>,
    steps: Int,
) {
    val scheme = MaterialTheme.colorScheme
    val interaction = remember { MutableInteractionSource() }
    Slider(
        value = value,
        onValueChange = onValueChange,
        valueRange = valueRange,
        steps = steps,
        interactionSource = interaction,
        thumb = {
            val pressed by interaction.collectIsPressedAsState()
            val dragged by interaction.collectIsDraggedAsState()
            Spacer(
                Modifier.size(20.dp)
                    .indication(interaction, ripple(bounded = false, radius = 20.dp))
                    .hoverable(interaction)
                    .shadow(if (pressed || dragged) 6.dp else 1.dp, CircleShape, clip = false)
                    .background(scheme.primary, CircleShape),
            )
        },
        track = { state ->
            Canvas(Modifier.fillMaxWidth().height(4.dp)) {
                val rtl = layoutDirection == LayoutDirection.Rtl
                val start = Offset(if (rtl) size.width else 0f, center.y)
                val end = Offset(if (rtl) 0f else size.width, center.y)
                val fraction = state.coercedValueAsFraction
                val stroke = 4.dp.toPx()
                drawLine(scheme.surfaceVariant, start, end, stroke, StrokeCap.Round)
                drawLine(scheme.primary, start, lerp(start, end, fraction), stroke, StrokeCap.Round)
                if (steps > 0) {
                    val intervals = steps + 1
                    for (index in 0..intervals) {
                        val tick = index.toFloat() / intervals
                        val color = if (tick <= fraction) scheme.onPrimary else scheme.onSurfaceVariant
                        drawCircle(color.copy(alpha = 0.38f), 1.dp.toPx(), lerp(start, end, tick))
                    }
                }
            }
        },
    )
}
