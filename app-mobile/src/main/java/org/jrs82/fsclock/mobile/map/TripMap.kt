package org.jrs82.fsclock.mobile.map

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.PowerManager
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import org.jrs82.fsclock.R
import org.jrs82.fsclock.mobile.gps.*
import org.maplibre.compose.camera.*
import org.maplibre.compose.expressions.dsl.*
import org.maplibre.compose.expressions.value.LineCap
import org.maplibre.compose.expressions.value.LineJoin
import org.maplibre.compose.layers.*
import org.maplibre.compose.location.LocationPuck
import org.maplibre.compose.location.LocationPuckColors
import org.maplibre.compose.location.asMapLibreLocation
import org.maplibre.compose.map.*
import org.maplibre.compose.sources.GeoJsonData
import org.maplibre.compose.sources.rememberGeoJsonSource
import org.maplibre.compose.style.BaseStyle
import org.maplibre.compose.util.ClickResult
import org.maplibre.spatialk.geojson.Position
import kotlin.time.Duration.Companion.milliseconds

internal val routeBlue = Color(0xFF1A73E8)
internal data class MapPath(val points: List<RoutePoint>, val color: Color = routeBlue)
internal data class MapFrame(val paths: List<MapPath>, val history: HistoryMap? = null,
    val size: IntSize = IntSize.Zero, val driving: Boolean = false,
    val location: MapLocation? = null, val recenter: Int = 0, val endpoints: Boolean = true,
    val ornaments: OrnamentOptions = tripMapOrnaments(), val followZoom: Double = 16.0,
    val extension: RouteExtension? = null, val drivingBase: List<RoutePoint> = emptyList())

internal data class DrivingMapInput(val reading: GpsReading, val nowRtMs: Long,
    val phase: TripPhase, val anchor: RouteAnchor?)

/** Piirtäjä antaa palkin lukea kameran mittakaavan vasta piirrossa. */
internal val LocalTripMap = staticCompositionLocalOf<@Composable (MapFrame, Modifier) -> (() -> Double)> { { frame, modifier ->
    renderTripMap(frame, modifier)
} }

@Composable
internal fun TripMap(frame: MapFrame, description: String, visible: Boolean, modifier: Modifier,
                     driving: DrivingMapInput? = null, bottomOverlayTopInset: Dp = 0.dp,
                     bottomCard: (@Composable () -> Unit)? = null,
                     onTouch: ((Boolean) -> Unit)? = null) {
    val currentTouch by rememberUpdatedState(onTouch)
    val touch = if (onTouch == null) Modifier else Modifier.pointerInput(Unit) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            currentTouch?.invoke(true)
            try {
                do {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                } while (event.changes.any { it.pressed })
            } finally { currentTouch?.invoke(false) }
        }
    }
    var inViewport by remember { mutableStateOf(false) }
    BoxWithConstraints(modifier.then(touch).clipToBounds()
        .onGloballyPositioned { inViewport = !it.boundsInWindow().isEmpty }) {
        val visibility = if (visible && inViewport) rememberVisibleMap(driving != null) else VisibleMap()
        val showMap = visibility.shown
        val location = if (showMap && driving != null) {
            selectMapLocation(driving.reading, visibility.approximate, driving.nowRtMs)
        } else null
        val approximate = location as? MapLocation.Approximate
        val label = if (approximate == null) description else stringResource(R.string.gps_map_approximate, description)
        val narrow = maxWidth < 400.dp
        val shortSideDp = minOf(maxWidth, maxHeight).value.toDouble()
        val history = frame.history
        val size = IntSize(constraints.maxWidth, constraints.maxHeight)
        val enlarge = if (history?.expanded == false) stringResource(R.string.gps_route_expand) else null
        val expanded = if (history?.expanded == true) stringResource(R.string.gps_route_expanded) else null
        Box(Modifier.fillMaxSize().clearAndSetSemantics {
            contentDescription = if (expanded == null) label else "$expanded, $label"
            if (enlarge != null && history != null) onClick(enlarge) { history.enlarge(); true }
        }) {
            if (showMap) {
                val displayed = if (driving == null) frame.copy(size = size)
                else {
                    val points = frame.paths.singleOrNull()?.points.orEmpty()
                    // Uusi erä lukitsee alkuosan vanhimman vielä tuoreen mittauksen kohdalle.
                    // Saman erän aikana vain lyhyt loppuosa voi muuttua sijaintipisteen mukana.
                    val base = remember(points) {
                        routeThrough(points, driving.anchor, driving.nowRtMs - GpsReadout.FRESH_MS)
                    }
                    val route = drivingRoute(points, driving.phase, driving.anchor, location, driving.nowRtMs)
                    frame.copy(driving = true, location = location, drivingBase = base, extension = route.extension,
                        paths = if (route.points === points) frame.paths else listOf(MapPath(route.points)),
                        followZoom = approximate?.zoomToFit(shortSideDp) ?: 16.0)
                }
                val readScale = LocalTripMap.current(displayed, Modifier.fillMaxSize())
                if (rememberShowScaleBar()) {
                    TripScaleBar(readScale, displayed.ornaments.padding.calculateTopPadding(), Modifier.matchParentSize())
                }
            }
        }
        // Mittaa lähdemerkintä ensin. Kortti saa painikkeen ja merkinnän jälkeen jäävän tilan.
        Column(Modifier.align(Alignment.BottomEnd).padding(top = bottomOverlayTopInset),
            horizontalAlignment = Alignment.End) {
            Box(Modifier.clearAndSetSemantics {}) { MapCredit(narrow, Modifier.padding(4.dp)) }
            bottomCard?.invoke()
        }
    }
}

private data class VisibleMap(val shown: Boolean = false, val approximate: MapLocation.Approximate? = null)

@Composable
private fun rememberVisibleMap(driving: Boolean): VisibleMap {
    val source = LocalApproximateLocationSource.current
    val context = LocalContext.current
    var map by remember(source, context, driving) { mutableStateOf(VisibleMap()) }
    LifecycleStartEffect(source, context, driving) {
        val power = context.getSystemService(PowerManager::class.java)
        var stop: (() -> Unit)? = null
        fun show(shown: Boolean) {
            if (map.shown == shown) return
            map = VisibleMap(shown)
            if (shown && driving) {
                stop = source.subscribe(context) { point ->
                    // Välimuistivastaus voi saapua ensimmäisen jatkuvan päivityksen jälkeen.
                    if (point == null || point.rtMs > (map.approximate?.rtMs ?: -1L)) {
                        map = map.copy(approximate = point)
                    }
                }
            } else {
                stop?.invoke()
                stop = null
            }
        }
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, intent: Intent) {
                show(intent.action == Intent.ACTION_SCREEN_ON && power.isInteractive)
            }
        }
        ContextCompat.registerReceiver(context, receiver, IntentFilter(Intent.ACTION_SCREEN_ON).apply {
            addAction(Intent.ACTION_SCREEN_OFF)
        }, ContextCompat.RECEIVER_NOT_EXPORTED)
        show(power.isInteractive)
        onStopOrDispose {
            show(false)
            context.unregisterReceiver(receiver)
        }
    }
    return map
}

@Composable
private fun historyCamera(history: HistoryMap, frame: MapFrame): CameraState {
    val state = history.camera
    val expanded = history.expanded
    val size = frame.size
    val density = LocalDensity.current.density
    val camera = remember(state, expanded) {
        val initial = state.initial(expanded, size.width, size.height)
            ?: fitHistory(frame.paths, size, density)
        CameraState(CameraPosition(target = Position(initial.lon, initial.lat), zoom = initial.zoom))
    }
    LaunchedEffect(camera, size) {
        snapshotFlow { camera.position to (camera.isCameraMoving && camera.moveReason == CameraMoveReason.GESTURE) }
            .collect { (position, gesture) ->
                if (expanded && gesture) state.moved = true
                state.record(expanded, HistoryView(position.target.longitude, position.target.latitude,
                    position.zoom, size.width, size.height))
            }
    }
    LaunchedEffect(camera, state.request) {
        state.takeFocus()?.let { focus ->
            camera.animateTo(CameraPosition(target = Position(focus.lon, focus.lat), zoom = 16.0), 450.milliseconds)
        }
    }
    return camera
}

@Composable
private fun renderTripMap(frame: MapFrame, modifier: Modifier): () -> Double {
    val history by rememberUpdatedState(frame.history)
    val camera = if (frame.history != null) historyCamera(frame.history, frame)
        else rememberCameraState(CameraPosition(target = Position(24.94, 60.17), zoom = 10.0))
    val mode = remember { TripMapCamera(frame.driving) }
    val gate = rememberMapLifecycleGate()
    val approximate = frame.location is MapLocation.Approximate
    val fix = (frame.location as? MapLocation.Gps)?.fix
    val location = remember(frame.location) {
        when (val point = frame.location) {
            is MapLocation.Gps -> android.location.Location("gps").apply {
                val gps = point.fix
                latitude = gps.lat
                longitude = gps.lon
                elapsedRealtimeNanos = gps.rtMs * 1_000_000
                gps.speedMps?.let { speed = it }
                gps.accuracyM?.let { accuracy = it }
                bearing = mode.heading(gps)
            }
            is MapLocation.Approximate -> android.location.Location("fused").apply {
                latitude = point.lat
                longitude = point.lon
                elapsedRealtimeNanos = point.rtMs * 1_000_000
                accuracy = point.accuracyM
            }
            null -> null
        }?.asMapLibreLocation()
    }
    LaunchedEffect(camera) {
        snapshotFlow { camera.isCameraMoving to camera.moveReason }.collect { (moving, reason) ->
            if (moving && reason == CameraMoveReason.GESTURE) mode.gesture()
        }
    }
    LaunchedEffect(frame.recenter) { if (frame.driving && frame.recenter > 0) mode.recenter() }
    LaunchedEffect(mode.follow, location, frame.recenter, frame.followZoom) {
        if (frame.driving && mode.follow && location != null) {
            camera.animateTo(CameraPosition(target = location.position.value, zoom = frame.followZoom,
                bearing = fix?.let { mode.heading(it).toDouble() } ?: 0.0), 1000.milliseconds)
        }
    }
    CompositionLocalProvider(LocalLifecycleOwner provides gate) {
        MaplibreMap(modifier = modifier, baseStyle = BaseStyle.Uri("https://tiles.openfreemap.org/styles/liberty"),
            onMapClick = { _, offset ->
                val current = history
                val projection = camera.projection
                if (current == null || projection == null) ClickResult.Pass else {
                    current.tap(offset) { projection.screenLocationFromPosition(Position(it.lon, it.lat)) }
                    ClickResult.Consume
                }
            },
            cameraState = camera, options = MapOptions(
                renderOptions = if (frame.driving) RenderOptions.Standard else RenderOptions(renderMode = RenderOptions.RenderMode.TextureView),
                gestureOptions = GestureOptions(isRotateEnabled = false, isTiltEnabled = false),
                ornamentOptions = frame.ornaments)) {
            if (frame.driving) {
                val points = frame.paths.singleOrNull()?.points.orEmpty()
                val line = rememberGeoJsonSource(remember(frame.drivingBase) {
                    GeoJsonData.Features(MapGeometry.lines(frame.drivingBase))
                })
                val tail = rememberGeoJsonSource(remember(points, frame.drivingBase, frame.extension) {
                    GeoJsonData.Features(MapGeometry.tail(points, frame.drivingBase.size, frame.extension))
                })
                drivingLayers.forEach { layer ->
                    LineLayer(id = layer.id, source = if (layer.tail) tail else line,
                        color = const(if (layer.edge) Color.White else routeBlue),
                        width = const(if (layer.edge) 9.dp else 5.dp),
                        cap = const(LineCap.Round), join = const(LineJoin.Round))
                }
            } else frame.paths.forEachIndexed { i, path ->
                val data = remember(path.points) { GeoJsonData.Features(MapGeometry.lines(path.points)) }
                val line = rememberGeoJsonSource(data)
                LineLayer(id = "trip-edge-$i", source = line, color = const(Color.White), width = const(9.dp),
                    cap = const(LineCap.Round), join = const(LineJoin.Round))
                LineLayer(id = "trip-line-$i", source = line, color = const(path.color), width = const(5.dp),
                    cap = const(LineCap.Round), join = const(LineJoin.Round))
            }
            if (frame.history != null) {
                val selected = rememberGeoJsonSource(remember(frame.history.selection) {
                    GeoJsonData.Features(MapGeometry.stops(listOfNotNull(frame.history.selection)))
                })
                CircleLayer(id = "trip-focus", source = selected, radius = const(19.dp), color = const(Color(0xFF172C49)))
            }
            if (frame.endpoints) {
                val start = remember(frame.paths) { MapGeometry.markers(frame.paths.mapNotNull { it.points.firstOrNull() }) }
                val end = remember(frame.paths) { MapGeometry.markers(frame.paths.mapNotNull { it.points.lastOrNull() }) }
                CircleLayer(id = "trip-start", source = rememberGeoJsonSource(GeoJsonData.Features(start)),
                    color = const(Color(0xFF188038)), radius = const(8.dp), strokeColor = const(Color.White), strokeWidth = const(2.dp))
                CircleLayer(id = "trip-end", source = rememberGeoJsonSource(GeoJsonData.Features(end)),
                    color = const(Color.White), radius = const(7.dp), strokeColor = const(Color(0xFFB3261E)), strokeWidth = const(3.dp))
            }
            frame.history?.stops?.forEach { (color, markers) ->
                val stops = rememberGeoJsonSource(remember(markers) { GeoJsonData.Features(MapGeometry.stops(markers)) })
                CircleLayer(id = "trip-stops-${color.value}", source = stops, radius = const(14.dp), color = const(color),
                    strokeWidth = const(2.dp), strokeColor = const(Color.White))
                SymbolLayer(id = "trip-numbers-${color.value}", source = stops, textField = format(span(Feature["n"].asString())),
                    textFont = const(listOf("Noto Sans Bold")), textSize = const(14.sp), textColor = const(Color.White),
                    textAllowOverlap = const(true), textIgnorePlacement = const(true))
            }
            if (frame.driving) {
                val colors = remember(approximate) {
                    val gps = LocationPuckColors()
                    if (approximate) LocationPuckColors(
                        dotFillColorCurrentLocation = gps.dotFillColorCurrentLocation.copy(alpha = 0.55f),
                        dotStrokeColor = gps.dotStrokeColor.copy(alpha = 0.7f),
                        accuracyStrokeColor = gps.accuracyStrokeColor.copy(alpha = 0.5f),
                        accuracyFillColor = gps.accuracyFillColor.copy(alpha = 0.16f),
                    ) else gps
                }
                LocationPuck(idPrefix = "trip-location", location = location, cameraState = camera,
                    colors = colors, showBearing = !approximate,
                    accuracyThreshold = if (approximate) 0f else 50f,
                    oldLocationThreshold = if (approximate) kotlin.time.Duration.INFINITE else 30_000.milliseconds)
            }
        }
        DestroyMapOnDispose(gate)
    }
    return { camera.metersPerDpAtTarget }
}

internal data class DrivingLayer(val id: String, val tail: Boolean, val edge: Boolean)

// Kummankaan viivan pyöreä valkoinen pää ei saa peittää sinistä liitosta.
internal val drivingLayers = listOf(
    DrivingLayer("trip-edge-0", tail = false, edge = true),
    DrivingLayer("trip-tail-edge", tail = true, edge = true),
    DrivingLayer("trip-line-0", tail = false, edge = false),
    DrivingLayer("trip-tail", tail = true, edge = false),
)
