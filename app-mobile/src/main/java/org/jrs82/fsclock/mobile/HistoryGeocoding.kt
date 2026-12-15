package org.jrs82.fsclock.mobile

import android.content.Context
import android.location.Address
import android.location.Geocoder
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.jrs82.fsclock.mobile.gps.*
import java.util.Locale
import kotlin.coroutines.resume

internal class MmlHttpException(status: Int) : java.io.IOException("MML HTTP $status")

internal object HistoryGeocoding {
    val queue = PlaceQueue()
    private val resolver = HistoryPlaceResolver()
    private val legacy = TimedBlockingCall("HistoryGeocoder")
    private val legacyLock = Mutex()
    private const val TIMEOUT_MS = 8000L

    private fun online(context: Context): Boolean {
        val manager = context.getSystemService(ConnectivityManager::class.java) ?: return false
        val caps = try {
            manager.getNetworkCapabilities(manager.activeNetwork ?: return false) ?: return false
        } catch (_: SecurityException) {
            return false
        }
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }

    suspend fun find(context: Context, key: PlaceKey, lang: String) = withContext(Dispatchers.IO) {
        resolver.lookup(key, lang,
            mml = { source -> MmlGeocodingClient.reverseHistory(key.lat, key.lon, lang, source) },
            online = { online(context) },
            android = { fromDevice(context.applicationContext, key, lang) })
    }

    private suspend fun fromDevice(context: Context, key: PlaceKey, lang: String): String? {
        if (!Geocoder.isPresent()) return null
        val service = Geocoder(context, Locale.forLanguageTag(lang))
        val address = if (Build.VERSION.SDK_INT >= 33) {
            withTimeoutOrNull(TIMEOUT_MS) {
                suspendCancellableCoroutine<Address?> { cont ->
                    service.getFromLocation(key.lat, key.lon, 1, object : Geocoder.GeocodeListener {
                        override fun onGeocode(addresses: MutableList<Address>) {
                            if (cont.isActive) cont.resume(addresses.firstOrNull())
                        }

                        override fun onError(errorMessage: String?) {
                            if (cont.isActive) cont.resume(null)
                        }
                    })
                }
            }
        } else {
            legacyLock.withLock {
                legacy.runWithTimeout(TIMEOUT_MS) {
                    @Suppress("DEPRECATION")
                    service.getFromLocation(key.lat, key.lon, 1)?.firstOrNull()
                }
            }
        } ?: return null
        val distance = if (address.hasLatitude() && address.hasLongitude()) {
            TripCalculator.haversineM(key.lat, key.lon, address.latitude, address.longitude)
        } else null
        return androidPlace(address.thoroughfare, address.subThoroughfare,
            address.locality?.takeIf { it.isNotBlank() } ?: address.subAdminArea, address.subLocality, distance)
    }
}
