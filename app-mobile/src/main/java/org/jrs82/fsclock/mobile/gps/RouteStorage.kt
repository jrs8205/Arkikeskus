package org.jrs82.fsclock.mobile.gps

import org.jrs82.fsclock.db.FsClockDb
import org.jrs82.fsclock.db.TripEntity
import org.jrs82.fsclock.db.TripPointEntity
import org.jrs82.fsclock.db.TripPlaceEntity
import org.jrs82.fsclock.db.TripRouteState
import org.jrs82.fsclock.db.TripStopEntity
import java.util.concurrent.Callable

internal class RouteStorage(private val database: () -> FsClockDb) {
    private val dao get() = database().tripRouteDao()
    private fun <T> transaction(block: () -> T): T = database().runInTransaction(Callable(block))
    private fun ensure(id: String) = dao.ensureState(TripRouteState().apply { tripId = id })

    fun append(id: String, batch: List<RoutePoint>) = transaction {
        ensure(id)
        dao.append(batch.map { it.entity(id) })
        dao.finishPending(id, true)
    }

    fun end(id: String, segment: Long, duration: Long) = dao.endSegment(id, segment, duration)

    private fun stops(id: String) = dao.stops(id).map {
        RouteStop(StopKind.valueOf(it.kind), it.number, it.startMs, it.endMs, it.durationMs, it.lat, it.lon)
    }

    fun read(id: String, includePlaces: Boolean = true): TripRoute = transaction {
        TripRoute(dao.points(id).map { it.point() }, stops(id),
            if (includePlaces) dao.places(id).map { it.place() } else emptyList())
    }

    fun hasPlace(request: PlaceRequest) = dao.hasPlace(request.trip.id, request.key.latE6, request.key.lonE6)

    // Sama tunniste voi jo kuulua jatketun matkan uudelle lopetukselle.
    fun savePlace(entry: TripEntity, place: RoutePlace): Boolean = transaction {
        if (!entry.sameFinish(dao.currentTrip(entry.id))) return@transaction false
        // Valmiista reitistä tarvitaan vain kaksi pistettä ja seisontarivit. Jatketun
        // matkan harventamaton loppu rajataan samoilla säännöillä kuin sivua avattaessa.
        val ends = dao.endpoints(entry.id).map { it.point() }
        val route = if (ends.all { it.compacted }) TripRoute(ends, stops(entry.id))
            else read(entry.id, includePlaces = false).atFinish(entry.totalMs)
        if (place.key !in route.placeKeys()) return@transaction false
        dao.addPlace(place.entity(entry.id)) != -1L
    }

    fun replace(id: String, route: TripRoute) = transaction {
        ensure(id)
        dao.clearPoints(id)
        dao.clearStops(id)
        dao.append(route.points.map { it.entity(id) })
        dao.addStops(route.stops.map { s -> TripStopEntity().apply {
            tripId = id
            kind = s.kind.name
            number = s.number
            startMs = s.startMs
            endMs = s.endMs
            durationMs = s.durationMs
            lat = s.lat
            lon = s.lon
        } })
        dao.finishPending(id, false)
        dao.deleted(id, false)
    }

    fun finish(id: String): TripRoute = transaction {
        val route = finishRoute(dao.points(id).map { it.point() })
        if (route.points.isNotEmpty()) replace(id, route)
        route
    }

    fun discard(id: String) = transaction {
        dao.clearPoints(id)
        dao.clearStops(id)
        dao.clearState(id)
    }

    fun recover(active: String?, queued: Set<String> = emptySet()) = transaction {
        for (id in dao.removed()) {
            if (id == active || id in queued || dao.hasTrip(id)) dao.deleted(id, false) else discard(id)
        }
        for (id in dao.pending()) {
            if (id == active) continue
            if (id in queued || dao.hasTrip(id)) finish(id) else discard(id)
        }
    }

    fun remove(entry: TripEntity): TripEntity? = transaction {
        database().tripDao().remove(entry)?.also {
            ensure(it.id)
            dao.deleted(it.id, true)
        }
    }

    fun undo(entry: TripEntity) = transaction {
        val inserted = database().tripDao().insertMissing(entry)
        if (inserted != -1L) dao.deleted(entry.id, false)
        inserted
    }

    fun restore(entry: TripEntity, json: org.json.JSONObject): Boolean = transaction {
        if (database().tripDao().insertMissing(entry) == -1L) return@transaction false
        val route = json.readRoute()
        replace(entry.id, route)
        dao.clearPlaces(entry.id)
        for (place in route.places) dao.addPlace(place.entity(entry.id))
        true
    }

    fun claimNotification(id: String): Boolean = transaction {
        ensure(id)
        dao.claimSavedNotification(id) == 1
    }
}

internal fun TripPlaceEntity.place() = RoutePlace(PlaceKey(latE6, lonE6), displayName, source, fetchedAtMs)

private fun RoutePlace.entity(id: String) = TripPlaceEntity().also {
    it.tripId = id
    it.latE6 = key.latE6
    it.lonE6 = key.lonE6
    it.displayName = displayName
    it.source = source
    it.fetchedAtMs = fetchedAtMs
}

private fun TripPointEntity.point() = RoutePoint(segment, runMs, wallMs, lat, lon, speed, eligible,
    moving = moving and TripPointEntity.MOVING != 0, compacted = compacted, leadMs = leadMs, tailMs = tailMs,
    afterGpsGap = moving and TripPointEntity.AFTER_GPS_GAP != 0)

private fun RoutePoint.entity(trip: String) = TripPointEntity().also {
    it.tripId = trip
    it.segment = segment
    it.runMs = runMs
    it.wallMs = wallMs
    it.lat = lat
    it.lon = lon
    it.speed = speed
    it.eligible = eligible
    it.moving = (if (moving) TripPointEntity.MOVING else 0) or (if (afterGpsGap) TripPointEntity.AFTER_GPS_GAP else 0)
    it.compacted = compacted
    it.leadMs = leadMs
    it.tailMs = tailMs
}
