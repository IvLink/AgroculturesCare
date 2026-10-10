package link.agroculturescare.domain.usecase

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.ExperimentalCoroutinesApi
import link.agroculturescare.core.error.DefaultExceptionsResolver
import link.agroculturescare.core.error.BusinessException
import link.agroculturescare.domain.CurrentWeatherLocationProvider
import link.agroculturescare.domain.DeviceLocationProvider
import link.agroculturescare.greenhouse.model.WeatherLocation
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.*

@OptIn(ExperimentalCoroutinesApi::class)
internal class ResolveWeatherLocationUseCaseTest {
    private val current = CurrentWeatherLocationProvider()
    private val old = WeatherLocation(12.3, 45.6)
    private val actual = WeatherLocation(-23.4, 67.8)
    private var calls = 0
    private var failure: Throwable? = null
    private var gate: CompletableDeferred<Unit>? = null
    private val loader = ResolveWeatherLocationUseCase(DeviceLocationProvider {
        calls++
        assertNull(current.current, "Old coordinates must clear before contacting the device")
        gate?.await()
        failure?.let { throw it }
        actual
    }, current, EmptyCoroutineContext, DefaultExceptionsResolver())

    @Test
    fun `when permission is denied then consent location clears without any device request`() = runTest {
        current.update(old)
        assertNull(loader.execute(false).getOrThrow())
        assertNull(current.current)
        assertEquals(0, calls)
    }

    @Test
    fun `when permission is granted then device coordinates replace old location exactly`() = runTest {
        current.update(old)
        assertEquals(actual, loader.execute(true).getOrThrow())
        assertEquals(actual, current.current)
        assertEquals(1, calls)
    }

    @Test
    fun `when device location fails then stale coordinates remain cleared and failure propagates`() = runTest {
        current.update(old)
        failure = IllegalStateException("fixture location unavailable")
        val result = assertIs<BusinessException.WarningException>(loader.execute(true).exceptionOrNull())
        assertEquals("fixture location unavailable", result.message)
        assertIs<IllegalStateException>(result.cause)
        assertNull(current.current)
        assertEquals(1, calls)
    }

    @Test
    fun `when location request is cancelled then late completion cannot restore cleared coordinates`() = runTest {
        current.update(old)
        gate = CompletableDeferred()
        val call = async { loader.execute(true) }
        runCurrent()
        assertEquals(1, calls); assertNull(current.current)
        call.cancelAndJoin()
        gate!!.complete(Unit)
        runCurrent()
        assertTrue(call.isCancelled)
        assertNull(current.current)
    }
}
