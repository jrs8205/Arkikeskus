package org.jrs82.fsclock.mobile.gps

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import kotlin.math.roundToLong

/** Rivillä ovat osuus-/liikeliput, ajoajan muutos, seinäkellon poikkeama sekä sijainnin
 * muutokset mikroasteina ja nopeus cm/s. Seisonta reunalla tarvitsee kaksi lisälukua. */
internal fun JSONObject.putRoute(route: TripRoute) {
    if (route.points.isEmpty()) return
    var previous: RoutePoint? = null
    var lat = 0L
    var lon = 0L
    val points = JSONArray()
    val gaps = JSONArray()
    for (p in route.points) {
        val a = (p.lat * 1e6).roundToLong()
        val b = (p.lon * 1e6).roundToLong()
        val dt = p.runMs - (previous?.runMs ?: 0)
        val flags = (if (p.segment != previous?.segment) 1 else 0) + (if (p.moving) 2 else 0)
        val row = JSONArray().put(flags).put(dt).put(p.wallMs - (previous?.wallMs ?: 0) - dt)
            .put(a - lat).put(b - lon).put((p.speed * 100.0).roundToLong())
        if (p.leadMs != 0L || p.tailMs != 0L) row.put(p.leadMs).put(p.tailMs)
        if (p.afterGpsGap) gaps.put(points.length())
        points.put(row)
        previous = p
        lat = a
        lon = b
    }
    put("route", points)
    if (gaps.length() > 0) put("routeGaps", gaps)
    // Pysähdyksen paikka ja lopetusaika voivat poiketa ensimmäisestä pisteestä seinäkellon siirron takia.
    put("stops", JSONArray().also { stops ->
        for (s in route.stops) stops.put(JSONArray().put(s.kind.name).put(s.number).put(s.startMs)
            .put(s.endMs).put(s.durationMs).put((s.lat * 1e6).roundToLong()).put((s.lon * 1e6).roundToLong()))
    })
    if (route.places.isNotEmpty()) {
        val keys = route.placeKeys()
        val places = JSONArray()
        for (p in route.places) if (p.key in keys) {
            places.put(JSONObject().put("latE6", p.key.latE6).put("lonE6", p.key.lonE6)
                .put("displayName", p.displayName).put("source", p.source).put("fetchedAtMs", p.fetchedAtMs))
        }
        if (places.length() > 0) put("places", places)
    }
}

private fun JSONObject.withPlaces(route: TripRoute): TripRoute {
    val array = optJSONArray("places") ?: return route
    val remaining = route.placeKeys().toMutableSet()
    val places = buildList {
        for (i in 0 until array.length()) {
            if (remaining.isEmpty()) break
            val row = array.optJSONObject(i) ?: continue
            val lat = row.opt("latE6") as? Int ?: continue
            val lon = row.opt("lonE6") as? Int ?: continue
            val name = (row.opt("displayName") as? String)?.trim() ?: continue
            val parts = name.split(',', limit = 2)
            if (parts.size != 2 || parts.any { it.isBlank() } ||
                parts[0].trim().equals(parts[1].trim(), ignoreCase = true)) continue
            val source = row.opt("source") as? String ?: continue
            val time = row.opt("fetchedAtMs")
            if (time !is Long && time !is Int) continue
            val ms = (time as Number).toLong()
            if (ms < 0 || name.isEmpty() || name.length > 512 || name.any { it.isISOControl() } ||
                source !in setOf("addresses", "geographic-names", "android")) continue
            val key = PlaceKey(lat, lon)
            if (remaining.remove(key)) add(RoutePlace(key, name, source, ms))
        }
    }
    return route.copy(places = places)
}

internal fun JSONObject.readRoute(): TripRoute {
    val rows = optJSONArray("route") ?: return TripRoute()
    return try {
        var segment = 0L
        var runMs = 0L
        var wallMs = 0L
        var lat = 0L
        var lon = 0L
        val gapIndices = buildSet {
            val gaps = optJSONArray("routeGaps") ?: return@buildSet
            require(gaps.length() <= rows.length())
            for (i in 0 until gaps.length()) {
                val index = gaps.getInt(i)
                require(index in 0 until rows.length() && add(index))
            }
        }
        val points = buildList {
            for (i in 0 until rows.length()) {
                val row = rows.getJSONArray(i)
                require(row.length() == 6 || row.length() == 8)
                val flags = row.getInt(0)
                require(flags in 0..3 && (i != 0 || flags and 1 != 0))
                val afterGap = i in gapIndices
                require(!afterGap || flags and 1 != 0)
                if (flags and 1 != 0) segment++
                val dt = row.getLong(1)
                require(dt >= 0 || (i > 0 && flags and 1 != 0))
                runMs = Math.addExact(runMs, dt)
                require(runMs >= 0)
                wallMs = Math.addExact(wallMs, Math.addExact(dt, row.getLong(2)))
                lat = Math.addExact(lat, row.getLong(3))
                lon = Math.addExact(lon, row.getLong(4))
                require(lat in -90000000..90000000 && lon in -180000000..180000000)
                val speed = row.getLong(5)
                val lead = row.optLong(6)
                val tail = row.optLong(7)
                require(speed in 0..100000 && lead >= 0 && tail >= 0)
                add(RoutePoint(segment, runMs, wallMs, lat / 1e6, lon / 1e6, speed / 100f,
                    eligible = speed > 0, moving = flags and 2 != 0, compacted = true, leadMs = lead, tailMs = tail, afterGpsGap = afterGap))
            }
        }
        val savedStops = optJSONArray("stops") ?: return withPlaces(finishRoute(points))
        val stops = buildList {
            for (i in 0 until savedStops.length()) {
                val row = savedStops.getJSONArray(i)
                val kind = StopKind.valueOf(row.getString(0))
                val number = row.getInt(1)
                val duration = row.getLong(4)
                val latE6 = row.getLong(5)
                val lonE6 = row.getLong(6)
                require(duration >= 0 && number >= 0 && (number > 0) == (kind == StopKind.STOP))
                require(latE6 in -90000000..90000000 && lonE6 in -180000000..180000000)
                add(RouteStop(kind, number, row.getLong(2), row.getLong(3), duration, latE6 / 1e6, lonE6 / 1e6))
            }
        }
        withPlaces(TripRoute(points, stops))
    } catch (_: JSONException) { TripRoute() }
      catch (_: IllegalArgumentException) { TripRoute() }
      catch (_: ArithmeticException) { TripRoute() }
}
