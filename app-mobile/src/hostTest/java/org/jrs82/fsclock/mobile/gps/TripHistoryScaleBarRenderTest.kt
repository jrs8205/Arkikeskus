package org.jrs82.fsclock.mobile.gps

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.PowerManager
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.preference.PreferenceManager
import org.jrs82.fsclock.mobile.map.LocalTripMap
import org.jrs82.fsclock.mobile.map.MapFrame
import org.jrs82.fsclock.mobile.map.TripMap
import org.jrs82.fsclock.mobile.map.TripScaleBar
import org.junit.Assert.*
import org.junit.Test
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.math.*

internal val mapBackground = Color(0xFF597D98)
internal val noMapScale = { 0.0 }

/** Piirretään koostumuksen oma näkymä, jolloin koordinaatisto vastaa boundsInRoot-arvoja. */
internal fun ComponentActivity.drawMapArea(height: Int): Bitmap {
    val root = findViewById<ViewGroup>(android.R.id.content).getChildAt(0)
    return Bitmap.createBitmap(root.width, height, Bitmap.Config.ARGB_8888).also { root.draw(Canvas(it)) }
}

class TripHistoryScaleBarInkRenderTest : TripHistoryRenderFixture() {
    @Config(qualifiers = "en-rUS-w411dp-h891dp-port-420dpi")
    @Test fun everyLabelHasWhiteEdgesAndBlackFill() {
        val titles = listOf("0", "50 m", "100 m")
        for (font in listOf(1f, 1.5f)) {
            RuntimeEnvironment.setFontScale(font)
            Robolectric.buildActivity(ComponentActivity::class.java).setup().use { controller ->
                val activity = controller.get()
                val d = activity.resources.displayMetrics.density
                val row = (48 * d).roundToInt()
                var textHeight = 0
                var zeroWidth = 0
                activity.setContent {
                    MaterialTheme {
                        val style = MaterialTheme.typography.labelSmall
                        val measurer = rememberTextMeasurer()
                        val reference = titles.map { measurer.measure(it, style, maxLines = 1, softWrap = false) }
                        SideEffect {
                            textHeight = reference.first().size.height
                            zeroWidth = reference.first().size.width
                        }
                        Column {
                            // 100 m = 150 dp. Piirrä vertailuun samat tekstit erillisellä mittaajalla,
                            // pelkkänä mustana täyttönä valkoiselle pohjalle.
                            val area = Modifier.fillMaxWidth().height(48.dp)
                            TripScaleBar({ 2.0 / 3 }, 0.dp, area.background(mapBackground))
                            androidx.compose.foundation.Canvas(area.background(Color.White)) {
                                reference.forEachIndexed { index, text ->
                                    val x = (9 + index * 75).dp.toPx() + (reference.first().size.width - text.size.width) / 2f
                                    drawText(text, color = Color.Black, topLeft = Offset(x, 9.dp.toPx()), drawStyle = Fill)
                                }
                            }
                        }
                    }
                }
                awaitNode(activity.window.decorView, "label reference") { textHeight > 0 }
                val image = activity.drawMapArea(2 * row)
                val yRange = (8 * d).roundToInt() until (10 * d).roundToInt() + textHeight
                for ((i, title) in titles.withIndex()) {
                    // Jaa alue otsikoiden keskipisteiden puoliväleistä, jotta molemmat reunat ovat mukana.
                    val center = (9 + i * 75) * d + zeroWidth / 2f
                    val left = (center - 37.5f * d).roundToInt().coerceAtLeast(0)
                    val xRange = left until (center + 37.5f * d).roundToInt()
                    fun black(pixel: Int) = (pixel and 0x00C0C0C0) == 0 // Jokainen värikanava < 64.
                    var actual = 0
                    var filled = 0
                    var white = 0
                    val columns = xRange.filter { x ->
                        var drawn = false
                        for (y in yRange) {
                            val color = image.getPixel(x, y)
                            if (color != mapBackground.toArgb()) drawn = true
                            if (black(color)) actual++
                            if (black(image.getPixel(x, y + row))) filled++
                            if (color == Color.White.toArgb()) white++
                        }
                        drawn
                    }
                    val detail = "$title, font=$font, white=$white, black=$actual, reference=$filled"
                    println("ink $detail")
                    assertTrue(detail, white > 0 && filled > 0 && actual > 0)
                    assertEquals(detail, filled.toDouble(), actual.toDouble(), filled * 0.1)
                    // Uloimpien sarakkeiden pehmennetyt pikselit saavat vain vaalentaa taustaa.
                    for (x in listOf(columns.first(), columns.last())) for (y in yRange) {
                        val pixel = Color(image.getPixel(x, y))
                        assertTrue("$detail, ($x, $y) $pixel", pixel.red >= mapBackground.red &&
                            pixel.green >= mapBackground.green && pixel.blue >= mapBackground.blue)
                    }
                }
            }
        }
    }
}

class TripHistoryScaleBarRenderTest : ScaleBarRenderFixture() {
    @Config(qualifiers = "en-rUS-w900dp-h500dp-land-mdpi")
    @Test fun barFollowsWidthAndScaleIndependently() = checkScaleBar("mdpi")
}

class TripHistoryScaleBarDensityRenderTest : ScaleBarRenderFixture() {
    @Config(qualifiers = "en-rUS-w900dp-h500dp-land-420dpi")
    @Test fun fractionalDensityAndOddPixelWidths() = checkScaleBar("420dpi")
}

abstract class ScaleBarRenderFixture : TripHistoryRenderFixture() {
    private data class Drawing(val meters: Int, val bottom: Int, val labels: Int)

    protected fun checkScaleBar(dpi: String) {
        var previousHeight = 0
        for (font in listOf(1f, 1.5f)) {
            RuntimeEnvironment.setFontScale(font)
            Robolectric.buildActivity(ComponentActivity::class.java).setup().use { controller ->
                val activity = controller.get()
                shadowOf(activity.getSystemService(PowerManager::class.java)).turnScreenOn(true)
                val prefs = PreferenceManager.getDefaultSharedPreferences(activity)
                prefs.edit().remove(SCALE_BAR_KEY).apply()
                val view = activity.window.decorView
                val density = activity.resources.displayMetrics.density.toDouble()
                assertEquals(if (dpi == "mdpi") 1.0 else 2.625, density, 0.001)
                assertEquals(font, activity.resources.configuration.fontScale)
                var width by mutableIntStateOf(750)
                var scale by mutableDoubleStateOf(0.0)
                val readScale = { scale }
                var starts = 0
                var composedWidth = 0
                activity.setContent {
                    CompositionLocalProvider(LocalTripMap provides { _, modifier ->
                        DisposableEffect(Unit) { starts++; onDispose {} }
                        Box(modifier.background(mapBackground))
                        readScale
                    }) {
                        MaterialTheme {
                            Box(Modifier.fillMaxSize()) {
                                val requested = width
                                SideEffect { composedWidth = requested }
                                TripMap(MapFrame(emptyList()), "Route", true, Modifier.size(width.dp, 120.dp))
                            }
                        }
                    }
                }
                fun inspect(w: Int, metersPerDp: Double, visible: Boolean = metersPerDp > 0): Drawing {
                    width = w
                    scale = metersPerDp
                    val pixels = (w * density).roundToInt()
                    val map = awaitNode(view, "map $w") {
                        composedWidth == w && it.description() == "Route"
                    }
                    assertEquals("Map width ($dpi, root ${view.width})", pixels, map.boundsInRoot.width.roundToInt())
                    awaitNode(view, "renderer ($dpi, $font, $w)") { starts > 0 }
                    val image = activity.drawMapArea((52 * density).roundToInt())
                    return inspectPixels(image, pixels, density, if (visible) metersPerDp else 0.0)
                }
                inspect(750, 0.0)
                val kemi = 78271.517 * cos(Math.toRadians(65.7337)) / 65536
                val wide = inspect(750, kemi)
                val narrow = inspect(360, kemi)
                assertEquals(150, wide.meters)
                if (font == 1f) previousHeight = wide.bottom else assertTrue(wide.bottom > previousHeight)
                assertEquals(wide, inspect(750, kemi))
                assertEquals(narrow, inspect(360, kemi))
                assertNotEquals(narrow.meters, inspect(360, 1.2).meters)
                val original = inspect(411, kemi)
                assertEquals(75, original.meters)
                // Sama kartta ja mittakaava. Vain oletusasetuksen arvo muuttuu.
                prefs.edit().putBoolean(SCALE_BAR_KEY, false).apply()
                inspect(411, kemi, visible = false)
                prefs.edit().putBoolean(SCALE_BAR_KEY, true).apply()
                assertEquals(original, inspect(411, kemi))
                assertEquals(75, inspect(413, kemi).meters)
                // Sama 75 m:n jana. Suurella fontilla kumpikaan väliotsikko ei enää mahdu.
                val compact = inspect(320, 0.70)
                assertEquals(75, compact.meters)
                assertEquals(if (font == 1f) 4 else 2, compact.labels)
                // Vertailuluvut luetaan piirretyn janan pikseleistä.
                for (lat in listOf(61.5, 65.7337)) for (zoom in 15..16) for (w in listOf(411, 822)) {
                    val s = 78271.517 * cos(Math.toRadians(lat)) / 2.0.pow(zoom)
                    val m = inspect(w, s).meters
                    println("scale $dpi $font $lat $zoom $w = $m m")
                }
                assertEquals(1, nodes(view).count { it.description() == "Route" })
                assertFalse(nodes(view).any { it.config.contains(SemanticsProperties.Text) })
                inspect(360, 0.0)
                assertEquals(1, starts)
            }
        }
    }

    private fun inspectPixels(image: Bitmap, w: Int, density: Double, scale: Double): Drawing {
        val background = mapBackground.toArgb()
        val pixels = IntArray(w * image.height)
        image.getPixels(pixels, 0, w, 0, 0, w, image.height)
        val last = pixels.indexOfLast { it != background }
        if (scale == 0.0) {
            assertEquals(-1, last)
            return Drawing(0, 0, 0)
        }
        assertTrue("Missing scale bar at width=$w", last >= 0)
        for (i in pixels.indices) if (pixels[i] != background) {
            val x = i % w
            val y = i / w
            if (x < 8 * density || x >= w / 2 || y < 8 * density) fail("($x, $y) width=$w")
        }
        val bottom = last / w + 1
        val row = bottom - (3 * density).roundToInt()
        val line = (0 until w).filter { pixels[row * w + it] != background }
        // Valkoinen ulkoreuna ja musta kehys vievät yhteensä 2 dp kummastakin päästä.
        val length = line.size / density - 4.0
        val meters = (length * scale).roundToInt()
        val distance = listOf(50, 75, 100, 150, 200, 300, 500).minBy { abs(it - meters) }
        assertEquals("Scale $scale, width $w", distance / scale, length, 2.0 / density)
        val sections = if (distance == 75 || distance == 300) 3 else 2
        val start = line.first() + 2 * density
        val step = length * density / sections
        for (i in 0 until sections) {
            val color = if (i % 2 == 0) Color.Black else Color.White
            assertEquals(color.toArgb(), pixels[row * w + (start + (i + 0.5) * step).roundToInt()])
        }
        // Kun väliotsikot puuttuvat, loppuotsikko voi olla yhtä jaksoa leveämpi.
        // Tunnista ensin muste väliotsikoiden kohdalla ja jaa pikselit vasta sitten otsikoille.
        val textEnd = bottom - (7 * density).roundToInt()
        val columns = (0 until w).filter { x -> (0 until textEnd).any { y -> pixels[y * w + x] != background } }
        val intermediate = (1 until sections).filter { i -> columns.any { abs(it - start - i * step) < step / 4 } }
        assertTrue(intermediate.size == sections - 1 || (intermediate.isEmpty() && step / density < 60))
        val indices = listOf(0) + intermediate + sections
        val groups = columns.groupBy { x -> indices.minBy { abs(x - start - it * step) } }
        assertEquals(indices, groups.keys.toList())
        var previous = -w
        for ((i, group) in groups) {
            assertTrue("Label gap: $groups", group.first() - previous - 1 >= floor(4 * density))
            assertEquals(start + i * step, (group.first() + group.last() + 1) / 2.0, 2 * density)
            previous = group.last()
        }
        return Drawing(distance, bottom, groups.size)
    }
}
