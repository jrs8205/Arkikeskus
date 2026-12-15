package org.jrs82.fsclock.mobile.gps

import android.app.Application
import android.os.SystemClock
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.jrs82.fsclock.db.FsClockDb
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class TripRouteLifecycleTest {
    @Test fun acceptedFixesResumeAndResetReachTheArchive() {
        val app = RuntimeEnvironment.getApplication()
        val store = TripStore.of(app)
        val storage = RouteStorage { FsClockDb.get(app) }
        fun advance() = ShadowSystemClock.advanceBy(Duration.ofSeconds(1))
        fun feed(lat: Double = 60.0, accuracy: Float = 5f, speed: Float? = 7f, age: Long = 0) {
            val time = SystemClock.elapsedRealtime() - age
            GpsSource.onFix!!.invoke(GpsFix(time, lat, 24.0 + time / 100000000.0, speed, accuracy, null,
                System.currentTimeMillis() - age))
        }
        fun finish() {
            advance()
            assertTrue(TripTracker.finish(app))
            runBlocking(Dispatchers.IO) { TripTracker.archive.export(); TripTracker.routes.awaitWrites() }
            val limit = System.nanoTime() + 5_000_000_000L
            while (TripTracker.state.value.phase != TripPhase.FINISHED) {
                check(System.nanoTime() < limit)
                Thread.sleep(5)
            }
        }
        TripTracker.init(app)
        assertTrue(TripTracker.start(app))
        val id = checkNotNull(store.tripId)
        feed(age = 50)
        feed(accuracy = 26f)
        feed(speed = null)
        assertNull(TripTracker.routeAnchor)
        repeat(16) { i ->
            advance()
            feed(speed = if (i in 5..8) 0f else 7f)
            feed(lat = 80.0) // sama aika
        }
        val anchor = requireNotNull(TripTracker.routeAnchor)
        assertEquals(SystemClock.elapsedRealtime(), anchor.rtMs)
        // Viimeinen julkaistu piste on vielä edellisestä neljän sekunnin erästä.
        TripTracker.routes.awaitWrites()
        val published = runBlocking { TripTracker.routes.points.first() }.last()
        assertEquals(anchor.segment, published.segment)
        assertTrue(published.runMs < anchor.runMs)
        advance()
        assertTrue(TripTracker.pause(app))
        assertNull(TripTracker.routeAnchor)
        feed(lat = 81.0)
        TripTracker.routes.awaitWrites()
        val paused = runBlocking(Dispatchers.IO) { storage.read(id) }
        assertEquals(16, paused.points.size)
        assertEquals(paused.points.last().segment, anchor.segment)
        assertEquals(paused.points.last().runMs, anchor.runMs)
        assertTrue(paused.points.all { it.lat == 60.0 })
        finish()
        val first = runBlocking(Dispatchers.IO) { storage.read(id) }
        assertTrue(first.stops.any { it.kind == StopKind.STOP })
        advance()
        assertTrue(TripTracker.resume(app))
        assertNull(TripTracker.routeAnchor)
        repeat(5) { advance(); feed(lat = 61.0) }
        assertNotEquals(anchor.segment, requireNotNull(TripTracker.routeAnchor).segment)
        finish()
        assertNull(TripTracker.routeAnchor)
        advance()
        assertTrue(TripTracker.reset(app))
        TripTracker.routes.awaitWrites()
        assertTrue(runBlocking { TripTracker.routes.points.first() }.isEmpty())
        val saved = runBlocking(Dispatchers.IO) { storage.read(id) }
        assertTrue(saved.points.containsAll(first.points))
        assertEquals(2, saved.points.map { it.segment }.distinct().size)
        assertTrue(saved.stops.any { it.kind == StopKind.STOP })
        assertNull(store.tripId)

        android.provider.Settings.Global.putInt(app.contentResolver, android.provider.Settings.Global.BOOT_COUNT, 7)
        val cars = AutoTripPrefs(app)
        cars.enable(true)
        cars.select("car", true)
        assertEquals(CarEvent.FOUND, cars.connection("car", true))
        TripTracker.acceptCarStart(app, cars.generation)
        val shortId = checkNotNull(store.tripId)
        repeat(12) { advance(); feed(speed = 3f) }
        TripTracker.routes.awaitWrites()
        assertTrue(runBlocking(Dispatchers.IO) { storage.read(shortId).points.isNotEmpty() })
        assertEquals(CarEvent.LOST, cars.connection("car", false))
        TripTracker.carConnectionChanged(app, CarEvent.LOST)
        ShadowSystemClock.advanceBy(Duration.ofMillis(CAR_WAIT_MS + 1))
        TripTracker.checkCarDeadline(app)
        TripTracker.routes.awaitWrites()
        assertEquals(TripPhase.NONE, TripTracker.state.value.phase)
        assertEquals(TripRoute(), runBlocking(Dispatchers.IO) { storage.read(shortId) })
        assertFalse(runBlocking(Dispatchers.IO) { FsClockDb.get(app).tripRouteDao().hasTrip(shortId) })
    }
}
