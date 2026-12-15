package org.jrs82.fsclock.mobile.gps

import org.junit.Assert.*
import org.junit.Test

class TripRouteTest {
    @Test fun historyCountsOnlyContinuousMinutesInRecordedOrder() {
        val trip = org.jrs82.fsclock.db.TripEntity("a", 100, 999, true, 0.0, 0, 0, 0f)
        fun model(vararg durations: Long) = historyMarkers(trip, TripRoute(listOf(point(1), point(2)),
            durations.mapIndexed { i, ms ->
                RouteStop(StopKind.STOP, i + 5, 8000L - i, 8100L - i, ms, 60.0, 24.0)
            }))
        val morning = model(1000, 457000, 3000, 2000)
        assertEquals(listOf(StopKind.BEFORE, StopKind.STOP, StopKind.AFTER), morning.map { it.kind })
        assertEquals(457000L, morning[1].durationMs)
        assertEquals(1, morning[1].number)
        assertEquals(100L, morning.first().interval.startedAtMs)
        assertTrue(morning.first().interval.estimatedStart)
        assertEquals(999L, morning.last().interval.endedAtMs)
        assertEquals(point(2).lon, morning.last().lon, 0.0)
        val afternoon = model(94000, 9000, 1000, 71000, 3000).filter { it.kind == StopKind.STOP }
        assertEquals(listOf(1, 2), afternoon.map { it.number })
        assertEquals(listOf(94000L, 71000L), afternoon.map { it.durationMs })
        assertEquals(listOf(1), model(59999, 60000, 35000, 35000).filter { it.kind == StopKind.STOP }.map { it.number })
        assertEquals(60000L, model(59999, 60000)[1].durationMs)
        assertTrue(historyMarkers(trip, TripRoute()).isEmpty())
    }

    @Test fun endpointsExistWithoutStandingAndOnlyQualifyingEdgesAreSummed() {
        val trip = org.jrs82.fsclock.db.TripEntity("a", 100, 999, false, 0.0, 0, 0, 0f)
        fun edge(kind: StopKind, ms: Long) = RouteStop(kind, 0, 0, ms, ms, 60.0, 24.0)
        val one = TripRoute(listOf(point(1)))
        val markers = historyMarkers(trip, one)
        assertEquals(2, markers.size)
        assertNotEquals(markers.first().key, markers.last().key)
        val edges = historyMarkers(trip, one.copy(stops = listOf(
            edge(StopKind.BEFORE, 40000), edge(StopKind.BEFORE, 30000),
            edge(StopKind.AFTER, 59999), edge(StopKind.AFTER, 60000), edge(StopKind.AFTER, 61000))))
        assertEquals(listOf(0L, 121000L), edges.map { it.durationMs })
        val stationary = historyMarkers(trip, finishRoute(listOf(point(1), point(62))))
        assertEquals(listOf(61000L, 0L), stationary.map { it.durationMs })
    }

    private fun point(second: Int, speed: Int = 0, segment: Long = 1) =
        RoutePoint(segment, second * 1000L, 100000L + second * 1000L,
            60.0, 24.0 + second * 0.00001, speed.toFloat(), speed > 0)

    @Test fun stopsSplitByMovementAndIgnoreStartAndEndStanding() {
        val raw = (0..172).map { point(it, if (it in 3..4 || it in 41..42 || it in 164..165) 4 else 0) }
        val route = finishRoute(raw)
        val numbered = route.stops.filter { it.kind == StopKind.STOP }
        assertEquals(listOf(35_000L, 120_000L), numbered.map { it.durationMs })
        assertEquals(raw[5].lon, numbered.first().lon, 0.0)
        assertEquals(listOf(StopKind.BEFORE, StopKind.STOP, StopKind.STOP, StopKind.AFTER), route.stops.map { it.kind })
    }

    @Test fun stopsSumMatchesStoppedTime() {
        val calc = TripCalculator()
        calc.start(0)
        val raw = (1..60).map { point(it, if (it in 10..15 || it in 30..40) 8 else 0) }
        raw.forEach { calc.onFix(GpsFix(it.runMs, it.lat, it.lon, it.speed, 3f, null)) }
        calc.finish(61_000)
        val edges = raw.toMutableList()
        edges[0] = edges.first().copy(leadMs = 1000)
        edges[edges.lastIndex] = edges.last().copy(tailMs = 1000)
        assertEquals(calc.snapshot(61_000).stoppedMs, finishRoute(edges).stops.sumOf { it.durationMs })
    }

    private fun record(fixes: List<RoutePoint>): Pair<TripSnapshot, TripRoute> {
        val calculator = TripCalculator()
        calculator.start(0)
        var segment = 0L
        val raw = fixes.map { p ->
            val fix = GpsFix(p.runMs, p.lat, p.lon, p.speed, 3f, null, p.wallMs)
            val accepted = requireNotNull(calculator.onFix(fix))
            if (accepted.startsSegment) segment++
            accepted.routePoint(segment, fix)
        }
        val end = raw.last().runMs
        calculator.finish(end)
        val route = finishRoute(raw)
        assertEquals(route, finishRoute(route.points))
        return calculator.snapshot(end) to route
    }

    @Test fun gpsGapWithoutMovementIsStop() {
        val entry = (0..15).map { point(it, if (it < 4) 0 else 6) }
        val exit = (2715..2730).map { point(it, 6) }
        val (trip, route) = record(entry + exit)
        val stop = route.stops.single { it.kind == StopKind.STOP }
        assertEquals(1, stop.number)
        assertEquals(2_700_000L, stop.durationMs)
        assertEquals(entry.last().lat, stop.lat, 0.0)
        assertEquals(entry.last().lon, stop.lon, 0.0)
        assertEquals(entry.last().wallMs, stop.startMs)
        assertEquals(exit.first().wallMs, stop.endMs)
        assertEquals(2, route.points.map { it.segment }.distinct().size)
        assertEquals(trip.stoppedMs, route.stops.sumOf { it.durationMs })
    }

    @Test fun creditedGapIsNotStop() {
        // Katko on matkan ainoa liike. Sen molemmin puolin seisotaan.
        val entry = (0..8).map { point(it).copy(lon = 24.0) }
        val exit = (68..75).map { point(it).copy(lon = 24.005) }
        val (trip, route) = record(entry + exit)
        assertEquals(60_000L, trip.movingMs)
        assertEquals(listOf(StopKind.BEFORE, StopKind.AFTER), route.stops.map { it.kind })
        assertEquals(listOf(8000L, 7000L), route.stops.map { it.durationMs })
    }

    @Test fun stopsSumMatchesStoppedTimeWithGaps() {
        val first = (0..20).map { point(it, if (it in 4..18) 6 else 0).copy(lon = 24.0) }
        val middle = (80..100).map { point(it, if (it in 84..94) 6 else 0).copy(lon = 24.01 + (it - 80) * .00001) }
        val last = (160..180).map { point(it, if (it in 166..174) 6 else 0).copy(lon = middle.last().lon) }
        val (trip, route) = record(first + middle + last)
        val stop = route.stops.single { it.startMs < last.first().wallMs && it.endMs > last.first().wallMs }
        assertEquals(StopKind.STOP, stop.kind)
        assertTrue(stop.startMs < middle.last().wallMs)
        assertEquals(stop.endMs - stop.startMs, stop.durationMs)
        assertEquals(middle.last().lon, stop.lon, 0.0)
        assertEquals(trip.stoppedMs, route.stops.sumOf { it.durationMs })
        val restored = org.json.JSONObject().apply { putRoute(route) }.readRoute()
        assertEquals(route.stops, finishRoute(restored.points).stops)
    }

    @Test fun pauseAndCarWaitAreNotStops() {
        val first = (0..10).map { point(it, if (it in 1..4) 5 else 0) }
        val next = (11..23).map { point(it, if (it in 17..20) 5 else 0, 2).copy(wallMs = 1000000L + it * 1000) }
        val stops = finishRoute(first + next).stops.filter { it.kind == StopKind.STOP }
        assertEquals(2, stops.size)
        assertTrue(stops.all { it.durationMs in 1..6000 })
    }

    @Test fun thinningKeepsEndsStopsAndPauseBoundaries() {
        val raw = (0..999).map { point(it, 8, if (it < 500) 1 else 2) }.toMutableList()
        assertEquals(listOf(0L, 499000L, 500000L, 999000L), finishRoute(raw).points.map { it.runMs })
        raw[250] = raw[250].copy(lat = 60.001)
        assertTrue(finishRoute(raw).points.any { it.runMs == 250000L && it.lat == 60.001 })
    }

    @Test fun routeSurvivesRestoreAndFinishIsIdempotent() {
        val first = (0..80).map { point(it, if (it in 10..30) 6 else 0) }
        val next = (81..120).map { point(it, if (it in 90..110) 6 else 0, 2) }
        val stored = finishRoute(first)
        assertEquals(stored, finishRoute(stored.points))
        assertEquals(finishRoute(first + next), finishRoute(stored.points + next))
    }
}
