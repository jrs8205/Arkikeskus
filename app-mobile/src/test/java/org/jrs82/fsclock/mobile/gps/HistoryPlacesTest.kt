package org.jrs82.fsclock.mobile.gps

import kotlinx.coroutines.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.jrs82.fsclock.db.TripEntity
import org.jrs82.fsclock.mobile.MmlHttpException

class HistoryPlacesTest {
    private val key = PlaceKey.of(60.17025, 24.9442)
    private fun response() = JSONObject(requireNotNull(javaClass.getResource("/mml-ateneum.json")).readText())

    private fun kemijarvi() = JSONObject(requireNotNull(javaClass.getResource("/mml-paikannimet-kemijarvi.json")).readText())

    @Test fun nearestSettlementBeatsForestAndHouseWithinTwoKilometers() {
        val root = kemijarvi()
        val origin = PlaceKey.of(66.7018, 27.2000)
        fun name() = mmlName(root, origin, "fi", "geographic-names")
        assertEquals("Kemijärvi, Hanhikoski", name())
        val features = root.getJSONArray("features")
        val closer = features.getJSONObject(1)
        closer.getJSONObject("properties").put("placeTypeGroup", 302)
        assertEquals("Kemijärvi, Ketoselkä", name())
        closer.getJSONObject("geometry").getJSONArray("coordinates").put(1, 67.0)
        assertEquals("Kemijärvi, Hanhikoski", name())
    }

    @Test fun nearestOtherNameIsUsedWithoutSettlement() {
        val root = kemijarvi()
        val features = root.getJSONArray("features")
        for (i in features.length() - 1 downTo 0) {
            if (features.getJSONObject(i).getJSONObject("properties").getInt("placeTypeGroup") in 301..302) {
                features.remove(i)
            }
        }
        assertEquals("Kemijärvi, Sarrioniemi", mmlName(root, PlaceKey.of(66.7018, 27.2), "fi", "geographic-names"))
    }

    @Test fun realBuildingHasSeveralStreetsAndLanguagesAndAnUnreliableDistanceUnit() {
        val root = response()
        assertEquals("Ateneuminkuja 1, Helsinki", mmlName(root, key, "fi", "addresses"))
        assertEquals("Ateneumgränden 1, Helsingfors", mmlName(root, key, "sv", "addresses"))
        val feature = root.getJSONArray("features").getJSONObject(0)
        feature.getJSONObject("properties").put("distance", 0.0001)
        assertNull(mmlName(root, PlaceKey.of(61.0, 25.0), "fi", "addresses"))
        feature.remove("geometry")
        assertNull(mmlName(root, key, "sv", "addresses"))
    }

    @Test fun nearestNumberedAddressAndNearestNameUseSeparateRadii() {
        val root = response()
        val features = root.getJSONArray("features")
        val first = features.getJSONObject(0)
        val nearer = JSONObject(first.toString())
        nearer.getJSONObject("geometry").getJSONArray("coordinates").put(0, key.lon).put(1, key.lat)
        nearer.put("properties", JSONObject("""{"source":"addresses","osoite.Osoite.kieli":"fin",
            "osoite.Osoite.katunimi":"Katu","osoite.Osoite.katunumero":"2a","label:municipality":"Kunta"}"""))
        features.put(nearer)
        assertEquals("Katu 2a, Kunta", mmlName(root, key, "fi", "addresses"))
        nearer.getJSONObject("properties").put("osoite.Osoite.katunumero", "")
        assertEquals("Ateneuminkuja 1, Helsinki", mmlName(root, key, "fi", "addresses"))
        nearer.put("properties", JSONObject("""{"source":"geographic-names","label:municipality":"Helsingfors",
            "name":[{"spelling":"Kluuvi","language":"fin"},{"spelling":"Gloet","language":"swe"}]}"""))
        assertEquals("Helsingfors, Gloet", mmlName(root, PlaceKey.of(60.18, 24.9442), "sv", "geographic-names"))
        assertNull(mmlName(root, PlaceKey.of(60.20, 24.9442), "sv", "geographic-names"))
        nearer.put("properties", JSONObject("""{"source":"geographic-names","label:municipality":"Helsinki",
            "name":[{"spelling":"Helsinki","language":"fin"}],"label":"Helsinki (Helsinki)"}"""))
        assertNull(mmlName(root, key, "fi", "geographic-names"))
    }

    @Test fun exactBoundariesAndForeignAndroidAddresses() {
        assertTrue(withinAddress(200.0))
        assertFalse(withinAddress(Math.nextUp(200.0)))
        assertFalse(withinAddress(Double.NaN))
        assertTrue(withinLocalName(2000.0))
        assertFalse(withinLocalName(Math.nextUp(2000.0)))
        fun name(d: Double?, area: String?) = androidPlace(" Storgatan ", "2b", "Stockholm", area, d)
        assertEquals("Storgatan 2b, Stockholm", name(200.0, "Östermalm"))
        assertEquals("Stockholm, Östermalm", name(200.00001, "Östermalm"))
        assertNull(name(null, "stockholm"))
        assertNull(name(201.0, null))
        assertNull(androidPlace("Katu", "", "Helsinki", "00100", 10.0))
    }

    @Test fun offlineVisitLeavesThePointAvailableForTheFirstOnlineLookup() = runBlocking {
        var online = false
        val calls = mutableListOf<String>()
        val saved = mutableListOf<RoutePlace>()
        val visit = PlaceVisit()
        val queue = PlaceQueue()
        val chain = HistoryPlaceResolver { 1000L }
        val trip = TripEntity("one", 0, 1, false, 1.0, 1L, 0L, 0f)
        suspend fun fetch() = visit.fetch(queue, listOf(PlaceRequest(trip, key)), "fi",
            exists = { false },
            lookup = { p, lang -> chain.lookup(p, lang, { calls.add(it); response() }, online = { online }) {
                calls.add("android")
                "Kunta, Alue"
            } },
            save = { _, place -> saved.add(place) })
        fetch()
        assertTrue(calls.isEmpty())
        assertTrue(saved.isEmpty())
        assertTrue(visit.snapshot().isEmpty())
        online = true
        fetch()
        assertEquals(listOf("addresses"), calls)
        assertEquals("addresses", saved.single().source)
    }

    @Test fun disconnectDuringRequestSkipsAndroidButOnlineErrorsOpenBreaker() = runBlocking {
        var online = true
        val chain = HistoryPlaceResolver { 1000L }
        val lost = chain.lookup(key, "fi", {
            online = false
            throw java.io.IOException()
        }, online = { online }) { fail(); null }
        assertEquals(PlaceLookup.Offline, lost)
        online = true
        val calls = mutableListOf<String>()
        val http = chain.lookup(key, "fi", { calls.add(it); throw MmlHttpException(503) },
            online = { online }) { "Kunta, Alue" }
        assertEquals(listOf("addresses"), calls)
        assertEquals("android", (http as PlaceLookup.Done).place?.source)
        val skipped = chain.lookup(key, "fi", { fail(); null }, online = { online }) { null }
        assertEquals(PlaceLookup.Done(null), skipped)
    }

    @Test fun invalidResponseAndTimeoutOpenBreaker() = runBlocking {
        for (timeout in listOf(false, true)) {
            val chain = HistoryPlaceResolver { 1000L }
            chain.lookup(key, "fi", { if (timeout) throw java.net.SocketTimeoutException() else JSONObject() }) { null }
            chain.lookup(key, "fi", { fail(); null }) { null }
        }
    }

    @Test fun connectionFailureIsNotAServiceError() = runBlocking {
        val chain = HistoryPlaceResolver { 1000L }
        chain.lookup(key, "fi", { throw java.net.UnknownHostException() }) { null }
        val calls = mutableListOf<String>()
        chain.lookup(key, "fi", { calls.add(it); response() }) { null }
        assertEquals(listOf("addresses"), calls)
    }

    @Test fun breakerOnlyTripsOnErrorsAndRetriesAtTenMinutes() = runBlocking {
        var clock = 0L
        val chain = HistoryPlaceResolver { clock }
        val calls = mutableListOf<String>()
        suspend fun lookup(fail: Boolean) = chain.lookup(key, "sv", { source ->
            calls += source
            if (fail) throw MmlHttpException(503)
            if (source == "addresses") response() else null
        }) { "Stockholm, Östermalm" }.let { (it as PlaceLookup.Done).place }
        assertEquals("Stockholm, Östermalm", lookup(true)?.displayName)
        clock = 599999
        assertEquals("android", lookup(false)?.source)
        clock++
        assertEquals("Ateneumgränden 1, Helsingfors", lookup(false)?.displayName)
        assertEquals(listOf("addresses", "addresses"), calls)
        calls.clear()
        assertEquals(PlaceLookup.Done(null), chain.lookup(key, "fi", { calls += it; null }) { null })
        assertEquals(listOf("addresses", "geographic-names"), calls)
        assertEquals("addresses", lookup(false)?.source)
        try {
            chain.lookup(key, "fi", { throw CancellationException() }) { fail(); null }
            fail()
        } catch (_: CancellationException) {}
        assertEquals("addresses", lookup(false)?.source)
    }

    @Test fun cancelledPageDoesNotCancelANewWaiterForTheSameLocation() = runBlocking {
        val queue = PlaceQueue()
        val previous = launch(start = CoroutineStart.UNDISPATCHED) {
            queue.resolve(key, "fi") { _, _ -> awaitCancellation() }
        }
        val expected = PlaceLookup.Done(RoutePlace(key, "Katu 1, Kunta", "addresses", 1))
        val next = async(start = CoroutineStart.UNDISPATCHED) {
            queue.resolve(key, "fi") { _, _ -> expected }
        }
        assertFalse(next.isCompleted)
        previous.cancelAndJoin()
        assertEquals(expected, withTimeout(3000) { next.await() })
    }

    @Test fun sharedQueueLimitsWorkAndRetriesMissesOnlyOnNewVisit() = runBlocking {
        var active = 0
        var peak = 0
        val counts = mutableMapOf<PlaceKey, Int>()
        val saved = mutableMapOf<Pair<String, PlaceKey>, RoutePlace>()
        val gate = CompletableDeferred<Unit>()
        val two = CompletableDeferred<Unit>()
        val queue = PlaceQueue()
        val trip = TripEntity("one", 0, 1, false, 1.0, 1L, 0L, 0f)
        val keys = (0..9).map { key.copy(latE6 = key.latE6 + it) }
        val tasks = (keys + key).map { PlaceRequest(trip, it) }
        suspend fun visit(visit: PlaceVisit, requests: List<PlaceRequest>) {
            visit.fetch(queue, requests, "fi",
                exists = { (it.trip.id to it.key) in saved },
                lookup = { p, _ ->
                    counts[p] = counts.getOrDefault(p, 0) + 1
                    peak = maxOf(peak, ++active)
                    if (peak == 2) two.complete(Unit)
                    gate.await()
                    active--
                    PlaceLookup.Done(if (p == key) null else RoutePlace(p, "Testi, Alue", "android", 100))
                },
                save = { t, p -> saved[t.id to p.key] = p })
        }
        val page = PlaceVisit()
        val a = launch { visit(page, tasks) }
        val b = launch { visit(PlaceVisit(), tasks.take(2)) }
        withTimeout(3000) { two.await() }
        yield()
        assertEquals(2, active)
        gate.complete(Unit)
        joinAll(a, b)
        visit(page, tasks)
        assertEquals(2, peak)
        assertEquals(9, saved.size)
        assertTrue(counts.values.all { it == 1 })
        visit(PlaceVisit(page.snapshot()), tasks)
        assertEquals(1, counts[key])
        visit(PlaceVisit(), tasks)
        assertEquals(2, counts[key])
        assertEquals(11, counts.values.sum())
    }
}
