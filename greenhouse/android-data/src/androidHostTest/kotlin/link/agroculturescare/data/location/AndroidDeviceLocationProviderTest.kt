package link.agroculturescare.data.location

import android.Manifest
import android.app.Application
import android.content.Context
import android.location.Location
import android.location.LocationManager
import android.os.SystemClock
import java.time.Duration
import kotlinx.coroutines.runBlocking
import link.agroculturescare.greenhouse.model.WeatherLocation
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSystemClock

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
internal class AndroidDeviceLocationProviderTest {
    @Test
    fun noPermissionRejectsDeviceLookup() = runBlocking {
        val application = RuntimeEnvironment.getApplication() as Application
        shadowOf(application).denyPermissions(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION)
        val failure = runCatching { AndroidDeviceLocationProvider(application).current() }.exceptionOrNull()
        assertTrue(failure is IllegalStateException)
        assertEquals("Location permission not granted", failure!!.message)
    }

    @Test
    fun disabledProvidersReturnUnavailableInsteadOfHardcodedCoordinates() = runBlocking {
        val application = RuntimeEnvironment.getApplication() as Application
        shadowOf(application).grantPermissions(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION)
        val manager = application.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        shadowOf(manager).setProviderEnabled(LocationManager.NETWORK_PROVIDER, false)
        shadowOf(manager).setProviderEnabled(LocationManager.GPS_PROVIDER, false)
        val failure = runCatching { AndroidDeviceLocationProvider(application).current() }.exceptionOrNull()
        assertTrue(failure is IllegalStateException)
        assertEquals("Location services disabled", failure!!.message)
    }

    @Test
    fun approximatePermissionUsesNetworkAndDoesNotReadNewerGpsCoordinates() = runBlocking {
        val application = RuntimeEnvironment.getApplication() as Application
        shadowOf(application).grantPermissions(Manifest.permission.ACCESS_COARSE_LOCATION)
        shadowOf(application).denyPermissions(Manifest.permission.ACCESS_FINE_LOCATION)
        val manager = application.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        shadowOf(manager).setProviderEnabled(LocationManager.NETWORK_PROVIDER, true)
        shadowOf(manager).setProviderEnabled(LocationManager.GPS_PROVIDER, true)
        ShadowSystemClock.advanceBy(Duration.ofMinutes(5))
        shadowOf(manager).setLastKnownLocation(LocationManager.NETWORK_PROVIDER, location(LocationManager.NETWORK_PROVIDER, 12.3, 45.6, 30_000_000_000L))
        shadowOf(manager).setLastKnownLocation(LocationManager.GPS_PROVIDER, location(LocationManager.GPS_PROVIDER, -23.4, 67.8, 0L))
        assertEquals(WeatherLocation(12.3, 45.6), AndroidDeviceLocationProvider(application).current())
    }

    @Test
    fun exact120secondMonotonicBoundaryIsAcceptedAndFutureTimestampIsRejected() = runBlocking {
        val application = RuntimeEnvironment.getApplication() as Application
        shadowOf(application).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION)
        val manager = application.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        shadowOf(manager).setProviderEnabled(LocationManager.NETWORK_PROVIDER, true)
        shadowOf(manager).setProviderEnabled(LocationManager.GPS_PROVIDER, true)
        ShadowSystemClock.advanceBy(Duration.ofMinutes(5))
        shadowOf(manager).setLastKnownLocation(LocationManager.NETWORK_PROVIDER, location(LocationManager.NETWORK_PROVIDER, 12.3, 45.6, 120_000_000_000L))
        shadowOf(manager).setLastKnownLocation(LocationManager.GPS_PROVIDER, location(LocationManager.GPS_PROVIDER, -23.4, 67.8, -1_000_000L))
        assertEquals(WeatherLocation(12.3, 45.6), AndroidDeviceLocationProvider(application).current())
    }

    @Test
    fun approximatePermissionAcceptsThrottledNetworkFixUpTo15MinutesOld() = runBlocking {
        val application = RuntimeEnvironment.getApplication() as Application
        shadowOf(application).grantPermissions(Manifest.permission.ACCESS_COARSE_LOCATION)
        shadowOf(application).denyPermissions(Manifest.permission.ACCESS_FINE_LOCATION)
        val manager = application.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        shadowOf(manager).setProviderEnabled(LocationManager.NETWORK_PROVIDER, true)
        shadowOf(manager).setProviderEnabled(LocationManager.GPS_PROVIDER, false)
        ShadowSystemClock.advanceBy(Duration.ofMinutes(20))
        val provider = AndroidDeviceLocationProvider(application)

        shadowOf(manager).setLastKnownLocation(LocationManager.NETWORK_PROVIDER,
            location(LocationManager.NETWORK_PROVIDER, 12.3, 45.6, 300_000_000_000L))
        assertEquals(WeatherLocation(12.3, 45.6), provider.current())
        shadowOf(manager).setLastKnownLocation(LocationManager.NETWORK_PROVIDER,
            location(LocationManager.NETWORK_PROVIDER, 23.4, 56.7, 900_000_000_000L))
        assertEquals(WeatherLocation(23.4, 56.7), provider.current())
    }

    private fun location(provider: String, latitude: Double, longitude: Double, ageNanos: Long) = Location(provider).apply {
        this.latitude = latitude; this.longitude = longitude
        elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos() - ageNanos
        time = 1L // Deliberately irrelevant wall time: acceptance must use monotonic age.
    }
}
