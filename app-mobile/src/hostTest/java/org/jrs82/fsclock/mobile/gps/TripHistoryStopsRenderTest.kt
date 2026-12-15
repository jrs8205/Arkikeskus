package org.jrs82.fsclock.mobile.gps

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.semantics.SemanticsProperties
import org.jrs82.fsclock.R
import org.junit.Assert.*
import org.junit.Test
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment
import java.util.Locale

class TripHistoryStopsRenderTest : TripHistoryRenderFixture() {
    private val stops = listOf(
        RouteStop(StopKind.BEFORE, 0, at(day, 7, 0), at(day, 7, 1), 60000, 60.0, 24.0),
        RouteStop(StopKind.STOP, 1, at(day, 7, 3), at(day, 7, 3) + 35000, 35000, 60.1, 24.1),
        RouteStop(StopKind.STOP, 2, at(day, 8, 3), at(day, 8, 5), 120000, 60.12, 24.1),
        RouteStop(StopKind.AFTER, 0, at(day, 9, 5), at(day, 9, 7), 120000, 60.2, 24.2),
    )
    private val point = RoutePoint(1, 0, 0, 60.0, 24.0, 0f, false)
    private val address = "Pitkänsillanranta 12 A, Helsinki"
    private val route = TripRoute(listOf(point, point.copy(lat = 61.0)), stops,
        listOf(RoutePlace(PlaceKey.of(60.12, 24.1), address, "addresses", 10)))

    @Test fun tripPageShowsStopsAndStandingRows() {
        for (lang in listOf("fi-rFI", "sv-rFI", "en-rUS")) for (font in listOf(1f, 1.5f)) {
            RuntimeEnvironment.setQualifiers("$lang-w320dp-h1100dp-port")
            RuntimeEnvironment.setFontScale(font)
            Robolectric.buildActivity(ComponentActivity::class.java).setup().use { controller ->
                val activity = controller.get()
                val format = HistoryFormat(activity, activity.resources.configuration.locales[0], zone, day, true)
                val markers = historyMarkers(early, route)
                activity.setContent { MaterialTheme { Column {
                    TripStopsCard(markers, format, null) {}
                    MarkerCard(markers[1], format, day = true)
                } } }
                val view = activity.window.decorView
                val count = activity.getString(R.string.gps_route_stops, 1)
                assertTextFits(view, count)
                assertTextFits(view, activity.getString(R.string.gps_route_before, "01:00"))
                assertTextFits(view, activity.getString(R.string.gps_route_after, "02:00"))
                assertTextFits(view, "1 · " + format.interval(markers[1].interval) + " · 02:00")
                assertTextFits(view, activity.getString(R.string.gps_route_stop_title, 1))
                val prefix = when (lang) {
                    "fi-rFI" -> "Matka"
                    "sv-rFI" -> "Resa"
                    else -> "Trip"
                }
                val tripLine = "$prefix ${format.interval(early)}"
                text(view, tripLine)
                assertTextFits(view, tripLine)
                val names = nodes(view, false).filter { node ->
                    node.config.contains(SemanticsProperties.Text) &&
                        node.config[SemanticsProperties.Text].any { it.text == address }
                }
                assertEquals(2, names.size)
                names.forEach { assertTextFits(view, address, it) }
                assertTrue(names[1].boundsInRoot.top > names[0].boundsInRoot.bottom)
                assertFalse(nodes(view).any { it.description().contains("35 s") })
            }
        }
    }

    @Test fun stopRowsHaveSpokenDescription() {
        for ((lang, words) in mapOf(
            "fi-rFI" to listOf("Pysähdys", "1 minuutti", "2 minuuttia"),
            "sv-rFI" to listOf("Stopp", "1 minut", "2 minuter"),
            "en-rUS" to listOf("Stop", "1 minute", "2 minutes"),
        )) {
            RuntimeEnvironment.setQualifiers("$lang-w360dp-h750dp-port")
            Robolectric.buildActivity(ComponentActivity::class.java).setup().use { controller ->
                val activity = controller.get()
                val format = HistoryFormat(activity, activity.resources.configuration.locales[0], zone, day, true)
                var picked: HistoryMarker? = null
                val markers = historyMarkers(early, route)
                activity.setContent { MaterialTheme {
                    TripStopsCard(markers, format, markers[1].key) { picked = it }
                } }
                val view = activity.window.decorView
                val labels = listOf(activity.getString(R.string.gps_route_start), words[0] + " 1,",
                    activity.getString(R.string.gps_route_end))
                val rows = labels.map { described(view, it) }
                assertTrue(rows.zipWithNext().all { (a, b) -> a.boundsInRoot.bottom <= b.boundsInRoot.top })
                assertTrue(rows.first().description().contains(words[1]))
                assertTrue(rows.last().description().contains(words[2]))
                assertTrue(rows.first().description().contains(format.start(early.historyInterval(), true)))
                assertTrue(rows.last().description().contains(format.end(early.historyInterval(), true)))
                val time = format.interval(markers[1].interval, spoken = true)
                assertEquals("${words[0]} 1, $time, ${words[2]}, $address", rows[1].description())
                for ((i, row) in rows.withIndex()) {
                    assertTrue(row.boundsInRoot.height >= 48 * view.resources.displayMetrics.density - 0.5f)
                    assertFalse(row.config.contains(SemanticsProperties.Text))
                    assertEquals(i == 1, row.config[SemanticsProperties.Selected])
                    click(row)
                    assertEquals(markers[i], picked)
                }
            }
        }
    }

    @Test fun tripWithoutStopsSaysNoStops() {
        RuntimeEnvironment.setQualifiers("en-rUS-w360dp-h750dp-port")
        Robolectric.buildActivity(ComponentActivity::class.java).setup().use { controller ->
            val activity = controller.get()
            val format = HistoryFormat(activity, Locale.US, zone, day, false)
            val markers = historyMarkers(late, route.copy(stops = listOf(stops[1])))
            activity.setContent { MaterialTheme { TripStopsCard(markers, format, null) {} } }
            val view = activity.window.decorView
            val empty = text(view, activity.getString(R.string.gps_route_no_stops))
            assertTrue(described(view, format.start(late.historyInterval())).boundsInRoot.bottom <= empty.boundsInRoot.top)
            assertTrue(described(view, format.end(late.historyInterval())).boundsInRoot.top >= empty.boundsInRoot.bottom)
        }
    }
}
