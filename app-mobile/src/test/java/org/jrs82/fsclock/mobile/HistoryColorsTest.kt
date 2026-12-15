package org.jrs82.fsclock.mobile

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.compositeOver
import org.jrs82.fsclock.mobile.gps.dayRouteColor
import org.junit.Assert.assertTrue
import org.junit.Test

class HistoryColorsTest {
    private fun assertContrast(ink: Color, surface: Color, minimum: Float = 4.5f) {
        val a = ink.luminance()
        val b = surface.luminance()
        val contrast = (maxOf(a, b) + 0.05f) / (minOf(a, b) + 0.05f)
        assertTrue("Contrast $contrast for $ink on $surface", contrast >= minimum)
    }

    @Test fun historyColorsMeetContrastInBothThemes() {
        for (scheme in listOf(LightColors, DarkColors)) {
            val card = scheme.surfaceContainer
            for (background in listOf(scheme.background, card)) {
                assertContrast(scheme.onSurface, background)
                assertContrast(scheme.onSurfaceVariant, background)
            }
            val pillInk = scheme.onSurfaceVariant
            assertContrast(pillInk, pillInk.copy(alpha = 0.14f).compositeOver(card))
            assertContrast(scheme.primary, scheme.primary.copy(alpha = 0.14f).compositeOver(card))
            assertContrast(scheme.error, scheme.background)
            for (index in 0 until 6) {
                assertContrast(dayRouteColor(index), card, 3f)
                assertContrast(dayRouteColor(index), Color.White)
            }
        }
    }
}
