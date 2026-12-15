package org.jrs82.fsclock.mobile.gps

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import kotlinx.coroutines.flow.flowOf
import org.jrs82.fsclock.R
import org.junit.Assert.*
import org.junit.Test
import org.robolectric.Robolectric

class TripHistoryRouteQueriesRenderTest : TripHistoryRenderFixture() {
    @Test fun historyListDoesNotLoadRoutes() {
        Robolectric.buildActivity(ComponentActivity::class.java).setup().use { controller ->
            val activity = controller.get()
            seed(activity)
            var mapCount = 0
            val requests = mutableListOf<List<String>>()
            val read = { _: Context, rows: List<org.jrs82.fsclock.db.TripEntity> ->
                val ids = rows.map { it.id }
                requests.add(ids)
                flowOf(ids.associateWith { TripRoute() })
            }
            activity.setContent { CompositionLocalProvider(LocalHistoryRouteSource provides read,
                org.jrs82.fsclock.mobile.map.LocalTripMap provides { _, _ ->
                    androidx.compose.runtime.SideEffect { mapCount++ }
                    noMapScale
                }) {
                MaterialTheme { TripHistoryScreen(true, {}) }
            } }
            val view = activity.window.decorView
            val singleDay = described(view, "1 trip")
            assertTrue(requests.isEmpty())
            click(singleDay)
            text(view, activity.getString(R.string.gps_route_missing))
            assertEquals(listOf(listOf(single.id)), requests)
            assertEquals("tripWithoutRouteShowsNoMap", 0, mapCount)
            activity.onBackPressedDispatcher.onBackPressed()
            click(described(view, "2 trips"))
            text(view, "2 trips")
            assertEquals(setOf(late.id, early.id), requests.last().toSet())
        }
    }
}
