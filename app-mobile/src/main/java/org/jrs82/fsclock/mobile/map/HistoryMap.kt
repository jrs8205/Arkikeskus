package org.jrs82.fsclock.mobile.map

import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.mapSaver
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.IntSize
import org.jrs82.fsclock.mobile.gps.HistoryMarker
import org.jrs82.fsclock.mobile.gps.MarkerKey
import org.jrs82.fsclock.mobile.gps.StopKind
import kotlin.math.*

/** Osuma-alue on sama 48 dp:n neliö kaikilla näyttötiheyksillä. Päällimmäinen piirretään viimeisenä. */
internal fun <T> nearestMarker(points: List<T>, tap: DpOffset, previous: T?, project: (T) -> DpOffset): T? {
    var best = Double.POSITIVE_INFINITY
    val hits = mutableListOf<T>()
    for (point in points.asReversed()) {
        val offset = project(point)
        val dx = (offset.x - tap.x).value.toDouble()
        val dy = (offset.y - tap.y).value.toDouble()
        if (abs(dx) > 24 || abs(dy) > 24) continue
        val distance = dx * dx + dy * dy
        if (distance < best) {
            hits.clear()
            best = distance
        }
        if (distance == best) hits.add(point)
    }
    if (hits.isEmpty()) return null
    return hits[(hits.indexOf(previous) + 1) % hits.size]
}

internal class HistoryMap(
    val markers: List<HistoryMarker>,
    val selected: MarkerKey?,
    val camera: HistoryCamera,
    val expanded: Boolean,
    val enlarge: () -> Unit,
    val choose: (MarkerKey?) -> Unit,
) {
    val selection = markers.find { it.key == selected }
    val stops = markers.filter { it.kind == StopKind.STOP }.groupBy { it.color }

    fun tap(offset: DpOffset, project: (HistoryMarker) -> DpOffset) {
        val order = markers.filter { it.kind == StopKind.BEFORE } +
            markers.filter { it.kind == StopKind.AFTER } + stops.values.flatten()
        val hit = nearestMarker(order, offset, selection, project)
        if (hit == null && !expanded) enlarge() else choose(hit?.key)
    }
}

internal data class HistoryView(val lon: Double, val lat: Double, val zoom: Double, val width: Int, val height: Int) {
    fun save() = doubleArrayOf(lon, lat, zoom, width.toDouble(), height.toDouble())
}

private fun DoubleArray.view() = HistoryView(this[0], this[1], this[2], this[3].toInt(), this[4].toInt())

/** Ensimmäinenkin ruutu piirretään reitin kohdalle. Mercatorin maailman leveys zoomilla 0 on 512 dp. */
internal fun fitHistory(paths: List<MapPath>, size: IntSize, density: Float): HistoryView {
    val bounds = requireNotNull(MapGeometry.bounds(paths.flatMap { it.points }))
    fun projected(lat: Double) = asinh(tan(Math.toRadians(lat.coerceIn(-85.05112878, 85.05112878))))
    val north = projected(bounds.north)
    val south = projected(bounds.south)
    val width = (size.width / density - 60).coerceAtLeast(1f)
    val height = (size.height / density - 60).coerceAtLeast(1f)
    val scale = minOf(width * 360.0 / (bounds.east - bounds.west), height * 2.0 * PI / (north - south))
    return HistoryView((bounds.west + bounds.east) / 2, Math.toDegrees(atan(sinh((north + south) / 2))),
        log2(scale / 512).coerceIn(0.0, 20.0), size.width, size.height)
}

internal fun returnView(small: HistoryView, large: HistoryView, moved: Boolean, width: Int, height: Int): HistoryView {
    if (!moved) return small.copy(width = width, height = height)
    val ratio = minOf(1.0, width.coerceAtLeast(1).toDouble() / large.width.coerceAtLeast(1),
        height.coerceAtLeast(1).toDouble() / large.height.coerceAtLeast(1))
    return large.copy(zoom = (large.zoom + log2(ratio)).coerceAtLeast(0.0), width = width, height = height)
}

/** Molemmat näkymät elävät sivun mukana, vaikka piirtäjä poistuisi vieritettäessä. */
internal class HistoryCamera {
    private var small: HistoryView? = null
    private var large: HistoryView? = null
    var moved = false
    var focus: HistoryMarker? by mutableStateOf(null)
        private set
    var request by mutableIntStateOf(0)
        private set

    fun center(marker: HistoryMarker) {
        focus = marker
        request++
    }

    fun takeFocus() = focus.also { focus = null }

    fun initial(expanded: Boolean, width: Int, height: Int): HistoryView? {
        val original = small ?: return large
        if (expanded) return large ?: returnView(original, original, true, width, height)
        return returnView(original, large ?: original, moved, width, height)
    }

    fun record(expanded: Boolean, view: HistoryView) {
        if (expanded) large = view else {
            small = view
            large = null
            moved = false
        }
    }

    companion object {
        val Saver = mapSaver(
            save = { state: HistoryCamera -> mapOf("small" to state.small?.save(),
                "large" to state.large?.save(), "moved" to state.moved) },
            restore = { data -> HistoryCamera().apply {
                small = (data["small"] as? DoubleArray)?.view()
                large = (data["large"] as? DoubleArray)?.view()
                moved = data["moved"] == true
            } }
        )
    }
}
