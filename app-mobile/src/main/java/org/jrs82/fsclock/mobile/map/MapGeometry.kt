package org.jrs82.fsclock.mobile.map

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.jrs82.fsclock.mobile.gps.GpsFix
import org.jrs82.fsclock.mobile.gps.GpsReadout
import org.jrs82.fsclock.mobile.gps.HistoryMarker
import org.jrs82.fsclock.mobile.gps.RouteAnchor
import org.jrs82.fsclock.mobile.gps.RoutePoint
import org.jrs82.fsclock.mobile.gps.TripCalculator
import org.jrs82.fsclock.mobile.gps.TripPhase
import org.maplibre.spatialk.geojson.*

internal data class RouteExtension(val from: RoutePoint, val to: GpsFix)
internal data class DrivingRoute(val points: List<RoutePoint>, val extension: RouteExtension?)

internal fun drivingRoute(points: List<RoutePoint>, phase: TripPhase, anchor: RouteAnchor?,
                          location: MapLocation?, nowRtMs: Long): DrivingRoute {
    if (phase != TripPhase.RUNNING || anchor == null || location !is MapLocation.Gps ||
        !GpsReadout.isFresh(location.fix, nowRtMs)) {
        return DrivingRoute(points, null)
    }
    val fix = location.fix
    val visible = routeThrough(points, anchor, fix.rtMs)
    val last = visible.lastOrNull()
    // Jatke kuuluu vain nykyiseen jaksoon. Mittaukselta voi puuttua nopeus.
    val extension = if (last != null && last.segment == anchor.segment && last.runMs <= anchor.runMs &&
        fix.rtMs - anchor.rtMs <= TripCalculator.CONTINUOUS_MAX_MS &&
        (last.lat != fix.lat || last.lon != fix.lon)) RouteExtension(last, fix) else null
    return DrivingRoute(visible, extension)
}

/** Saman jakson sisällä ajoaika etenee samaa tahtia kuin mittauskello. Rajaa lopusta kopioimatta reittiä. */
internal fun routeThrough(points: List<RoutePoint>, anchor: RouteAnchor?, rtMs: Long): List<RoutePoint> {
    if (anchor == null) return points
    val limit = anchor.runMs + (rtMs - anchor.rtMs)
    var end = points.size
    while (end > 0) {
        val last = points[end - 1]
        if (last.segment != anchor.segment || last.runMs <= limit) break
        end--
    }
    return if (end == points.size) points else points.subList(0, end)
}

internal object MapGeometry {
    fun bounds(points: List<RoutePoint>): BoundingBox? {
        if (points.isEmpty()) return null
        var west = points.minOf { it.lon }
        var east = points.maxOf { it.lon }
        var south = points.minOf { it.lat }
        var north = points.maxOf { it.lat }
        if (east - west < 0.002) { west -= 0.002; east += 0.002 }
        if (north - south < 0.002) { south -= 0.002; north += 0.002 }
        return BoundingBox(west.coerceAtLeast(-180.0), south.coerceAtLeast(-90.0),
            east.coerceAtMost(180.0), north.coerceAtMost(90.0))
    }

    fun lines(points: List<RoutePoint>): FeatureCollection<LineString, JsonObject> = FeatureCollection(
        points.groupBy { it.segment }.values.filter { it.size >= 2 }.map { segment ->
            Feature(LineString(segment.map { Position(it.lon, it.lat) }), buildJsonObject {})
        }
    )

    fun extension(line: RouteExtension?): FeatureCollection<LineString, JsonObject> = FeatureCollection(
        if (line == null) emptyList() else listOf(Feature(LineString(listOf(
            Position(line.from.lon, line.from.lat), Position(line.to.lon, line.to.lat)
        )), buildJsonObject {}))
    )

    /** Yhteinen piste liittää lähteet. Jakson vaihtuessa lines jättää katkon myös tässä. */
    fun tail(points: List<RoutePoint>, baseSize: Int, line: RouteExtension?): FeatureCollection<LineString, JsonObject> {
        if (baseSize >= points.size) return extension(line)
        val recent = points.subList((baseSize - 1).coerceAtLeast(0), points.size)
        return FeatureCollection(lines(recent).features + extension(line).features)
    }

    fun markers(points: List<RoutePoint>): FeatureCollection<Point, JsonObject> = FeatureCollection(
        points.map { Feature(Point(Position(it.lon, it.lat)), buildJsonObject {}) }
    )

    fun stops(stops: List<HistoryMarker>): FeatureCollection<Point, JsonObject> = FeatureCollection(
        stops.map {
            Feature(Point(Position(it.lon, it.lat)), buildJsonObject { put("n", it.number.toString()) })
        }
    )
}

/** Vain ele katkaisee seurannan. Seistessä viimeinen kelvollinen ajosuunta säilyy. */
internal class TripMapCamera(driving: Boolean) {
    var follow by mutableStateOf(driving)
        private set
    private var lastBearing = 0f

    fun heading(fix: GpsFix): Float {
        if ((fix.speedMps ?: 0f) >= 2f / 3.6f) fix.bearing?.takeIf { it.isFinite() }?.let { lastBearing = it }
        return lastBearing
    }

    fun gesture() { follow = false }
    fun recenter() { follow = true }
}
