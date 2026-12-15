package org.jrs82.fsclock.mobile.gps

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import android.app.Application
import androidx.room.Room
import org.jrs82.fsclock.db.FsClockDb
import org.jrs82.fsclock.db.TripEntity
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class TripRouteStorageTest {
    private val db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), FsClockDb::class.java)
        .allowMainThreadQueries().build()
    private val storage = RouteStorage { db }
    private val trip = TripEntity("one", 1000, 31000, false, 110.0, 30000, 15000, 6f, true, true)
    private val raw = (0..30).map { i ->
        val moving = i in 3..9 || i in 17..22
        RoutePoint(1, i * 1000L, 1000L + i * 1000L, 60.0, 24.0 + i * 0.0001, if (moving) 6f else 0f, moving)
    }

    @After fun close() = db.close()

    @Test fun upgradeFromPopulatedTenPreservesRoutesAndFlags() {
        val context = RuntimeEnvironment.getApplication()
        val schema = java.io.File("schemas/org.jrs82.fsclock.db.FsClockDb/10.json")
        val tables = org.json.JSONObject(schema.readText()).getJSONObject("database").getJSONArray("entities")
        val name = "fsclock.db"
        context.openOrCreateDatabase(name, 0, null).use { sql ->
            for (i in 0 until tables.length()) {
                val table = tables.getJSONObject(i)
                fun create(item: org.json.JSONObject) {
                    sql.execSQL(item.getString("createSql").replace("\${TABLE_NAME}", table.getString("tableName")))
                }
                create(table)
                val indices = table.getJSONArray("indices")
                for (j in 0 until indices.length()) create(indices.getJSONObject(j))
            }
            sql.execSQL("INSERT INTO trips VALUES ('one',1000,31000,0,110,30000,15000,6,1,1)")
            sql.execSQL("INSERT INTO trip_route_state VALUES ('one',0,1,1)")
            sql.execSQL("INSERT INTO trip_points VALUES (3,'one',1,1,1001,60,24,1,1,3,1,2,3)")
            sql.execSQL("INSERT INTO trip_stops VALUES (11,'one',2,'STOP',1100,1200,100,60,24)")
            sql.execSQL("INSERT INTO trip_stops VALUES (12,'one',9,'STOP',1200,61200,60000,60,24)")
            sql.version = 10
        }
        runBlocking(kotlinx.coroutines.Dispatchers.IO) {
            val upgraded = FsClockDb.get(context)
            val sql = upgraded.openHelper.writableDatabase
            assertEquals(11, sql.version)
            assertTrue(trip.sameFinish(upgraded.tripDao().all().single()))
            val dao = upgraded.tripRouteDao()
            val point = dao.points("one").single()
            assertEquals(3L, point.id)
            assertEquals(3, point.moving)
            assertEquals(listOf(11L, 12L), dao.stops("one").map { it.id })
            assertEquals(listOf(2, 9), dao.stops("one").map { it.number })
            assertEquals(listOf(100L, 60000L), dao.stops("one").map { it.durationMs })
            assertEquals(listOf("one"), dao.pending())
            assertEquals(0, dao.claimSavedNotification("one"))
            sql.query("SELECT * FROM trip_places").use { assertEquals(0, it.count) }
            sql.execSQL("INSERT INTO trip_places VALUES ('one',60000000,24000000,'A, B','addresses',100)")
            upgraded.close()
        }
        val reopened = Room.databaseBuilder(context, FsClockDb::class.java, name).allowMainThreadQueries().build()
        try {
            reopened.openHelper.writableDatabase.query("SELECT displayName FROM trip_places").use {
                assertTrue(it.moveToFirst())
                assertEquals("A, B", it.getString(0))
            }
        } finally { reopened.close() }
    }

    @Test fun gapDecisionsSurviveRoomRecovery() {
        val last = raw.last()
        val stopped = last.copy(segment = 2, runMs = last.runMs + 60_000, wallMs = last.wallMs + 60_000,
            afterGpsGap = true, leadMs = 60_000)
        val moving = stopped.copy(segment = 3, runMs = stopped.runMs + 30_000, wallMs = stopped.wallMs + 30_000,
            moving = true, leadMs = 0)
        val points = raw + stopped + moving
        db.tripDao().save(trip)
        storage.append(trip.id, points)
        assertEquals(points, storage.read(trip.id).points)
        val reopened = RouteStorage { db }
        reopened.recover(null)
        val expected = finishRoute(points)
        assertEquals(expected, reopened.read(trip.id))
        assertEquals(expected, reopened.finish(trip.id))
    }

    @Test fun resetKeepsHistoryRoute() {
        storage.append(trip.id, raw)
        val recorder = RouteRecorder(storage)
        recorder.select(trip.id)
        recorder.select(null)
        recorder.awaitWrites()
        assertTrue(runBlocking { recorder.points.first() }.isEmpty())
        // Kirjoitus odotti nollauksen yli. Seuraava käynnistys jatkaa kesken jääneen harvennuksen.
        db.tripDao().save(trip)
        val sql = db.openHelper.writableDatabase
        sql.execSQL("""CREATE TRIGGER fail_finish BEFORE INSERT ON trip_points WHEN NEW.compacted = 1
            BEGIN SELECT RAISE(ABORT, 'interrupted'); END""")
        assertThrows(android.database.sqlite.SQLiteException::class.java) { storage.finish(trip.id) }
        assertEquals(raw, storage.read(trip.id).points)
        sql.execSQL("DROP TRIGGER fail_finish")
        RouteStorage { db }.recover(null)
        assertEquals(finishRoute(raw), storage.read(trip.id))
        storage.recover(null)
        assertEquals(finishRoute(raw), storage.read(trip.id))
    }

    @Test fun routePointsFlushInBatchesAndOnPauseFinishAndServiceStop() {
        val recorder = RouteRecorder(storage)
        recorder.select(trip.id)
        raw.take(10).forEach(recorder::add)
        recorder.awaitWrites()
        assertTrue(storage.read(trip.id).points.size < 10)
        recorder.add(raw[10])
        recorder.awaitWrites()
        assertEquals(11, storage.read(trip.id).points.size)
        recorder.add(raw[11])
        recorder.endSegment(12000)
        recorder.awaitWrites()
        assertEquals(1000L, storage.read(trip.id).points.last().tailMs)
        recorder.add(raw[14].copy(segment = 2))
        recorder.flush()
        recorder.awaitWrites()
        assertEquals(13, storage.read(trip.id).points.size)
        recorder.finish()
        recorder.awaitWrites()
        assertTrue(storage.read(trip.id).points.all { it.compacted })
    }

    @Test fun shortAutomaticTripDiscardsRoute() {
        val recorder = RouteRecorder(storage)
        recorder.select(trip.id)
        raw.forEach(recorder::add)
        recorder.discard()
        recorder.awaitWrites()
        assertEquals(TripRoute(), storage.read(trip.id))
        assertTrue(runBlocking { recorder.points.first() }.isEmpty())
    }

    @Test fun deleteAndUndoRestoreRouteAndStops() {
        db.tripDao().save(trip)
        storage.append(trip.id, raw)
        storage.finish(trip.id)
        val name = RoutePlace(PlaceKey.of(raw.first().lat, raw.first().lon), "Testi 1, Kunta", "addresses", 10)
        assertTrue(storage.savePlace(trip, name))
        val earlier = TripEntity(trip.id, 1000, 30000, false, 110.0, 29000, 15000, 6f, true, true)
        assertFalse(storage.savePlace(earlier, name.copy(key = PlaceKey.of(raw.last().lat, raw.last().lon))))
        assertFalse(storage.savePlace(trip, name.copy(displayName = "Other")))
        assertFalse(storage.savePlace(trip, name.copy(key = PlaceKey.of(50.0, 10.0))))
        storage.remove(trip)
        assertFalse(storage.savePlace(trip, name.copy(key = PlaceKey.of(raw.last().lat, raw.last().lon))))
        assertTrue(db.tripDao().all().isEmpty())
        storage.undo(trip)
        assertEquals(finishRoute(raw).copy(places = listOf(name)), storage.read(trip.id))
        storage.finish(trip.id)
        assertEquals(listOf(name), storage.read(trip.id).places)
        storage.recover(null)
        assertTrue(storage.read(trip.id).stops.isNotEmpty())
        storage.remove(trip)
        storage.recover(null)
        assertTrue(db.tripRouteDao().places(trip.id).isEmpty())
    }

    @Test fun deletedTripRouteIsCleanedWithoutUndo() {
        db.tripDao().save(trip)
        storage.append(trip.id, raw)
        storage.remove(trip)
        storage.recover(null)
        assertTrue(storage.read(trip.id).points.isEmpty())
    }

    @Test fun routeWriteFailureStillStoresTripSummary() {
        val store = TripStore(org.jrs82.fsclock.mobile.FakeSharedPreferences())
        store.transition(trip.snapshot().copy(phase = TripPhase.RUNNING), SaveStamp(1000, 1000, "one"), newTrip = true)
        val recorder = RouteRecorder(storage)
        recorder.select(store.tripId)
        db.openHelper.writableDatabase.execSQL("""CREATE TRIGGER fail_route BEFORE INSERT ON trip_points
            BEGIN SELECT RAISE(ABORT, 'write failure'); END""")
        raw.forEach(recorder::add)
        recorder.finish()
        store.transition(trip.snapshot(), SaveStamp(31000, 31000, "one"))
        val archive = TripArchive(store, routes = storage, recorder = recorder) { db.tripDao() }
        assertEquals(trip.distanceM, archive.export().single().distanceM, 0.0)
        recorder.awaitWrites()
        assertTrue(storage.read(store.tripId!!).points.isEmpty())
    }

    @Test fun restoreDoesNotDuplicatePoints() {
        val place = RoutePlace(PlaceKey.of(60.0, 24.0), "Testi 1, Kunta", "addresses", 123)
        val json = trip.toJson().apply { putRoute(finishRoute(raw).copy(places = listOf(place))) }
        assertTrue(storage.restore(trip, json))
        val restored = storage.read(trip.id)
        assertEquals(listOf(place), restored.places)
        assertFalse(storage.restore(trip, trip.toJson()))
        assertEquals(restored, storage.read(trip.id))
        assertFalse(storage.restore(trip, json))
        assertEquals(restored, storage.read(trip.id))
    }

    @Test fun savedNotificationPostsOncePerTrip() {
        val store = TripStore(org.jrs82.fsclock.mobile.FakeSharedPreferences())
        val stamp = SaveStamp(1000, 1000, "session")
        store.transition(trip.snapshot().copy(phase = TripPhase.RUNNING), stamp, newTrip = true)
        val calls = mutableListOf<String>()
        repeat(2) {
            store.transition(trip.snapshot(), stamp.copy(wallMs = 31000, elapsedMs = 31000), endedAuto = true)
            val archive = TripArchive(store, { row -> calls.add(row.id) }, RouteStorage { db }) { db.tripDao() }
            assertEquals(1, archive.export().size)
        }
        assertEquals(listOf(store.tripId), calls)
    }
}
