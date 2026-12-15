package org.jrs82.fsclock.mobile.map

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.jrs82.fsclock.mobile.AppLocale
import org.maplibre.compose.map.OrnamentOptions
import kotlin.math.ceil
import kotlin.math.floor

internal fun tripMapOrnaments(landscape: Boolean = false, cardHeightWithMargins: Dp = 0.dp) =
    OrnamentOptions(
        isLogoEnabled = false,
        isAttributionEnabled = false,
        compassAlignment = Alignment.TopEnd,
        padding = PaddingValues(top = if (landscape) 0.dp else cardHeightWithMargins),
        isScaleBarEnabled = false,
    )

@Composable
internal fun TripScaleBar(readScale: () -> Double, topInset: Dp, modifier: Modifier) {
    val context = LocalContext.current
    val locale = remember(context, LocalConfiguration.current) { AppLocale.current(context) }
    val style = MaterialTheme.typography.labelSmall
    val measurer = rememberTextMeasurer()
    // Samat jakorajat toistuvat kameran liikkuessa. Säilytä vain tämän kielen ja tekstikoon mittaukset.
    val labels = remember(locale, style, measurer) { mutableMapOf<Double, TextLayoutResult>() }
    Canvas(modifier) {
        fun label(meters: Double) = labels.getOrPut(meters) {
            measurer.measure(scaleBarLabel(meters, locale), style, maxLines = 1, softWrap = false)
        }

        // Lue sekä kameran tila että piirtoalueen koko tässä piirrossa. Varaa vain kokonaiset pikselit.
        val d = density.toDouble()
        val offset = ceil(SCALE_MARGIN_DP * d) - SCALE_MARGIN_DP * d
        val widthDp = (floor(size.width / 2.0) - offset) * 2 / d
        val bar = scaleBarLayout(readScale(), widthDp) { label(it).size.width / d + 2.0 } ?: return@Canvas
        val top = ceil(topInset.toPx() + SCALE_MARGIN_DP * d).toFloat()
        val textTop = top + density
        val frame = (SCALE_FRAME_DP * d).toFloat()
        val barTop = textTop + label(0.0).size.height + density + 2.dp.toPx()
        val height = 2.dp.toPx()
        if (barTop + frame * 2 + height > size.height) return@Canvas

        val start = (offset + bar.startDp * d).toFloat()
        val length = (bar.lengthDp * d).toFloat()
        val step = length / bar.sections
        val stroke = Stroke(width = 2.dp.toPx(), join = StrokeJoin.Round)
        for (i in 0..bar.sections) {
            if (i != 0 && i != bar.sections && !bar.showIntermediate) continue
            val text = label(bar.meters.toDouble() * i / bar.sections)
            val origin = Offset(start + i * step - text.size.width / 2f, textTop)
            drawText(text, color = Color.White, topLeft = origin, drawStyle = stroke)
            // Ilman nimenomaista täyttöä sama tekstiasettelu käyttää edelleen reunuksen viivatyyliä.
            drawText(text, color = Color.Black, topLeft = origin, drawStyle = Fill)
        }
        drawRect(Color.White, Offset(start - frame, barTop), Size(length + 2 * frame, height + 2 * frame))
        drawRect(Color.Black, Offset(start - density, barTop + density), Size(length + 2 * density, height + 2 * density))
        // Sekä kahden että kolmen jakson palkissa vain toinen jakso on valkoinen.
        drawRect(Color.White, Offset(start + step, barTop + frame), Size(step, height))
    }
}
