package org.jrs82.fsclock.mobile.gps

import kotlin.math.PI
import kotlin.math.cos

internal data class RoutePoint(
    val segment: Long, val runMs: Long, val wallMs: Long, val lat: Double, val lon: Double,
    val speed: Float, val eligible: Boolean, val moving: Boolean = false,
    val compacted: Boolean = false, val leadMs: Long = 0, val tailMs: Long = 0,
    val afterGpsGap: Boolean = false,
)

internal fun TripCalculator.AcceptedFix.routePoint(segment: Long, fix: GpsFix) =
    RoutePoint(segment, runMs, fix.wallMs ?: System.currentTimeMillis(), fix.lat, fix.lon,
        checkNotNull(fix.speedMps), movingCandidate, moving = boundary == TripCalculator.FixBoundary.MOVING_GAP,
        leadMs = leadMs, afterGpsGap = boundary == TripCalculator.FixBoundary.MOVING_GAP ||
            boundary == TripCalculator.FixBoundary.STOPPED_GAP)

internal enum class StopKind { BEFORE, STOP, AFTER }
internal data class RouteStop(val kind: StopKind, val number: Int, val startMs: Long, val endMs: Long,
    val durationMs: Long, val lat: Double, val lon: Double)
internal data class TripRoute(val points: List<RoutePoint> = emptyList(), val stops: List<RouteStop> = emptyList(),
                              val places: List<RoutePlace> = emptyList())

/** Lopetettua matkaa voi jatkaa samalla tunnisteella. Historiassa luetaan juuri avatun
 * lopetuksen pisteet myös silloin, kun jatketun matkan uutta osuutta jo kirjoitetaan. */
internal fun TripRoute.atFinish(totalMs: Long): TripRoute {
    if (points.all { it.compacted }) return this
    return finishRoute(points.filter { it.compacted || it.runMs <= totalMs }).copy(places = places)
}

/** Samat lopulliset välin nopeudet kuin matkalaskurissa. Vahvistamattomat viimeiset mittaukset
 * ratkaistaan myös silloin, kun prosessi päättyi ennen taukoa. */
private fun settle(points: List<RoutePoint>): List<RoutePoint> {
    val speeds = FloatArray(points.size)
    var index = 0
    val integrator = SpeedIntegrator()
    integrator.onSettled = { _, speed -> speeds[index++] = speed }
    for (p in points) integrator.add(p.runMs, p.speed, p.eligible)
    integrator.finish()
    return points.mapIndexed { i, p ->
        val moving = if (i == 0) p.afterGpsGap && p.moving else
            SpeedIntegrator.intervalMeters(speeds[i - 1], speeds[i], p.runMs - points[i - 1].runMs) > 0
        p.copy(moving = moving, compacted = true)
    }
}

internal fun finishRoute(raw: List<RoutePoint>): TripRoute {
    if (raw.isEmpty()) return TripRoute()
    val segments = raw.groupBy { it.segment }.values.map { points ->
        if (points.first().compacted) points else thinSegment(settle(points))
    }
    var movementLeft = segments.sumOf { segment -> segment.count { it.moving } }
    var hasMoved = false
    val stops = mutableListOf<RouteStop>()
    var number = 0
    var start: RoutePoint? = null
    var gapLocation: RoutePoint? = null
    var endTime = 0L
    var duration = 0L
    fun saveStop() {
        val from = start ?: return
        val where = gapLocation ?: from
        val kind = when {
            !hasMoved -> StopKind.BEFORE
            movementLeft == 0 -> StopKind.AFTER
            else -> StopKind.STOP
        }
        stops += RouteStop(kind, if (kind == StopKind.STOP) ++number else 0, from.wallMs, endTime, duration, where.lat, where.lon)
        start = null
        gapLocation = null
        duration = 0
    }
    fun stand(from: RoutePoint, until: Long, ms: Long) {
        if (ms <= 0) return
        if (start == null) start = from
        endTime = until
        duration += ms
    }
    fun move() {
        saveStop()
        movementLeft--
        hasMoved = true
    }

    var previous: RoutePoint? = null
    for (segment in segments) {
        val first = segment.first()
        if (!first.afterGpsGap) saveStop() // Käyttäjän tauko ja auton odotus päättävät pysähdyksen.
        if (first.afterGpsGap && first.moving) {
            move()
        } else if (first.leadMs > 0) {
            val from = if (first.afterGpsGap) previous else null
            if (gapLocation == null) gapLocation = from
            stand(from ?: first.copy(wallMs = first.wallMs - first.leadMs), first.wallMs, first.leadMs)
        }
        for (i in 1 until segment.size) {
            val a = segment[i - 1]
            val b = segment[i]
            if (b.moving) move() else stand(a, b.wallMs, b.runMs - a.runMs)
        }
        val last = segment.last()
        stand(last, last.wallMs + last.tailMs, last.tailMs)
        previous = last
    }
    saveStop()
    return TripRoute(segments.flatten(), stops)
}

/** Iteratiivinen Douglas–Peucker. Suunnan lisäksi liikkeen vaihtuminen lukitsee pysähdyksen rajan.
 * Harvennetulle välille jää alkuperäinen liikepäätös, joten lopetettua matkaa voi jatkaa. */
private fun thinSegment(points: List<RoutePoint>): List<RoutePoint> {
    if (points.size <= 2) return points
    val keep = BooleanArray(points.size)
    keep[0] = true
    keep[keep.lastIndex] = true
    for (i in 1 until points.lastIndex) keep[i] = points[i].moving != points[i + 1].moving
    val anchors = points.indices.filter { keep[it] }
    val work = ArrayDeque<Pair<Int, Int>>()
    anchors.zipWithNext().forEach(work::addLast)
    while (work.isNotEmpty()) {
        val (left, right) = work.removeLast()
        val a = points[left]
        val b = points[right]
        val scale = cos((a.lat + b.lat) * PI / 360)
        fun east(lon: Double) = ((lon - a.lon + 540) % 360 - 180) * 111195 * scale
        val dx = east(b.lon)
        val dy = (b.lat - a.lat) * 111195
        val squared = dx * dx + dy * dy
        var farthest = -1
        var maxSquared = 25.0
        for (i in left + 1 until right) {
            val x = east(points[i].lon)
            val y = (points[i].lat - a.lat) * 111195
            val u = if (squared == 0.0) 0.0 else ((x * dx + y * dy) / squared).coerceIn(0.0, 1.0)
            val ex = x - u * dx
            val ey = y - u * dy
            val distance = ex * ex + ey * ey
            if (distance > maxSquared) { maxSquared = distance; farthest = i }
        }
        if (farthest >= 0) {
            keep[farthest] = true
            work.addLast(left to farthest)
            work.addLast(farthest to right)
        }
    }
    return points.filterIndexed { i, _ -> keep[i] }
}
