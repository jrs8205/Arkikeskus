package org.jrs82.fsclock.mobile.gps

import androidx.compose.ui.graphics.Color
import org.jrs82.fsclock.db.TripEntity
import org.jrs82.fsclock.mobile.map.routeBlue
import kotlin.math.roundToInt

internal data class PlaceKey(val latE6: Int, val lonE6: Int) {
    val lat get() = latE6 / 1e6
    val lon get() = lonE6 / 1e6

    companion object {
        fun of(lat: Double, lon: Double) = PlaceKey((lat * 1e6).roundToInt(), (lon * 1e6).roundToInt())
    }
}

internal data class RoutePlace(val key: PlaceKey, val displayName: String, val source: String, val fetchedAtMs: Long)

internal data class MarkerKey(val tripId: String, val kind: StopKind, val index: Int) : java.io.Serializable

internal data class HistoryMarker(
    val trip: TripEntity,
    val key: MarkerKey,
    val number: Int,
    val interval: HistoryInterval,
    val durationMs: Long,
    val lat: Double,
    val lon: Double,
    val place: String?,
    val color: Color,
) {
    val kind get() = key.kind
    val placeKey get() = PlaceKey.of(lat, lon)
}

private const val MIN_STOP_MS = 60_000L

/** Reitin tallennusjärjestys säilyy, vaikka seinäkello olisi siirtynyt matkalla. */
internal fun historyMarkers(trip: TripEntity, route: TripRoute, color: Color = routeBlue): List<HistoryMarker> {
    if (route.points.isEmpty()) return emptyList()
    val names = route.places.associate { it.key to it.displayName }
    fun name(lat: Double, lon: Double) = names[PlaceKey.of(lat, lon)]
    fun endpoint(kind: StopKind, point: RoutePoint): HistoryMarker {
        val duration = route.stops.sumOf { if (it.kind == kind && it.durationMs >= MIN_STOP_MS) it.durationMs else 0L }
        return HistoryMarker(trip, MarkerKey(trip.id, kind, 0), 0, trip.historyInterval(), duration,
            point.lat, point.lon, name(point.lat, point.lon), color)
    }
    return buildList {
        add(endpoint(StopKind.BEFORE, route.points.first()))
        for ((index, stop) in route.stops.withIndex()) {
            if (stop.kind != StopKind.STOP || stop.durationMs < MIN_STOP_MS) continue
            add(HistoryMarker(trip, MarkerKey(trip.id, stop.kind, index), size,
                HistoryInterval(stop.startMs, stop.endMs, false), stop.durationMs,
                stop.lat, stop.lon, name(stop.lat, stop.lon), color))
        }
        add(endpoint(StopKind.AFTER, route.points.last()))
    }
}

internal fun TripRoute.placeKeys(): Set<PlaceKey> = buildSet {
    if (points.isEmpty()) return@buildSet
    add(PlaceKey.of(points.first().lat, points.first().lon))
    add(PlaceKey.of(points.last().lat, points.last().lon))
    for (stop in stops) if (stop.kind == StopKind.STOP && stop.durationMs >= MIN_STOP_MS) {
        add(PlaceKey.of(stop.lat, stop.lon))
    }
}
