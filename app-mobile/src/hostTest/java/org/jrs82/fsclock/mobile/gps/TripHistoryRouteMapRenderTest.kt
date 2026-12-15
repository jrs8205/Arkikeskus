package org.jrs82.fsclock.mobile.gps

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Bundle
import android.os.Looper
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.CompletableDeferred
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.toArgb
import kotlinx.coroutines.flow.flowOf
import org.jrs82.fsclock.R
import org.jrs82.fsclock.mobile.map.*
import org.junit.Assert.*
import org.junit.Test
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import java.time.Duration
import java.util.Locale
import kotlin.math.roundToInt

abstract class TripHistoryMapFixture : TripHistoryRenderFixture() {
    private val point = RoutePoint(1, 0, late.startedAtMs, 60.0, 24.0, 0f, false)
    internal val stop = RouteStop(StopKind.STOP, 3, late.startedAtMs, late.startedAtMs + 94000, 94000, 60.1, 24.1)
    internal val route = TripRoute(listOf(point, point.copy(lat = 61.0)), listOf(stop))
    protected val historyScale = { 1.0 }
}

class TripHistoryPlaceRenderTest : TripHistoryMapFixture() {
    @Test fun savedDepartureAndNewStopAppearWithoutWaitingForMissingArrival() {
        Robolectric.buildActivity(ComponentActivity::class.java).setup().use { controller ->
            val activity = controller.get()
            seed(activity, listOf(single))
            val start = RoutePlace(PlaceKey.of(60.0, 24.0), "First 1, City", "addresses", 42)
            val destination = PlaceKey.of(61.0, 24.0)
            val stopKey = PlaceKey.of(stop.lat, stop.lon)
            val storage = RouteStorage { org.jrs82.fsclock.db.FsClockDb.get(activity) }
            runBlocking(Dispatchers.IO) {
                storage.replace(single.id, route.copy(points = route.points.map { it.copy(compacted = true) },
                    stops = listOf(stop.copy(lat = 62.0, durationMs = 59999), stop)))
                assertTrue(storage.savePlace(single, start))
            }
            val calls = java.util.concurrent.ConcurrentLinkedQueue<PlaceKey>()
            val gate = CompletableDeferred<Unit>()
            activity.setContent { CompositionLocalProvider(
                LocalHistoryLookup provides { _, key, _ ->
                    calls.add(key)
                    gate.await()
                    PlaceLookup.Done(if (key == stopKey) RoutePlace(key, "Second 2, City", "addresses", 43) else null)
                },
                LocalTripMap provides { _, modifier -> Box(modifier); historyScale }
            ) { MaterialTheme { TripHistoryScreen(true, {}) } } }
            val view = activity.window.decorView
            click(described(view, "1 trip"))
            described(view, "Trip route, 1 stop")
            awaitNode(view, "pending lookups") { calls.size == 2 }
            scrollToBottom(view)
            described(view, start.displayName)
            click(described(view, "Stop 1,"))
            text(view, "Stop 1", merged = false)
            gate.complete(Unit)
            text(view, "Second 2, City", merged = false)
            scrollToBottom(view)
            described(view, "Second 2, City")
            assertEquals(setOf(destination, stopKey), calls.toSet())
            assertEquals(2, calls.size)
            assertEquals(setOf(start.key, stopKey), runBlocking(Dispatchers.IO) {
                storage.read(single.id).places.map { it.key }.toSet()
            })
        }
    }
}

// Tietokantaa käyttävät kokeet pidetään eri luokissa, jotta kukin saa oman prosessin.
abstract class TripHistoryExpansionFixture : TripHistoryMapFixture() {
    internal val routes = MutableStateFlow(route)
    internal var displayed: MapFrame? = null
    internal val map get() = requireNotNull(displayed?.history)
    protected var mapTaps = 0
        private set

    protected fun ComponentActivity.showMaps(maxHeight: Dp = Dp.Unspecified) = setContent {
        CompositionLocalProvider(
            LocalHistoryRouteSource provides { _, rows -> routes.map { r -> rows.associate { it.id to r } } },
            LocalTripMap provides { shown, modifier ->
                SideEffect { displayed = shown }
                Box(modifier.background(mapBackground).pointerInput(Unit) {
                    detectTapGestures {
                        mapTaps++
                        tap(null)
                    }
                })
                historyScale
            }
        ) { MaterialTheme { Box(Modifier.heightIn(max = maxHeight)) { TripHistoryScreen(true, {}) } } }
    }

    protected fun tap(index: Int?) {
        map.tap(DpOffset(40.dp, 40.dp)) { marker ->
            if (map.markers.indexOf(marker) == index) DpOffset(41.dp, 41.dp) else DpOffset(140.dp, 140.dp)
        }
    }

    protected fun ComponentActivity.touch(point: Offset) {
        // Sama koordinaatisto kuin boundsInRoot. Suora semantiikkakutsu ohittaisi osumatestauksen.
        val root = findViewById<ViewGroup>(android.R.id.content).getChildAt(0)
        val start = SystemClock.uptimeMillis()
        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            val event = MotionEvent.obtain(start, SystemClock.uptimeMillis(), action, point.x, point.y, 0)
            event.source = InputDevice.SOURCE_TOUCHSCREEN
            try { root.dispatchTouchEvent(event) } finally { event.recycle() }
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(16))
        }
    }

    protected fun credit(view: View) = awaitNode(view, "map credit", merged = false) { node ->
        node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text.contains("© OpenStreetMap") }
    }.boundsInRoot

    protected fun card(view: View) = awaitNode(view, "card viewport", merged = false) {
        it.config.contains(SemanticsActions.ScrollBy)
    }

    protected fun ComponentActivity.openMap(dayPage: Boolean) {
        val count = if (dayPage) 2 else 1
        val view = window.decorView
        click(described(view, resources.getQuantityString(R.plurals.gps_history_count, count, count)))
        val description = if (dayPage) R.plurals.gps_route_day else R.plurals.gps_route_description
        described(view, resources.getQuantityString(description, count, count))
        awaitNode(view, "small map") { displayed?.paths?.size == count && !map.expanded }
    }
}

class TripHistoryExpansionGapsRenderTest : TripHistoryExpansionFixture() {
    @Test fun allCardsLeaveThreeMapGapsOnTripAndDay() {
        for (dayPage in listOf(false, true)) {
            Robolectric.buildActivity(ComponentActivity::class.java).setup().use { controller ->
                val activity = controller.get()
                seed(activity)
                activity.showMaps()
                activity.openMap(dayPage)
                val view = activity.window.decorView
                val d = view.resources.displayMetrics.density
                tap(null)
                val area = described(view, "Expanded map").boundsInRoot
                val original = credit(view)
                assertEquals(4 * d, area.bottom - original.bottom, 1f)
                val size = requireNotNull(displayed).size
                for (i in 0..2) {
                    tap(i)
                    awaitNode(view, "selected marker") { map.selected == map.markers[i].key }
                    val bounds = card(view).boundsInRoot
                    assertEquals(16 * d, bounds.left - area.left, 1f)
                    assertEquals(16 * d, area.right - bounds.right, 1f)
                    assertEquals(16 * d, area.bottom - bounds.bottom, 1f)
                    assertTrue(credit(view).bottom <= bounds.top)
                    assertEquals(size, displayed?.size)
                    val taps = mapTaps
                    activity.touch(bounds.center)
                    assertEquals(taps, mapTaps)
                    val gap = when (i) {
                        0 -> Offset(area.left + 8 * d, bounds.center.y)
                        1 -> Offset(area.right - 8 * d, bounds.center.y)
                        else -> Offset(bounds.center.x, area.bottom - 8 * d)
                    }
                    activity.touch(gap)
                    assertEquals(taps + 1, mapTaps)
                    awaitNode(view, "only card dismissed") { map.expanded && map.selected == null }
                    assertEquals(original, credit(view))
                }
            }
        }
    }

}

class TripHistoryExpansionLabelRenderTest : TripHistoryExpansionFixture() {
    @Test fun closeIsSeparateFromMapInEachLanguage() {
        for ((language, label) in mapOf("fi-rFI" to "Sulje suurennettu kartta",
            "sv-rFI" to "Stäng den förstorade kartan", "en-rUS" to "Close expanded map")) {
            RuntimeEnvironment.setQualifiers("$language-w360dp-h750dp-port")
            Robolectric.buildActivity(ComponentActivity::class.java).setup().use { controller ->
                val activity = controller.get()
                seed(activity)
                activity.showMaps()
                activity.openMap(dayPage = false)
                val view = activity.window.decorView
                assertFalse(nodes(view).any { it.description() == label })
                tap(null)
                val expanded = described(view, activity.getString(R.string.gps_route_expanded))
                assertFalse(expanded.config.contains(SemanticsActions.OnClick))
                val buttons = nodes(view).filter { it.description() == label }
                assertEquals(label, 1, buttons.size)
                val button = buttons.single()
                assertEquals(Role.Button, button.config[SemanticsProperties.Role])
                assertNotEquals(expanded.id, button.id)
                click(button)
                awaitNode(view, "small map after close") { !map.expanded }
                assertFalse(nodes(view).any { it.description() == label })
            }
        }
    }

}

class TripHistoryExpansionReturnRenderTest : TripHistoryExpansionFixture() {
    @Test fun closeAndBackRestoreScrollMarkerAndCameraOnBothPages() {
        RuntimeEnvironment.setQualifiers("en-rUS-w360dp-h550dp-port")
        for (dayPage in listOf(false, true)) {
            Robolectric.buildActivity(ComponentActivity::class.java).setup().use { controller ->
                val activity = controller.get()
                seed(activity)
                activity.showMaps()
                activity.openMap(dayPage)
                val view = activity.window.decorView
                val label = if (dayPage) "Routes for the day" else "Trip route"
                val top = described(view, label).boundsInRoot
                scrollBy(view, 60f)
                val before = described(view, label).boundsInRoot
                assertTrue(before.bottom < top.bottom)
                val small = HistoryView(24.0, 60.0, 15.0, 320, 200)
                val large = HistoryView(25.0, 61.0, 14.0, 360, 800)
                for (moved in listOf(false, true)) for (useClose in listOf(false, true)) {
                    assertFalse(nodes(view).any { it.description() == "Close expanded map" })
                    map.camera.record(false, small)
                    click(described(view, label))
                    awaitNode(view, "expanded") { map.expanded }
                    val index = if (dayPage) 4 else 1
                    val key = map.markers[index].key
                    tap(index)
                    awaitNode(view, "stop selected") { map.selected == key }
                    map.camera.record(true, large)
                    map.camera.moved = moved
                    val taps = mapTaps
                    if (useClose) {
                        val close = nodes(view).singleOrNull { it.description() == "Close expanded map" }
                        assertNotNull("Missing close button", close)
                        activity.touch(requireNotNull(close).boundsInRoot.center)
                    } else activity.onBackPressedDispatcher.onBackPressed()
                    awaitNode(view, "small map restored") { !map.expanded }
                    assertEquals(taps, mapTaps)
                    assertEquals(before, described(view, label).boundsInRoot)
                    assertEquals(key, map.selected)
                    assertEquals(returnView(small, large, moved, 320, 200), map.camera.initial(false, 320, 200))
                }
            }
        }
    }

}

class TripHistoryExpansionLayoutRenderTest : TripHistoryExpansionFixture() {
    @Test fun longCardScrollsBelowCreditAndLeavesTopControlsClear() {
        val place = RoutePlace(PlaceKey.of(stop.lat, stop.lon), "Pitkänsillanranta 12, Helsinki ".repeat(80), "addresses", 42)
        routes.value = route.copy(places = listOf(place))
        for (landscape in listOf(true, false)) for (font in listOf(1f, 1.5f)) {
            RuntimeEnvironment.setQualifiers(if (landscape) "en-rUS-w750dp-h360dp-land" else "en-rUS-w360dp-h750dp-port")
            RuntimeEnvironment.setFontScale(font)
            Robolectric.buildActivity(ComponentActivity::class.java).setup().use { controller ->
                val activity = controller.get()
                seed(activity)
                // Vaakana jäljitellään alapalkin ja järjestelmäpalkkien jälkeen jäävää matalaa tilaa.
                activity.showMaps(if (landscape) 180.dp else Dp.Unspecified)
                activity.openMap(dayPage = false)
                val view = activity.window.decorView
                val d = view.resources.displayMetrics.density
                tap(null)
                val area = described(view, "Expanded map").boundsInRoot
                val original = credit(view)
                tap(1)
                val viewport = card(view)
                val bounds = viewport.boundsInRoot
                val source = credit(view)
                assertEquals(original.size, source.size)
                assertTrue(source.bottom <= bounds.top)
                assertTrue("Credit starts at ${(source.top - area.top) / d} dp", source.top >= area.top + 56 * d - 1f)
                if (landscape) assertTrue(bounds.height < area.height * 0.6f - 1f)
                else assertEquals(area.height * 0.6f, bounds.height, 1f)
                val close = described(view, "Close expanded map").boundsInRoot
                assertEquals(48 * d, close.width, 1f)
                assertEquals(48 * d, close.height, 1f)
                assertEquals(8 * d, close.top - area.top, 1f)
                assertEquals(8 * d, area.right - close.right, 1f)
                assertTrue(close.bottom <= source.top)
                activity.checkScaleAndClose(area, close)
                val range = viewport.config[SemanticsProperties.VerticalScrollAxisRange]
                assertTrue(range.maxValue() > 0f)
                scrollToBottom(view)
                assertEquals(range.maxValue(), range.value(), 1f)
                assertEquals(source, credit(view))
                val taps = mapTaps
                activity.touch(Offset(close.left - 16 * d, close.center.y))
                assertEquals(taps + 1, mapTaps)
                awaitNode(view, "empty area above credit") { map.expanded && map.selected == null }
            }
        }
    }

    private fun ComponentActivity.checkScaleAndClose(area: Rect, close: Rect) {
        val image = drawMapArea(close.bottom.roundToInt())
        var scalePixels = 0
        var buttonPixels = 0
        for (y in area.top.roundToInt() until image.height) {
            for (x in area.left.roundToInt() until area.right.roundToInt()) {
                if (image.getPixel(x, y) == mapBackground.toArgb()) continue
                when {
                    x < area.center.x -> scalePixels++
                    close.contains(Offset(x.toFloat(), y.toFloat())) -> buttonPixels++
                    else -> fail("Unexpected pixel at ($x,$y) outside the scale and close button")
                }
            }
        }
        assertTrue(close.left > area.center.x && scalePixels > 0 && buttonPixels > 0)
    }

}

class TripHistoryExpansionRenderTest : TripHistoryExpansionFixture() {
    @Test fun pointEmptyBackAndRestoredSelection() {
        val saved = Bundle()
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        val activity = controller.get()
        seed(activity)
        activity.showMaps()
        val view = activity.window.decorView
        click(described(view, "2 trips"))
        val dayMap = described(view, "Routes for the day")
        assertEquals("Enlarge map", dayMap.config[SemanticsActions.OnClick].label)
        awaitNode(view, "two routes") { displayed?.paths?.size == 2 }
        assertTrue(dayMap.description().contains("2 stops"))
        tap(null)
        awaitNode(view, "no card") { map.expanded && map.selected == null }
        val full = requireNotNull(displayed).size
        assertTrue(full.height > 0 && full.width > 0)
        tap(4)
        text(view, "Stop 1", merged = false)
        awaitNode(view, "day card") { map.selected == map.markers[4].key }
        assertEquals(full, requireNotNull(displayed).size)
        assertTrue(credit(view).bottom <= card(view).boundsInRoot.top)
        tap(null)
        awaitNode(view, "card dismissed") { map.selected == null }
        assertEquals(full, requireNotNull(displayed).size)
        activity.onBackPressedDispatcher.onBackPressed()
        awaitNode(view, "day restored") { !map.expanded }
        tap(4)
        text(view, "Stop 1", merged = false)
        val fmt = HistoryFormat(activity, org.jrs82.fsclock.mobile.AppLocale.current(activity),
            zone, java.time.LocalDate.now(zone), true)
        text(view, "Trip ${fmt.interval(early)}", merged = false)
        assertEquals(early.id, map.selected?.tripId)
        assertEquals(dayRouteColor(1), map.markers[4].color)
        click(described(view, "Routes for the day"))
        described(view, "Expanded map")
        activity.onBackPressedDispatcher.onBackPressed()
        described(view, "Routes for the day")
        scrollToBottom(view)
        click(described(view, "From 16:10"))
        described(view, "Trip route, 1 stop")
        awaitNode(view, "single route") { displayed?.paths?.size == 1 }
        for ((i, title) in listOf("Departure", "Stop 1", "Arrival").withIndex()) {
            tap(i)
            text(view, title, merged = false)
            assertEquals(map.markers[i].key, map.selected)
            assertNull(map.camera.focus)
        }
        tap(1)
        text(view, "Stop 1", merged = false)
        val place = RoutePlace(PlaceKey.of(stop.lat, stop.lon), "Test road 1, Helsinki", "addresses", 42)
        routes.value = route.copy(places = listOf(place))
        text(view, place.displayName, merged = false)
        scrollBy(view, 60f)
        val before = described(view, "Trip route").boundsInRoot.height
        tap(null)
        val expanded = described(view, "Expanded map")
        awaitNode(view, "expanded renderer") { map.expanded }
        assertTrue(expanded.boundsInRoot.height > before)
        assertFalse(expanded.config.contains(SemanticsActions.OnClick))
        tap(null)
        awaitNode(view, "closed card") { map.selected == null }
        assertFalse(nodes(view, false).any { it.config.contains(SemanticsProperties.Text) &&
            it.config[SemanticsProperties.Text].any { text -> text.text == place.displayName } })
        activity.onBackPressedDispatcher.onBackPressed()
        assertEquals(before, described(view, "Trip route").boundsInRoot.height, 1f)
        awaitNode(view, "small renderer") { !map.expanded }
        tap(1)
        text(view, "Stop 1", merged = false)
        val smallView = HistoryView(24.0, 60.0, 15.0, 320, 200)
        map.camera.record(false, smallView)
        tap(null)
        described(view, "Expanded map")
        awaitNode(view, "camera before turning") { map.expanded }
        val moved = HistoryView(25.0, 61.0, 14.0, 360, 800)
        map.camera.record(true, moved)
        map.camera.moved = true
        controller.pause().saveInstanceState(saved).stop().destroy()
        displayed = null
        org.robolectric.RuntimeEnvironment.setQualifiers("en-rUS-w891dp-h411dp-land")
        Robolectric.buildActivity(ComponentActivity::class.java).setup(saved).use { restored ->
            val fresh = restored.get()
            fresh.showMaps()
            val window = fresh.window.decorView
            described(window, "Expanded map")
            text(window, place.displayName, merged = false)
            awaitNode(window, "restored renderer") { displayed?.history?.expanded == true }
            assertEquals(map.markers[1].key, map.selected)
            assertTrue(map.camera.moved)
            assertEquals(moved, map.camera.initial(true, 800, 360))
            assertEquals(returnView(smallView, moved, true, 320, 200), map.camera.initial(false, 320, 200))
            fresh.onBackPressedDispatcher.onBackPressed()
            described(window, "Trip route")
            fresh.onBackPressedDispatcher.onBackPressed()
            described(window, "Routes for the day")
        }
    }

}

class TripHistoryRouteMapRenderTest : TripHistoryMapFixture() {
    @Test fun dayPageShowsRouteColorsOnCardsAndStopRowCentersItsMarker() {
        Robolectric.buildActivity(ComponentActivity::class.java).setup().use { controller ->
            val activity = controller.get()
            seed(activity)
            var frame: MapFrame? = null
            activity.setContent { CompositionLocalProvider(
                LocalHistoryRouteSource provides { _, rows -> flowOf(rows.associate { it.id to route }) },
                LocalTripMap provides { shown, modifier ->
                    SideEffect { frame = shown }
                    Box(modifier)
                    historyScale
                }
            ) { MaterialTheme { TripHistoryScreen(true, {}) } } }
            val view = activity.window.decorView
            click(described(view, "2 trips"))
            described(view, "Routes for the day")
            awaitNode(view, "day map") { frame?.paths?.size == 2 }
            val dayMap = requireNotNull(frame)
            checkHistoryOrnaments(dayMap)
            assertEquals(listOf(dayRouteColor(0), dayRouteColor(1)), dayMap.paths.map { it.color })
            val numbered = dayMap.history!!.markers.filter { it.kind == StopKind.STOP }
            assertEquals(listOf(1, 1), numbered.map { it.number })
            assertEquals(dayMap.paths.map { it.color }, numbered.map { it.color })
            scrollToBottom(view)
            val image = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(image))
            val pixels = IntArray(image.width * image.height)
            image.getPixels(pixels, 0, image.width, 0, 0, image.width, image.height)
            assertTrue(pixels.count { it == dayRouteColor(0).toArgb() } > 20)
            assertTrue(pixels.count { it == dayRouteColor(1).toArgb() } > 20)
            click(described(view, "From 16:10"))
            described(view, "Trip route, 1 stop")
            scrollToBottom(view)
            val fmt = HistoryFormat(activity, Locale.US, zone, day, true)
            val interval = fmt.interval(HistoryInterval(stop.startMs, stop.endMs, false), spoken = true)
            val spoken = "Stop 1, $interval, " + fmt.spokenDuration(stop.durationMs)
            click(described(view, spoken))
            described(view, "Trip route, 1 stop")
            awaitNode(view, "focused stop") { frame.history?.camera?.focus != null }
            val focused = requireNotNull(frame)
            assertEquals(stop.lat, focused.history!!.camera.focus!!.lat, 0.0)
            text(view, "Stop 1", merged = false)
            checkHistoryOrnaments(focused)
            scrollToBottom(view)
            assertTrue(described(view, spoken).config[androidx.compose.ui.semantics.SemanticsProperties.Selected])
        }
    }

    private fun checkHistoryOrnaments(frame: MapFrame) {
        assertFalse(frame.ornaments.isScaleBarEnabled)
        assertEquals(0f, frame.ornaments.padding.calculateTopPadding().value)
    }
}
