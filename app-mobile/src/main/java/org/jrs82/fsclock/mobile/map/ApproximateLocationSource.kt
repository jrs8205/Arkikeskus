package org.jrs82.fsclock.mobile.map

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.location.Location
import android.location.LocationManager
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import java.util.concurrent.atomic.AtomicBoolean

internal fun interface ApproximateLocationSource {
    /** Aloitus, päivitykset ja palautettu lopetustoiminto suoritetaan pääsäikeessä. */
    fun subscribe(context: Context, onLocation: (MapLocation.Approximate?) -> Unit): () -> Unit
}

internal val LocalApproximateLocationSource = staticCompositionLocalOf<ApproximateLocationSource> { FusedMapLocationSource }

private object FusedMapLocationSource : ApproximateLocationSource {
    private const val INTERVAL_MS = 10_000L
    private val logged = AtomicBoolean()

    private fun report(error: Exception) {
        if (logged.compareAndSet(false, true)) Log.w("DashboardMap", "Likimääräinen sijainti ei ole saatavilla", error)
    }

    @SuppressLint("MissingPermission") // Mittaristo avataan nykyisellä sijaintiluvalla. Lupa voi poistua kesken tilauksen.
    override fun subscribe(context: Context, onLocation: (MapLocation.Approximate?) -> Unit): () -> Unit {
        val manager = context.getSystemService(LocationManager::class.java) ?: return {}
        val client = try {
            LocationServices.getFusedLocationProviderClient(context)
        } catch (error: RuntimeException) {
            report(error)
            return {}
        }
        var active: LocationCallback? = null
        fun stop() {
            val previous = active ?: return
            active = null
            try {
                client.removeLocationUpdates(previous).addOnFailureListener(::report)
            } catch (error: RuntimeException) { report(error) }
        }
        fun update() {
            try {
                if (!LocationManagerCompat.isLocationEnabled(manager)) {
                    stop()
                    onLocation(null)
                    return
                }
                if (active != null) return
                val callback = object : LocationCallback() {
                    override fun onLocationResult(result: LocationResult) {
                        if (active === this) result.lastLocation?.asApproximate()?.let(onLocation)
                    }
                }
                active = callback
                client.lastLocation.addOnSuccessListener { cached ->
                    if (active === callback) cached?.asApproximate()?.let(onLocation)
                }.addOnFailureListener(::report)
                val request = LocationRequest.Builder(Priority.PRIORITY_BALANCED_POWER_ACCURACY, INTERVAL_MS)
                    .setMinUpdateIntervalMillis(INTERVAL_MS).setMaxUpdateAgeMillis(APPROXIMATE_MAX_AGE_MS).build()
                client.requestLocationUpdates(request, callback, Looper.getMainLooper()).addOnFailureListener { error ->
                    if (active === callback) {
                        stop()
                        onLocation(null)
                    }
                    report(error)
                }
            } catch (error: RuntimeException) {
                stop()
                onLocation(null)
                report(error)
            }
        }
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = update()
        }
        try {
            ContextCompat.registerReceiver(context, receiver, IntentFilter(LocationManager.MODE_CHANGED_ACTION),
                ContextCompat.RECEIVER_NOT_EXPORTED)
        } catch (error: RuntimeException) {
            report(error)
            return {}
        }
        update()
        return {
            context.unregisterReceiver(receiver)
            stop()
        }
    }
}

private fun Location.asApproximate(): MapLocation.Approximate? {
    val rtMs = elapsedRealtimeNanos / 1_000_000L
    if (latitude !in -90.0..90.0 || longitude !in -180.0..180.0 ||
        !hasAccuracy() || !accuracy.isFinite() || accuracy <= 0f ||
        elapsedRealtimeNanos <= 0 || SystemClock.elapsedRealtime() - rtMs !in 0..APPROXIMATE_MAX_AGE_MS) return null
    return MapLocation.Approximate(latitude, longitude, accuracy, rtMs)
}
