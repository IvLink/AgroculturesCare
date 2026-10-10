package link.agroculturescare.data.location

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.os.Looper
import android.os.SystemClock
import androidx.core.content.ContextCompat
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeout
import link.agroculturescare.domain.DeviceLocationProvider
import link.agroculturescare.greenhouse.model.WeatherLocation

class AndroidDeviceLocationProvider(context: Context) : DeviceLocationProvider {
    private val context = context.applicationContext

    override suspend fun current(): WeatherLocation {
        val fine = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val coarse = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        check(fine || coarse) { "Location permission not granted" }
        val manager = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        val providers = listOf(LocationManager.NETWORK_PROVIDER, LocationManager.GPS_PROVIDER)
            .filter { (fine || it != LocationManager.GPS_PROVIDER) && manager.isProviderEnabled(it) }
        check(providers.isNotEmpty()) { "Location services disabled" }
        // Coarse updates can be throttled for several minutes; weather does not require a GPS fix.
        val maximumAgeNanos = if (fine) 120_000_000_000L else 900_000_000_000L
        val recent = providers.mapNotNull { manager.getLastKnownLocation(it) }.filter {
            val age = SystemClock.elapsedRealtimeNanos() - it.elapsedRealtimeNanos
            age >= 0 && age <= maximumAgeNanos
        }.maxByOrNull { it.elapsedRealtimeNanos }
        val location = recent ?: withTimeout(20_000) {
            suspendCancellableCoroutine<Location> { continuation ->
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    val signal = CancellationSignal()
                    continuation.invokeOnCancellation { signal.cancel() }
                    manager.getCurrentLocation(providers.first(), signal, ContextCompat.getMainExecutor(context)) {
                        if (continuation.isActive) {
                            if (it == null) continuation.resumeWith(Result.failure(IllegalStateException("Location unavailable")))
                            else continuation.resumeWith(Result.success(it))
                        }
                    }
                } else {
                    val listener = object : LocationListener {
                        override fun onLocationChanged(location: Location) {
                            manager.removeUpdates(this)
                            if (continuation.isActive) continuation.resumeWith(Result.success(location))
                        }
                        override fun onProviderEnabled(provider: String) = Unit
                        override fun onProviderDisabled(provider: String) {
                            manager.removeUpdates(this)
                            if (continuation.isActive) continuation.resumeWith(Result.failure(IllegalStateException("Location services disabled")))
                        }
                        @Suppress("OVERRIDE_DEPRECATION")
                        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
                    }
                    continuation.invokeOnCancellation { manager.removeUpdates(listener) }
                    manager.requestLocationUpdates(providers.first(), 0L, 0f, listener, Looper.getMainLooper())
                }
            }
        }
        return WeatherLocation(location.latitude, location.longitude)
    }
}
