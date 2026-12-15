package org.jrs82.fsclock.mobile.gps

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import org.jrs82.fsclock.R
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import org.junit.Test
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment
import java.util.Locale

class TripHistoryMapPanelRenderTest : TripHistoryRenderFixture() {
    @Test fun viewSelectorFitsFourOptionsAtLargeFont() {
        for (lang in listOf("fi-rFI", "sv-rFI", "en-rUS")) {
            RuntimeEnvironment.setQualifiers("$lang-w360dp-h750dp-port")
            RuntimeEnvironment.setFontScale(1.5f)
            Robolectric.buildActivity(ComponentActivity::class.java).setup().use { controller ->
                val activity = controller.get()
                var picked: DashboardView? = null
                activity.setContent { MaterialTheme {
                    ViewSelector(DashboardView.BASIC, { picked = it }, Modifier.fillMaxSize()
                        .then(Modifier.padding(horizontal = 16.dp)))
                } }
                val view = activity.window.decorView
                val keys = listOf(R.string.gps_view_basic, R.string.gps_view_trip, R.string.gps_view_full, R.string.gps_view_map)
                val tops = keys.map { text(view, activity.getString(it)).boundsInRoot.top }
                org.junit.Assert.assertEquals("Neljä valintaa samalla rivillä: $lang", 1, tops.distinct().size)
                for ((i, key) in keys.withIndex()) {
                    val label = activity.getString(key)
                    assertTextFits(view, label)
                    click(text(view, label))
                    org.junit.Assert.assertEquals(DashboardView.entries[i], picked)
                }
            }
        }
    }

    @Test fun mapInfoCardAndSpeedBall() {
        for (land in listOf(false, true)) {
            RuntimeEnvironment.setQualifiers(if (land) "en-rUS-w750dp-h360dp-land" else "en-rUS-w360dp-h750dp-port")
            RuntimeEnvironment.setFontScale(1.5f)
            Robolectric.buildActivity(ComponentActivity::class.java).setup().use { controller ->
                val activity = controller.get()
                val reading = GpsReading(GpsFix(1000, 60.0, 24.0, 14.45f, 3f, null))
                activity.setContent { MaterialTheme {
                    DashboardMapPanel(reading, 1500, late.snapshot(), Locale.US, "15:45", land, Modifier.fillMaxSize(), emptyList(), false)
                } }
                val view = activity.window.decorView
                assertTextFits(view, "15:45")
                assertTextFits(view, "1.60 km")
                assertTextFits(view, "02:00")
                if (land) {
                    for (label in listOf("15:45", "1.60 km", "02:00", activity.getString(R.string.gps_label_total_time))) {
                        org.junit.Assert.assertTrue(label, text(view, label).boundsInRoot.left > view.width / 2f)
                    }
                }
                described(view, "52 km/h")
                org.junit.Assert.assertFalse(nodes(view).any { it.description() == "Close expanded map" })
            }
        }
    }

    @Test fun speedBallShowsDashWithoutFreshFix() {
        Robolectric.buildActivity(ComponentActivity::class.java).setup().use { controller ->
            val activity = controller.get()
            activity.setContent { MaterialTheme {
                DashboardMapPanel(GpsReading(GpsFix(1000, 60.0, 24.0, 14.45f, 3f, null)),
                    9100, TripSnapshot(), Locale.US, "15:45", false, Modifier.fillMaxSize(), emptyList(), false)
            } }
            text(activity.window.decorView, TripFormat.EMPTY, merged = false)
        }
    }
}
