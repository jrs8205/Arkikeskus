package org.jrs82.fsclock.mobile.map

import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.IntSize
import org.jrs82.fsclock.mobile.gps.*
import org.junit.Assert.*
import org.junit.Test

class TripMapTest {
    @Test fun cameraStartsAtRouteAndKeepsTheOriginalWhenEnlargedWithoutGestures() {
        val paths = listOf(MapPath(listOf(p(0, 1), p(10, 1))))
        val small = fitHistory(paths, IntSize(320, 180), 1f)
        assertEquals(24.005, small.lon, 0.00001)
        assertEquals(60.0, small.lat, 0.00001)
        assertEquals(small.zoom, fitHistory(paths, IntSize(640, 360), 2f).zoom, 0.00001)
        val camera = HistoryCamera()
        camera.record(false, small)
        val large = camera.initial(true, 400, 720)!!
        assertEquals(small.zoom, large.zoom, 0.0)
        camera.record(true, large.copy(lon = 25.0))
        assertEquals(small, camera.initial(false, 320, 180))
        camera.moved = true
        val back = camera.initial(false, 320, 180)!!
        assertEquals(25.0, back.lon, 0.0)
        assertEquals(small.zoom - 2, back.zoom, 0.00001)
        camera.record(false, back)
        assertEquals(back.zoom, camera.initial(true, 500, 700)!!.zoom, 0.0)
    }

    @Test fun nearestHitAndRepeatedTiesUseScreenDp() {
        val points = listOf("start", "end", "stop")
        val tap = androidx.compose.ui.unit.DpOffset(0f.dp, 0f.dp)
        fun hit(previous: String?, x: Float) = nearestMarker(points, tap, previous) {
            androidx.compose.ui.unit.DpOffset((if (it == "start") x else 24f).dp, 24f.dp)
        }
        assertEquals("start", hit(null, 23.99f))
        assertEquals("stop", hit(null, 24f))
        assertEquals("end", hit("stop", 24f))
        assertEquals("start", hit("end", 24f))
        assertEquals("stop", hit("start", 24f))
        assertNull(nearestMarker(points, tap, null) { androidx.compose.ui.unit.DpOffset(0f.dp, 24.01f.dp) })
    }

    @Test fun backPreservesSmallCameraOrFitsMovedLargeViewport() {
        val small = HistoryView(24.0, 60.0, 16.0, 320, 200)
        val large = HistoryView(25.0, 61.0, 15.0, 360, 800)
        assertEquals(small, returnView(small, large, false, 320, 200))
        assertEquals(HistoryView(25.0, 61.0, 13.0, 320, 200), returnView(small, large, true, 320, 200))
        assertEquals(HistoryView(25.0, 61.0, 14.0, 180, 600), returnView(small, large, true, 180, 600))
    }

    private fun p(n: Int, segment: Long) = RoutePoint(segment, n * 1000L, 1000L + n * 1000,
        60.0, 24.0 + n * 0.001, 2f, true)

    @Test fun geometryStartsNewLineAfterPauseAndKeepsSinglePointBounds() {
        val points = listOf(p(0, 1), p(1, 1), p(2, 2), p(3, 2))
        assertEquals(2, MapGeometry.lines(points).features.size)
        assertEquals(0, MapGeometry.lines(points.take(1)).features.size)
        assertNull(MapGeometry.bounds(emptyList()))
        val box = MapGeometry.bounds(points.take(1))!!
        assertTrue(box.south < 60 && box.north > 60 && box.west < 24 && box.east > 24)
    }

    @Test fun followKeepsLastBearingAtRestAndRecenterRestoresCamera() {
        val camera = TripMapCamera(true)
        val moving = GpsFix(1000, 60.0, 24.0, 9f, 4f, null, bearing = 270f)
        assertEquals(270f, camera.heading(moving), 0f)
        assertEquals(270f, camera.heading(moving.copy(speedMps = 0f, bearing = 25f)), 0f)
        camera.gesture()
        assertFalse(camera.follow)
        camera.recenter()
        assertTrue(camera.follow)
    }
}
