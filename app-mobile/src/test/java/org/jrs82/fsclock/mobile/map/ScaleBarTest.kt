package org.jrs82.fsclock.mobile.map

import java.util.Locale
import kotlin.math.*
import org.junit.Assert.*
import org.junit.Test

class ScaleBarTest {
    // Tehtävän vertailutaulukko on riippumaton sovelluksen taulukosta.
    private val distances = intArrayOf(1, 2, 4, 10, 20, 50, 75, 100, 150, 200, 300, 500, 1000, 1500,
        3000, 5000, 10000, 20000, 30000, 50000, 100000, 200000, 300000, 400000, 500000, 600000,
        800000, 1000000, 2000000, 3000000, 4000000, 5000000, 6000000, 8000000, 10000000, 12000000, 15000000)

    private fun sections(m: Int) = when (m) {
        75, 300, 3000, 30000, 300000, 600000, 3000000, 6000000 -> 3
        else -> 2
    }

    private fun scale(latitude: Double, zoom: Double) =
        78271.517 * cos(Math.toRadians(latitude)) / 2.0.pow(zoom)

    // Leveydet sisältävät tekstin reunuksen. Nollan keskipiste on 8 + 10/2 = 13 dp.
    private val width: (Double) -> Double = { m -> when {
        m == 0.0 -> 10.0
        m < 100.0 -> 32.0
        m < 1000.0 -> 40.0
        else -> 56.0
    } }

    @Test fun kemiAfterRotation() {
        val scale = scale(65.7337, 16.0)
        val bar = requireNotNull(scaleBarLayout(scale, 411.0, width))
        assertEquals(75, bar.meters)
        assertEquals(3, bar.sections)
        assertEquals(152.798, bar.lengthDp, 0.001)
        assertTrue(bar.startDp + bar.lengthDp + width(75.0) / 2 <= 205.5)
        assertTrue(bar.showIntermediate)
    }

    @Test fun localizedLabelsUseExactValueAndItsOwnUnit() {
        for (language in listOf("fi-FI", "sv-FI", "en-US")) {
            val locale = Locale.forLanguageTag(language)
            val values = listOf(0.0, 0.5, 25.0, 50.0, 75.0, 100.0, 750.0, 1000.0, 1500.0, 15000000.0)
            val expected = listOf("0", "0,5 m", "25 m", "50 m", "75 m", "100 m", "750 m", "1 km", "1,5 km", "15000 km")
            assertEquals(expected.map { if (language == "en-US") it.replace(',', '.') else it },
                values.map { scaleBarLabel(it, locale) })
        }
    }

    @Test fun invalidScaleOrNoRoomForEndpoints() {
        for (s in listOf(0.0, -0.5, Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY, 0.001)) {
            assertNull(scaleBarLayout(s, 320.0, width))
        }
        assertNull(scaleBarLayout(1.0, 0.0, width))
        assertNull(scaleBarLayout(1.0, 320.0) { 180.0 })
        // Pieninkin taulukon rivi voi olla oikea valinta.
        assertEquals(1, scaleBarLayout(0.01, 320.0, width)?.meters)
    }

    @Test fun keepsLongestBarAndDropsAllCrowdedIntermediateLabels() {
        // 75 / 1,25 = 60 dp, jakso 20 dp. Kahden 16 dp:n tekstin väli on tasan 4 dp.
        val exact = requireNotNull(scaleBarLayout(1.25, 170.0) { 16.0 })
        assertEquals(75, exact.meters)
        assertTrue(exact.showIntermediate)
        val crowded = requireNotNull(scaleBarLayout(1.25, 170.0) { if (it == 50.0) 16.1 else 16.0 })
        assertEquals(75, crowded.meters)
        assertEquals(3, crowded.sections)
        assertFalse(crowded.showIntermediate)
        // Päätyjen väli 4 dp sallitaan, sen alle ei mennä.
        assertNotNull(scaleBarLayout(1.0, 88.0) { 16.0 })
        assertNull(scaleBarLayout(1.001, 88.0) { 16.0 })
    }

    @Test fun everyTableEntryCanBeSelectedAtItsBoundary() {
        distances.forEachIndexed { index, meters ->
            val s = meters / 120.0
            val limit = 2 * (13.0 + meters / s + width(meters.toDouble()) / 2)
            val result = requireNotNull(scaleBarLayout(s, limit, width))
            assertEquals(meters, result.meters)
            assertEquals(sections(meters), result.sections)
            assertNotEquals(meters, scaleBarLayout(s, limit - 0.01, width)?.meters)
            if (index == 0) assertNull(scaleBarLayout(s, limit - 0.01, width))
        }
    }

    // Näillä kasvavilla tekstileveyksillä seuraavan matkan oikea reuna on aina kauempana.
    private fun verify(s: Double, w: Double) {
        val bar = checkNotNull(scaleBarLayout(s, w, width)) { "No bar: $s, $w" }
        val m = bar.meters
        val index = distances.binarySearch(m)
        val end = bar.startDp + bar.lengthDp
        check(index >= 0 && bar.sections == sections(m) && bar.lengthDp == m / s)
        check(bar.startDp - 5 >= 8 && end + width(m.toDouble()) / 2 <= w / 2) { "$bar, $s, $w" }
        if (index < distances.lastIndex) {
            val next = distances[index + 1].toDouble()
            check(13.0 + next / s + width(next) / 2 > w / 2) { "Too short: $bar, $s, $w" }
        }
        val step = bar.lengthDp / bar.sections
        var right = bar.startDp + 5
        var fits = true
        for (i in 1..bar.sections) {
            val center = bar.startDp + i * step
            val half = width(m.toDouble() * i / bar.sections) / 2
            if (center - half - right < 4.0 - 1e-9) fits = false
            right = center + half
        }
        check(fits == bar.showIntermediate && end - width(m.toDouble()) / 2 - (bar.startDp + 5) >= 4.0)
    }

    @Test fun allWidthTransitionsAtEveryHundredthDegreeAndZoom() {
        val factors = DoubleArray(1601) { 2.0.pow(3 + it / 100.0) }
        for (lat in 5500..7000) {
            val base = 78271.517 * cos(Math.toRadians(lat / 100.0))
            for (factor in factors) {
                val s = base / factor
                verify(s, 320.0)
                verify(s, 1000.0)
                for (m in distances) {
                    val boundary = 2 * (13.0 + m / s + width(m.toDouble()) / 2)
                    if (boundary < 320.0) continue
                    if (boundary > 1000.0) break
                    verify(s, boundary)
                    val below = (ceil(boundary * 100) - 1) / 100
                    val above = (floor(boundary * 100) + 1) / 100
                    if (below >= 320.0) verify(s, below)
                    if (above <= 1000.0) verify(s, above)
                }
            }
        }
    }

    @Test fun directWidthLatitudeZoomGrid() {
        for (lat in 110..140) for (zoom in 60..380) {
            val s = scale(lat / 2.0, zoom / 20.0)
            for (w in 320..1000) verify(s, w.toDouble())
        }
    }
}
