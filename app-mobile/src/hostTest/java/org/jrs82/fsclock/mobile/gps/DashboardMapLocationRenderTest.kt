package org.jrs82.fsclock.mobile.gps

import android.content.Context
import android.os.Looper
import android.os.PowerManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.jrs82.fsclock.R
import org.jrs82.fsclock.mobile.map.*
import org.junit.Assert.*
import org.junit.Test
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import java.util.Locale

internal abstract class DashboardMapLocationFixture : TripHistoryRenderFixture() {
    protected val sample = MapLocation.Approximate(60.4, 24.3, 180f, 90_000L)

    protected class Source : ApproximateLocationSource {
        var starts = 0
        var stops = 0
        var deliver: ((MapLocation.Approximate?) -> Unit)? = null

        override fun subscribe(context: Context, onLocation: (MapLocation.Approximate?) -> Unit): () -> Unit {
            check(deliver == null)
            deliver = onLocation
            starts++
            return { deliver = null; stops++ }
        }
    }

    @Composable
    protected fun Dashboard(source: Source, reading: GpsReading = GpsReading(), now: Long = 100_000L,
                          visible: Boolean = true, modifier: Modifier = Modifier, onFrame: (MapFrame) -> Unit = {}) {
        CompositionLocalProvider(LocalApproximateLocationSource provides source, LocalTripMap provides { frame, size ->
            SideEffect { onFrame(frame) }
            Box(size)
            noMapScale
        }) {
            MaterialTheme {
                DashboardMapPanel(reading, now, TripSnapshot(), Locale.US, "10:00", false,
                    modifier.fillMaxSize(), emptyList(), visible)
            }
        }
    }
}

internal class DashboardMapLocationVisibilityRenderTest : DashboardMapLocationFixture() {
    @Test fun approximateSourceRunsOnlyWhileMapVisible() {
        Robolectric.buildActivity(ComponentActivity::class.java).setup().use { controller ->
            val activity = controller.get()
            val power = shadowOf(activity.getSystemService(PowerManager::class.java))
            power.turnScreenOn(true)
            val source = Source()
            var dashboard by mutableStateOf(true)
            var visible by mutableStateOf(true)
            var inWindow by mutableStateOf(true)
            activity.setContent {
                if (dashboard) Dashboard(source, visible = visible,
                    modifier = Modifier.offset(x = if (inWindow) 0.dp else 2000.dp))
                else CompositionLocalProvider(LocalApproximateLocationSource provides source,
                    LocalTripMap provides { _, size -> Box(size); noMapScale }) {
                    TripMap(MapFrame(emptyList()), "History", true, Modifier.fillMaxSize())
                }
            }
            fun counts(starts: Int, stops: Int) {
                awaitNode(activity.window.decorView, "subscriptions $starts/$stops") {
                    source.starts == starts && source.stops == stops
                }
            }
            counts(1, 0)
            dashboard = false
            counts(1, 1)
            dashboard = true
            counts(2, 1)
            visible = false
            counts(2, 2)
            visible = true
            counts(3, 2)
            inWindow = false
            counts(3, 3)
            inWindow = true
            counts(4, 3)
            power.turnScreenOn(false)
            counts(4, 4)
            power.turnScreenOn(true)
            counts(5, 4)
            controller.pause().stop()
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(5, source.stops)
            controller.restart().start().resume()
            counts(6, 5)
        }
    }
}

internal class DashboardMapLocationExtensionRenderTest : DashboardMapLocationFixture() {
    @Test fun liveExtensionFollowsPuckAndClearsOnPublishPauseGapAndApproximate() {
        Robolectric.buildActivity(ComponentActivity::class.java).setup().use { controller ->
            val activity = controller.get()
            shadowOf(activity.getSystemService(PowerManager::class.java)).turnScreenOn(true)
            val view = activity.window.decorView
            val source = Source()
            val first = RoutePoint(7, 5000, 0, 60.0, 24.0, 10f, true)
            val gps = GpsFix(100_000, 60.0, 24.001, 10f, 4f, null)
            var points by mutableStateOf(listOf(first))
            var now by mutableLongStateOf(103_000)
            var phase by mutableStateOf(TripPhase.RUNNING)
            var reading by mutableStateOf(GpsReading(gps))
            var anchor by mutableStateOf(RouteAnchor(7, 6000, gps.rtMs))
            var frame: MapFrame? = null
            activity.setContent {
                CompositionLocalProvider(LocalApproximateLocationSource provides source, LocalTripMap provides { value, size ->
                    SideEffect { frame = value }
                    Box(size)
                    noMapScale
                }) {
                    MaterialTheme {
                        DashboardMapPanel(reading, now, TripSnapshot(phase), Locale.UK, "10:00", false,
                            Modifier.fillMaxSize(), listOf(MapPath(points)), true, anchor)
                    }
                }
            }
            fun expect(label: String, extension: RouteExtension?, location: MapLocation,
                       visible: List<RoutePoint> = points) {
                awaitNode(view, label) { frame?.let { it.extension == extension && it.location == location &&
                    it.paths.single().points == visible } == true }
            }
            val puck = MapLocation.Gps(gps)
            expect("fresh", RouteExtension(first, gps), puck)
            phase = TripPhase.PAUSED
            expect("paused", null, puck)
            phase = TripPhase.RUNNING
            anchor = anchor.copy(segment = 8)
            val afterGap = gps.copy(rtMs = gps.rtMs + 1, lat = 60.01)
            reading = GpsReading(afterGap)
            expect("gap", null, MapLocation.Gps(afterGap))
            reading = GpsReading(gps)
            anchor = anchor.copy(segment = 7)
            expect("same segment", RouteExtension(first, gps), puck)
            source.deliver!!(sample)
            reading = GpsReading()
            expect("approximate", null, sample)
            reading = GpsReading(gps)
            expect("fresh again", RouteExtension(first, gps), puck)
            points = points + first.copy(lon = gps.lon, runMs = 6000)
            expect("published", null, puck)

            // Erä ehtii kahden mittauksen verran lukeman edelle. Odota nimenomaan uutta piirtoa.
            val before = listOf(first.copy(runMs = 0, lon = 23.998), first.copy(runMs = 1000, lon = 23.999)) + points
            val next = first.copy(runMs = 8000, lon = 24.003)
            val last = first.copy(runMs = 9000, lon = 24.004)
            val between = gps.copy(rtMs = gps.rtMs + 1000, lon = 24.002)
            anchor = RouteAnchor(7, last.runMs, gps.rtMs + 3000)
            points = before + next + last
            reading = GpsReading(between)
            awaitNode(view, "batch ahead") { frame?.location == MapLocation.Gps(between) }
            val ahead = checkNotNull(frame)
            assertEquals(before, ahead.paths.single().points)
            assertEquals(RouteExtension(before.last(), between), ahead.extension)
            assertEquals(before.take(2), ahead.drivingBase)
            phase = TripPhase.PAUSED
            expect("paused with batch ahead", null, MapLocation.Gps(between))
            phase = TripPhase.RUNNING
            now += 4000
            val caughtOne = gps.copy(rtMs = gps.rtMs + 2000, lon = next.lon)
            reading = GpsReading(caughtOne)
            expect("one ahead", null, MapLocation.Gps(caughtOne), before + next)
            assertSame(ahead.drivingBase, checkNotNull(frame).drivingBase)
            val caughtBoth = gps.copy(rtMs = anchor.rtMs, lon = last.lon)
            reading = GpsReading(caughtBoth)
            expect("caught up", null, MapLocation.Gps(caughtBoth))
            assertSame(ahead.drivingBase, checkNotNull(frame).drivingBase)
        }
    }

}

internal class DashboardMapLocationRenderTest : DashboardMapLocationFixture() {
    @Test fun approximateMarkerAndDescription() {
        for ((lang, phrase) in listOf("fi-rFI" to "sijainti likimääräinen", "sv-rFI" to "ungefärlig position",
            "en-rUS" to "approximate location")) {
            RuntimeEnvironment.setQualifiers("${lang}-w411dp-h891dp-port")
            Robolectric.buildActivity(ComponentActivity::class.java).setup().use { controller ->
                val activity = controller.get()
                shadowOf(activity.getSystemService(PowerManager::class.java)).turnScreenOn(true)
                val view = activity.window.decorView
                val source = Source()
                var frame: MapFrame? = null
                var now by mutableLongStateOf(100_000L)
                var reading by mutableStateOf(GpsReading())
                activity.setContent { Dashboard(source, reading, now) { frame = it } }
                awaitNode(view, "source") { source.deliver != null }
                source.deliver!!(sample)
                described(view, phrase)
                assertEquals(sample, frame?.location)
                click(described(view, activity.getString(R.string.gps_map_center)))
                awaitNode(view, "recenter") { frame?.let { it.recenter == 1 && it.location == sample } == true }
                text(view, TripFormat.EMPTY, merged = false)
                source.deliver!!(sample.copy(lat = 50.0, rtMs = sample.rtMs - 1))
                val gps = GpsFix(now, 60.0, 25.0, 10f, 4f, null)
                reading = GpsReading(gps)
                described(view, "36 km/h")
                assertEquals(MapLocation.Gps(gps), frame?.location)
                assertFalse(nodes(view).any { it.description().contains(phrase) })
                now += 8001
                described(view, phrase)
                assertEquals(sample, frame?.location)
                now = sample.rtMs + 120_001
                awaitNode(view, "expired") { frame?.location == null && !it.description().contains(phrase) }
                assertFalse(nodes(view).any { it.description().contains(phrase) })
            }
        }
    }
}

internal class DashboardMapLocationTripRenderTest : DashboardMapLocationFixture() {
    @Test fun approximateLocationNeverReachesTrip() {
        Robolectric.buildActivity(ComponentActivity::class.java).setup().use { controller ->
            val activity = controller.get()
            shadowOf(activity.getSystemService(PowerManager::class.java)).turnScreenOn(true)
            TripTracker.init(activity)
            assertTrue(TripTracker.start(activity))
            val state = TripTracker.state.value
            val reading = GpsSource.reading.value
            val source = Source()
            var frame: MapFrame? = null
            activity.setContent { Dashboard(source) { frame = it } }
            val view = activity.window.decorView
            awaitNode(view, "subscribed") { source.deliver != null }
            for (i in 0..2) {
                val point = sample.copy(lon = sample.lon + i * 0.01, rtMs = sample.rtMs + i * 1000)
                source.deliver!!(point)
                awaitNode(view, "point $i") { frame?.location == point }
            }
            assertEquals(state, TripTracker.state.value)
            assertEquals(reading, GpsSource.reading.value)
            assertTrue(runBlocking { TripTracker.routes.points.first() }.isEmpty())
            assertTrue(frame!!.paths.all { it.points.isEmpty() })
        }
    }
}

internal class DashboardMapLocationScaleBarRenderTest : DashboardMapLocationFixture() {
    @Test fun scaleBarClearsCardOnOpenAndRotation() {
        RuntimeEnvironment.setQualifiers("en-rGB-w800dp-h800dp-mdpi")
        for (font in listOf(1f, 1.5f)) for (openLandscape in listOf(false, true)) {
            RuntimeEnvironment.setFontScale(font)
            Robolectric.buildActivity(ComponentActivity::class.java).setup().use { controller ->
                val activity = controller.get()
                shadowOf(activity.getSystemService(PowerManager::class.java)).turnScreenOn(true)
                val source = Source()
                var landscape by mutableStateOf(openLandscape)
                val gps = GpsFix(100_000L, 60.0, 24.0, 12f, 4f, null, bearing = 90f)
                var reading by mutableStateOf(GpsReading())
                var rendererStarts = 0
                var frame: MapFrame? = null
                var mapSize = IntSize.Zero
                var scale by mutableDoubleStateOf(0.0)
                val readScale = { scale }
                activity.setContent {
                    CompositionLocalProvider(LocalApproximateLocationSource provides source, LocalTripMap provides { value, size ->
                        DisposableEffect(Unit) { rendererStarts++; onDispose {} }
                        SideEffect { frame = value }
                        Box(size.onSizeChanged { mapSize = it }.background(mapBackground))
                        readScale
                    }) {
                        Box(Modifier.fillMaxSize()) {
                            MaterialTheme {
                                val size = if (landscape) Modifier.size(750.dp, 180.dp) else Modifier.size(360.dp, 490.dp)
                                DashboardMapPanel(reading, 100_000L, late.snapshot(), Locale.UK, "15:45", landscape,
                                    size, emptyList(), true)
                            }
                        }
                    }
                }
                val view = activity.window.decorView
                awaitNode(view, "location subscription") { source.deliver != null }
                source.deliver!!(sample.copy(accuracyM = 50f))
                for ((turn, wide) in listOf(openLandscape, !openLandscape, openLandscape).withIndex()) {
                    landscape = wide
                    reading = if (turn == 1) GpsReading(gps) else GpsReading()
                    val expectedZoom = if (turn == 1) 16.0 else 15.0
                    val width = if (wide) 750 else 360
                    awaitNode(view, "map width $width and ornament margins") {
                        val inset = frame?.ornaments?.padding?.calculateTopPadding()
                        mapSize.width == width && frame?.followZoom == expectedZoom && inset != null &&
                            (if (wide) inset == 0.dp else inset > 0.dp)
                    }
                    val options = requireNotNull(frame).ornaments
                    assertFalse(options.isScaleBarEnabled)
                    assertEquals(Alignment.TopEnd, options.compassAlignment)
                    val top = options.padding.calculateTopPadding().value.toInt() + 8
                    // Mittaa oikea piirros vertaamalla täsmälleen samaa näkymää ilman palkkia ja sen kanssa.
                    scale = 0.0
                    described(view, activity.getString(R.string.gps_map_center))
                    val blank = activity.drawMapArea(mapSize.height)
                    scale = if (turn == 1) 0.49 else 0.98
                    described(view, activity.getString(R.string.gps_map_center))
                    val drawn = activity.drawMapArea(mapSize.height)
                    val bounds = android.graphics.Rect()
                    for (y in 0 until drawn.height) for (x in 0 until width) {
                        if (drawn.getPixel(x, y) != blank.getPixel(x, y)) bounds.union(x, y, x + 1, y + 1)
                    }
                    assertTrue(bounds.toString(), bounds.width() > 80 && bounds.left >= 8 && bounds.right <= width / 2)
                    assertTrue(bounds.toString(), bounds.top in top..top + 10)
                    val figures = listOf("15:45", "1.60 km", "02:00", activity.getString(R.string.gps_label_distance),
                        activity.getString(R.string.gps_label_total_time)).map { text(view, it).boundsInRoot }
                    if (wide) {
                        assertTrue(figures.all { it.left >= 8 + width / 2 && it.right < width - 48 })
                    } else {
                        assertTrue(figures.all { it.bottom < top })
                    }
                    val speedLabel = if (turn == 1) "43 km/h" else activity.getString(R.string.gps_history_unavailable)
                    val centerLabel = activity.getString(R.string.gps_map_center)
                    assertTrue(described(view, speedLabel).boundsInRoot.top > bounds.bottom)
                    assertTrue(described(view, centerLabel).boundsInRoot.top > bounds.bottom)
                    assertEquals(1, rendererStarts)
                    assertEquals(1, source.starts)
                    assertEquals(0, source.stops)
                }
            }
        }
    }
}
