package org.jrs82.fsclock.mobile.map

import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import org.jrs82.fsclock.mobile.gps.GpsFix
import org.jrs82.fsclock.mobile.gps.GpsReading
import org.jrs82.fsclock.mobile.gps.RouteAnchor
import org.jrs82.fsclock.mobile.gps.RoutePoint
import org.jrs82.fsclock.mobile.gps.TripPhase
import org.junit.Assert.*
import org.junit.Test

class DashboardMapLocationTest {
    private val now = 180_000L
    private val gps = GpsFix(now - 8000, 60.0, 24.0, null, 5f, null)
    private val approximate = MapLocation.Approximate(61.0, 25.0, 600f, now - 120_000)

    @Test fun publishedRouteWaitsForTheDisplayedFixAndThenRestoresEveryTurn() {
        val points = listOf(1000L, 5000L, 7000L, 8000L).map {
            RoutePoint(7, it, 0, 60.0, 24.0 + it / 1e6, 10f, true)
        }
        val anchor = RouteAnchor(7, 8000, gps.rtMs + 2000)
        fun draw(location: MapLocation? = MapLocation.Gps(gps), phase: TripPhase = TripPhase.RUNNING,
                 time: Long = now) = drivingRoute(points, phase, anchor, location, time)

        val early = draw()
        assertEquals(points.take(2), early.points)
        assertEquals(RouteExtension(points[1], gps), early.extension)
        val middle = gps.copy(rtMs = gps.rtMs + 1000, lon = points[2].lon)
        assertEquals(points.take(3), draw(MapLocation.Gps(middle)).points)
        assertNull(draw(MapLocation.Gps(middle)).extension)
        val latest = gps.copy(rtMs = anchor.rtMs, lon = points.last().lon)
        val caught = draw(MapLocation.Gps(latest))
        assertSame(points, caught.points)
        assertNull(caught.extension)
        val beyond = gps.copy(rtMs = anchor.rtMs + 500)
        assertEquals(RouteExtension(points.last(), beyond), draw(MapLocation.Gps(beyond)).extension)

        for (full in listOf(draw(null), draw(approximate), draw(time = now + 1),
            draw(phase = TripPhase.PAUSED), draw(phase = TripPhase.FINISHED))) {
            assertSame(points, full.points)
            assertNull(full.extension)
        }
    }

    @Test fun clippingNeverConnectsAcrossSegmentsEvenWhenTheWholeNewSegmentIsAhead() {
        val previous = RoutePoint(6, 4000, 0, 60.0, 24.0, 10f, true)
        val points = listOf(previous, previous.copy(segment = 7, runMs = 7000))
        val anchor = RouteAnchor(7, 7000, gps.rtMs + 1000)
        val route = drivingRoute(points, TripPhase.RUNNING, anchor, MapLocation.Gps(gps), now)
        assertEquals(listOf(previous), route.points)
        assertNull(route.extension)
        val first = drivingRoute(points.takeLast(1), TripPhase.RUNNING, anchor, MapLocation.Gps(gps), now)
        assertTrue(first.points.isEmpty())
        assertNull(first.extension)
        val tail = MapGeometry.tail(points, 1, null)
        assertTrue(tail.features.isEmpty())
    }

    @Test fun shortSourceIncludesTheJoinAndEveryVisiblePointBeforeTheExtension() {
        val points = (1L..5L).map { RoutePoint(7, it * 1000, 0, 60.0, 24.0 + it / 1000.0, 10f, true) }
        val tail = MapGeometry.tail(points, 3, RouteExtension(points.last(), gps)).features
        assertEquals(points.drop(2).map { it.lon }, tail.first().geometry.coordinates.map { it.longitude })
        assertEquals(listOf(points.last().lon, gps.lon), tail.last().geometry.coordinates.map { it.longitude })
        assertTrue(MapGeometry.tail(points, points.size, null).features.isEmpty())
    }

    @Test fun bothDrivingEdgesAreBelowBothBlueLines() {
        assertEquals(listOf("trip-edge-0", "trip-tail-edge", "trip-line-0", "trip-tail"),
            drivingLayers.map { it.id })
        assertEquals(listOf(true, true, false, false), drivingLayers.map { it.edge })
        assertEquals(listOf(false, true, false, true), drivingLayers.map { it.tail })
    }

    @Test fun extensionNeedsCurrentGpsAndTheSameRunningSegment() {
        val last = RoutePoint(7, 5000, 0, 60.0, 23.99, 10f, true)
        val latest = RouteAnchor(7, 6000, gps.rtMs)
        val location = MapLocation.Gps(gps)
        fun line(phase: TripPhase = TripPhase.RUNNING, point: RoutePoint? = last,
                 anchor: RouteAnchor? = latest, position: MapLocation? = location, time: Long = now) =
            drivingRoute(listOfNotNull(point), phase, anchor, position, time).extension
        val expected = RouteExtension(last, gps)
        assertEquals(expected, line())
        for (phase in listOf(TripPhase.NONE, TripPhase.PAUSED, TripPhase.FINISHED)) assertNull(line(phase))
        assertNull(line(point = null))
        assertNull(line(anchor = null))
        assertNull(line(position = approximate))
        assertNull(line(position = null))
        assertNull(line(time = now + 1))
        assertNull(line(anchor = latest.copy(segment = 8)))
        assertNull(line(anchor = latest.copy(rtMs = gps.rtMs - 10001)))
        // Ohjaimen uusin mittaus voi ehtiä näytölle ennen saman mittauksen sijaintipistettä.
        assertEquals(expected, line(anchor = latest.copy(rtMs = gps.rtMs + 1)))
        assertNull(line(anchor = latest.copy(rtMs = gps.rtMs + 1001)))
        assertNull(line(point = last.copy(runMs = 6001)))
        assertNull(line(point = last.copy(lon = gps.lon, runMs = 6000)))
        val newer = last.copy(lon = 23.999, runMs = 5500)
        assertEquals(expected.copy(from = newer), line(point = newer))
        val noSpeed = gps.copy(rtMs = gps.rtMs + 1000, speedMps = null)
        assertEquals(expected.copy(to = noSpeed), line(position = MapLocation.Gps(noSpeed)))
        assertTrue(MapGeometry.extension(null).features.isEmpty())
        val coords = MapGeometry.extension(expected).features.single().geometry.coordinates
        assertEquals(listOf(last.lon, gps.lon), coords.map { it.longitude })
        assertEquals(listOf(last.lat, gps.lat), coords.map { it.latitude })
    }

    @Test fun mapLocationPrefersFreshGps() {
        assertEquals(MapLocation.Gps(gps), selectMapLocation(GpsReading(gps), approximate, now))
    }

    @Test fun mapLocationUsesRecentApproximateWithoutGps() {
        for (reading in listOf(GpsReading(), GpsReading(gps.copy(rtMs = gps.rtMs - 1)),
            GpsReading(gps, providerPresent = false), GpsReading(gps, providerEnabled = false))) {
            assertEquals(approximate, selectMapLocation(reading, approximate, now))
        }
    }

    @Test fun mapLocationIgnoresStaleApproximate() {
        assertNull(selectMapLocation(GpsReading(), approximate, now + 1))
        assertNull(selectMapLocation(GpsReading(), null, now))
    }

    @Test fun newSampleCanArriveBetweenDashboardTicks() {
        val newSample = approximate.copy(rtMs = now + 300)
        assertEquals(newSample, selectMapLocation(GpsReading(), newSample, now))
    }

    @Test fun approximateZoomFitsAccuracyInTheShorterMapDimension() {
        assertEquals(15.0, approximate.copy(accuracyM = 5f).zoomToFit(220.0), 0.0)
        val zoom = approximate.zoomToFit(220.0)
        assertTrue(zoom < 15.0)
        val metersPerDp = 40_075_016.7 * kotlin.math.cos(Math.toRadians(approximate.lat)) /
            (512 * Math.pow(2.0, zoom))
        assertTrue(2 * approximate.accuracyM / metersPerDp < 220.0)
    }

    @Test fun nativeScaleBarIsOffAndCompassClearsTheMeasuredPortraitCard() {
        // Sama kartta avataan pystyssä, käännetään vaakaan ja takaisin isommalla kortilla.
        for ((landscape, cardHeight, expectedTop) in listOf(
            Triple(false, 64.dp, 64.dp),
            Triple(true, 64.dp, 0.dp),
            Triple(false, 104.dp, 104.dp),
            Triple(true, 104.dp, 0.dp),
        )) {
            val ornaments = tripMapOrnaments(landscape, cardHeight)
            assertFalse(ornaments.isScaleBarEnabled)
            assertEquals(Alignment.TopEnd, ornaments.compassAlignment)
            assertEquals(expectedTop, ornaments.padding.calculateTopPadding())
            assertEquals(0.dp, ornaments.padding.calculateLeftPadding(LayoutDirection.Ltr))
        }
        val history = tripMapOrnaments()
        assertFalse(history.isScaleBarEnabled)
        assertEquals(Alignment.TopEnd, history.compassAlignment)
        assertEquals(0.dp, history.padding.calculateTopPadding())
    }
}
