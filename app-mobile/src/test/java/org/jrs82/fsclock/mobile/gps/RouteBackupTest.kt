package org.jrs82.fsclock.mobile.gps

import org.json.JSONObject
import org.jrs82.fsclock.db.TripEntity
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.sin

class RouteBackupTest {
    @Test fun optionalPlacesKeepVersionOneRouteAndSkipBrokenNames() {
        val p = RoutePoint(1, 0, 1000, 60.0, 24.0, 0f, false, compacted = true)
        val old = TripRoute(listOf(p, p.copy(lat = 61.0)), listOf(
            RouteStop(StopKind.STOP, 1, 0, 2000, 2000, 60.0, 24.1),
            RouteStop(StopKind.STOP, 8, 2000, 63000, 61000, 60.5, 24.2)))
        val oldFile = row.toJson().apply { putRoute(old) }
        assertFalse(oldFile.has("places"))
        val restored = oldFile.readRoute()
        assertEquals(old.stops, restored.stops)
        assertEquals(1, historyMarkers(row, restored).single { it.kind == StopKind.STOP }.number)
        val places = listOf(PlaceKey.of(60.0, 24.0), PlaceKey.of(60.5, 24.2), PlaceKey.of(61.0, 24.0))
            .mapIndexed { i, key -> RoutePlace(key, "Testikatu $i, Helsinki", "addresses", 123L) }
        val rich = row.toJson().apply { putRoute(old.copy(places = places)) }
        val array = rich.getJSONArray("places")
        array.getJSONObject(0).put("displayName", "Helsinki")
        assertEquals(2, rich.readRoute().places.size)
        array.getJSONObject(0).put("displayName", places[0].displayName)
        assertEquals(3, array.length())
        array.put(JSONObject.NULL).put(JSONObject().put("displayName", false))
            .put(JSONObject(array.getJSONObject(0).toString()).put("latE6", 30000000))
        val back = JSONObject(rich.toString()).readRoute()
        assertEquals(places, back.places)
        assertEquals(places.map { it.displayName }, historyMarkers(row, back).map { it.place })
        assertEquals(old.stops, back.stops)
        rich.remove("stops")
        assertEquals(2, rich.readRoute().places.size)
    }

    private val row = TripEntity("id", 1000, 3601000, false, 32000.0, 3600000, 3500000, 15f)
    private fun route() = finishRoute((0..3600).map { i ->
        val speed = if (i % 600 in 250..285) 0f else 9f
        RoutePoint(1, i * 1000L, 1000L + i * 1000L, 60 + sin(i / 80.0) * 0.0015,
            24 + i * 0.0001, speed, speed > 0)
    })

    @Test fun backupRoundTripWithAndWithoutRoute() {
        val original = route()
        val rich = row.toJson().apply { putRoute(original) }
        assertTrue(row.sameFinish(rich.tripOrNull()))
        val result = rich.readRoute()
        assertEquals(original.points.size, result.points.size)
        assertEquals(original.stops.map { it.durationMs }, result.stops.map { it.durationMs })
        original.points.zip(result.points).forEach { (a, b) ->
            assertEquals(a.wallMs, b.wallMs)
            assertEquals(a.lon, b.lon, 0.000001)
            assertEquals(a.lat, b.lat, 0.000001)
        }
        assertEquals(TripRoute(), row.toJson().readRoute())
    }

    @Test fun oldBackupWithoutRouteRestores() {
        val root = JSONObject().apply { putTrips(listOf(row)) }
        assertTrue(row.sameFinish(tripEntries(root).single()))
        assertEquals(TripRoute(), root.getJSONArray("trips").getJSONObject(0).readRoute())
    }

    @Test fun resumedSegmentCanStartBeforeLastSavedGpsBatch() {
        // Prosessi ehti kirjoittaa GPS-erän ennen uusinta mittariston aikatallennusta.
        val a = (0..14).map { i -> RoutePoint(1, i * 1000L, i * 1000L, 60.0, 24.0, 4f, true) }
        val b = (0..12).map { i -> RoutePoint(2, (i + 8) * 1000L, (i + 30) * 1000L,
            60.1, 24.0, if (i < 6) 0f else 4f, i >= 6) }
        val route = finishRoute(a + b)
        assertEquals(listOf(StopKind.STOP), route.stops.map { it.kind })
        val restored = row.toJson().apply { putRoute(route) }.readRoute()
        assertEquals(route.points.map { it.runMs }, restored.points.map { it.runMs })
    }

    @Test fun backupRouteSizeBudget() {
        val route = route()
        val bytes = row.toJson().apply { putRoute(route) }.toString().toByteArray().size
        println("3601 GPS fixes, ${route.points.size} stored points, ${route.stops.size} stops, $bytes UTF-8 bytes")
        assertTrue(bytes.toString(), bytes <= 10000)
    }
}
