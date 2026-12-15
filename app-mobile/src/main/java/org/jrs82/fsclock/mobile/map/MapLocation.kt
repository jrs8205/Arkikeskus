package org.jrs82.fsclock.mobile.map

import org.jrs82.fsclock.mobile.gps.GpsFix
import org.jrs82.fsclock.mobile.gps.GpsReading
import org.jrs82.fsclock.mobile.gps.GpsReadout
import kotlin.math.cos
import kotlin.math.log2

internal const val APPROXIMATE_MAX_AGE_MS = 120_000L

/** Vain kartan näyttötieto. Matkalaskuri vastaanottaa edelleen yksinomaan GpsFix-mittauksia. */
internal sealed interface MapLocation {
    data class Gps(val fix: GpsFix) : MapLocation
    data class Approximate(val lat: Double, val lon: Double, val accuracyM: Float, val rtMs: Long) : MapLocation
}

internal fun selectMapLocation(reading: GpsReading, approximate: MapLocation.Approximate?, nowRtMs: Long): MapLocation? {
    val fix = reading.fix
    if (fix != null && GpsReadout.hasFreshFix(reading, nowRtMs) &&
        fix.lat in -90.0..90.0 && fix.lon in -180.0..180.0) return MapLocation.Gps(fix)
    // Lähde on tarkistanut mittausajan vastaanottohetkellä. Näytön sekuntitikki voi olla sitä jäljessä.
    return approximate?.takeIf { nowRtMs - it.rtMs <= APPROXIMATE_MAX_AGE_MS }
}

/** Web Mercatorin 512 dp:n maailmankartta zoomilla 0. Jätä ympyrän ympärille 10 % tilaa. */
internal fun MapLocation.Approximate.zoomToFit(shortSideDp: Double): Double {
    val metersPerDpAtZero = 40_075_016.7 * cos(Math.toRadians(lat.coerceIn(-85.0511, 85.0511))) / 512
    return log2(shortSideDp * 0.9 * metersPerDpAtZero / (2.0 * accuracyM)).coerceIn(0.0, 15.0)
}
