package org.jrs82.fsclock.mobile.gps

import android.os.SystemClock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.json.JSONException
import org.json.JSONObject
import org.jrs82.fsclock.db.TripEntity
import org.jrs82.fsclock.mobile.MmlHttpException
import java.net.SocketTimeoutException
import java.util.concurrent.atomic.AtomicInteger

internal fun withinAddress(meters: Double) = meters in 0.0..200.0
internal fun withinLocalName(meters: Double) = meters in 0.0..2000.0

private fun String?.clean() = this?.trim()?.takeIf { it.isNotEmpty() && it.none(Char::isISOControl) }
private fun JSONObject.text(key: String) = (opt(key) as? String).clean()

private fun areaName(city: String, area: String?): String? = area.clean()
    ?.takeUnless { it.equals(city, true) || it.all(Char::isDigit) }
    ?.let { "$city, $it" }

internal fun androidPlace(street: String?, number: String?, locality: String?, district: String?, meters: Double?): String? {
    val city = locality.clean()?.takeUnless { it.all(Char::isDigit) } ?: return null
    val road = street.clean()
    val house = number.clean()
    if (meters != null && withinAddress(meters) && road != null && house != null && house.any(Char::isDigit)) {
        return "$road $house, $city"
    }
    return areaName(city, district)
}

private fun JSONObject.street(language: String): String? {
    // Yhdellä rakennuksella voi olla monta katua kahdella kielellä. Ryhmän avaimet ovat litteitä.
    val groups = keys().asSequence().filter { it.startsWith("osoite.Osoite") && it.endsWith(".katunimi") }
        .map { it.removeSuffix(".katunimi") }.sortedBy { it.substringAfter('#', "1").toIntOrNull() ?: Int.MAX_VALUE }
    var fallback: String? = null
    for (group in groups) {
        val road = text("$group.katunimi") ?: continue
        val house = text("$group.katunumero")?.takeIf { it.any(Char::isDigit) } ?: continue
        val address = "$road $house"
        if (text("$group.kieli") == language) return address
        if (fallback == null) fallback = address
    }
    return fallback
}

private fun JSONObject.localName(language: String, city: String): String? {
    val cities = listOfNotNull(city, text("kuntanimiFin"), text("kuntanimiSwe"))
    fun area(spelling: String?) = areaName(city, spelling?.takeUnless { name ->
        cities.any { it.equals(name, ignoreCase = true) }
    })
    val names = optJSONArray("name")
    var fallback: String? = null
    if (names != null) for (i in 0 until names.length()) {
        val row = names.optJSONObject(i) ?: continue
        val place = area(row.text("spelling")) ?: continue
        if (row.text("language") == language) return place
        if (fallback == null) fallback = place
    }
    // Otsikossa kunta voi toistua sulkeissa, vaikka alueen nimeä ei ole.
    return fallback ?: area(text("name"))
}

internal fun mmlName(root: JSONObject, key: PlaceKey, lang: String, source: String): String? {
    val features = root.getJSONArray("features")
    val language = if (lang == "sv") "swe" else "fin"
    var best = Double.POSITIVE_INFINITY
    var hasSettlement = false
    var result: String? = null
    for (i in 0 until features.length()) {
        val feature = features.optJSONObject(i) ?: continue
        val p = feature.optJSONObject("properties") ?: continue
        if (p.text("source") != source) continue
        val geometry = feature.optJSONObject("geometry") ?: continue
        if (geometry.text("type") != "Point") continue
        val coords = geometry.optJSONArray("coordinates") ?: continue
        val lat = coords.optDouble(1)
        val lon = coords.optDouble(0)
        if (lat !in -90.0..90.0 || lon !in -180.0..180.0) continue
        // distance-kentän yksikkö riippuu aineistosta.
        val meters = TripCalculator.haversineM(key.lat, key.lon, lat, lon)
        val settlement = source == "geographic-names" && p.optInt("placeTypeGroup") in 301..302
        if (hasSettlement && !settlement) continue
        if (settlement == hasSettlement && meters >= best) continue
        val city = p.text(if (lang == "sv") "kuntanimiSwe" else "kuntanimiFin")
            ?: p.text("label:municipality") ?: p.text("kuntanimiFin") ?: continue
        if (city.all(Char::isDigit)) continue
        val name = if (source == "addresses") {
            if (!withinAddress(meters)) continue
            val street = p.street(language) ?: continue
            "$street, $city"
        } else {
            if (!withinLocalName(meters)) continue
            p.localName(language, city) ?: continue
        }
        hasSettlement = settlement
        best = meters
        result = name
    }
    return result
}

/** Ilman yhteyttä ohitettu piste voidaan hakea vielä samalla avauksella. */
internal sealed interface PlaceLookup {
    data object Offline : PlaceLookup
    data class Done(val place: RoutePlace?) : PlaceLookup
}

internal class HistoryPlaceResolver(private val clock: () -> Long = SystemClock::elapsedRealtime) {
    @Volatile private var skipUntil = 0L

    suspend fun lookup(key: PlaceKey, lang: String, mml: suspend (String) -> JSONObject?,
                       online: () -> Boolean = { true }, android: suspend () -> String?): PlaceLookup {
        fun place(name: String, source: String) = PlaceLookup.Done(RoutePlace(key, name, source, System.currentTimeMillis()))
        for (source in listOf("addresses", "geographic-names")) {
            currentCoroutineContext().ensureActive()
            if (!online()) return PlaceLookup.Offline
            if (clock() < skipUntil) break
            try {
                val root = mml(source) ?: continue
                val meta = root.optJSONObject("geocoding")
                val status = meta?.optJSONObject("sources")?.optJSONObject(source)?.text("status")
                if (status != null && status != "success") throw JSONException("Invalid source status")
                mmlName(root, key, lang, source)?.let { return place(it, source) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                // Yhteys voi kadota kesken kutsun. Pelkkä yhteysvirhe ei kerro palvelun tilasta.
                if (!online()) return PlaceLookup.Offline
                if (e is MmlHttpException || e is JSONException || e is SocketTimeoutException) {
                    skipUntil = clock() + 600_000L
                }
                break
            }
        }
        currentCoroutineContext().ensureActive()
        if (!online()) return PlaceLookup.Offline
        try {
            android()?.let { return place(it, "android") }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Myös varahaun aikana menetetty yhteys jättää pisteen jonoon seuraavaa avausta varten.
        }
        return if (online()) PlaceLookup.Done(null) else PlaceLookup.Offline
    }
}

internal data class PlaceRequest(val trip: TripEntity, val key: PlaceKey)

/** Kaikilla avoimilla historiasivuilla on yhteinen raja. Vain samanaikaiset kyselyt yhdistetään. */
internal class PlaceQueue {
    private val slots = Semaphore(2)
    private val active = mutableMapOf<Pair<PlaceKey, String>, CompletableDeferred<PlaceLookup>>()

    suspend fun resolve(key: PlaceKey, lang: String, lookup: suspend (PlaceKey, String) -> PlaceLookup): PlaceLookup {
        val id = key to lang
        val pending = CompletableDeferred<PlaceLookup>()
        val request = synchronized(active) { active.getOrPut(id) { pending } }
        if (request !== pending) {
            try {
                return request.await()
            } catch (e: CancellationException) {
                currentCoroutineContext().ensureActive()
                // Edellinen sivu suljettiin. Sen peruutus ei peru uuden sivun hakua.
                return resolve(key, lang, lookup)
            }
        }
        try {
            return slots.withPermit { lookup(key, lang) }.also { pending.complete(it) }
        } finally {
            synchronized(active) { active.remove(id) }
            pending.cancel()
        }
    }
}

/** Avauksen elinikäinen yritysjoukko. Päivän kaikkia pisteitä ei jonoteta erillisinä töinä. */
internal class PlaceVisit(saved: Map<String, Any?> = emptyMap()) {
    private val attempted = mutableSetOf<Pair<String, PlaceKey>>().apply {
        for ((trip, value) in saved) {
            val coords = value as IntArray
            for (i in coords.indices step 2) add(trip to PlaceKey(coords[i], coords[i + 1]))
        }
    }

    // Kääntö ei aloita epäonnistuneita hakuja uudelleen. Onnistumiset säilyvät tietokannassa.
    fun snapshot() = synchronized(attempted) {
        attempted.groupBy({ it.first }, { it.second }).mapValues { (_, keys) ->
            IntArray(keys.size * 2) { if (it % 2 == 0) keys[it / 2].latE6 else keys[it / 2].lonE6 }
        }
    }

    suspend fun fetch(queue: PlaceQueue, requests: List<PlaceRequest>, lang: String,
                      exists: (PlaceRequest) -> Boolean, lookup: suspend (PlaceKey, String) -> PlaceLookup,
                      save: (TripEntity, RoutePlace) -> Unit) = coroutineScope {
        val groups = requests.distinctBy { it.trip.id to it.key }.groupBy { it.key }.values.toList()
        val next = AtomicInteger()
        repeat(minOf(2, groups.size)) {
            launch {
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val group = groups.getOrNull(next.getAndIncrement()) ?: break
                    val work = group.filter {
                        synchronized(attempted) { (it.trip.id to it.key) !in attempted } && !exists(it)
                    }
                    if (work.isEmpty()) continue
                    val result = queue.resolve(work.first().key, lang, lookup)
                    if (result !is PlaceLookup.Done) break
                    for (request in work) {
                        currentCoroutineContext().ensureActive()
                        synchronized(attempted) { attempted.add(request.trip.id to request.key) }
                        result.place?.let { save(request.trip, it) }
                    }
                }
            }
        }
    }
}
