package link.agroculturescare.domain.usecase

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import link.agroculturescare.domain.exception.PermissionExceptionsResolver
import link.agroculturescare.permissions.model.*
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.*

internal class RequestLocationPermissionUseCaseTest {
    private val provider = RecordingPermissionProvider()
    private val useCase = RequestLocationPermissionUseCase(provider, EmptyCoroutineContext, PermissionExceptionsResolver())

    @Test
    fun `when approximate location already granted then it is accepted without precision upgrade request`() = runTest {
        val approximate = PermissionResult(PermissionStatus.GRANTED, LocationPermissionAccuracy.APPROXIMATE)
        provider.statuses[PermissionKind.LOCATION] = approximate
        assertEquals(approximate, useCase.execute(Unit).getOrThrow())
        assertEquals(listOf(PermissionKind.LOCATION), provider.checks)
        assertEquals(emptyList(), provider.requests)
    }

    @Test
    fun `when precise location already granted then exact precision is retained without request`() = runTest {
        val precise = PermissionResult(PermissionStatus.GRANTED, LocationPermissionAccuracy.PRECISE)
        provider.statuses[PermissionKind.LOCATION] = precise
        assertEquals(precise, useCase.execute(Unit).getOrThrow())
        assertEquals(listOf(PermissionKind.LOCATION), provider.checks)
        assertEquals(emptyList(), provider.requests)
    }

    @Test
    fun `when location not granted then all denial states request only location and accept partial grant`() = runTest {
        listOf(PermissionStatus.DENIED, PermissionStatus.PERMANENTLY_DENIED, PermissionStatus.UNAVAILABLE).forEach { status ->
            provider.statuses[PermissionKind.LOCATION] = PermissionResult(status)
            val approximate = PermissionResult(PermissionStatus.GRANTED, LocationPermissionAccuracy.APPROXIMATE)
            provider.requestBehavior = { approximate }
            assertEquals(approximate, useCase.execute(Unit).getOrThrow())
        }
        assertEquals(List(3) { PermissionKind.LOCATION }, provider.checks)
        assertEquals(List(3) { PermissionKind.LOCATION }, provider.requests)
    }

    @Test
    fun `when requested location remains denied or unavailable then exact status is returned not promoted to grant`() = runTest {
        listOf(PermissionStatus.DENIED, PermissionStatus.PERMANENTLY_DENIED, PermissionStatus.UNAVAILABLE).forEach { status ->
            val expected = PermissionResult(status)
            provider.requestBehavior = { expected }
            assertEquals(expected, useCase.execute(Unit).getOrThrow())
        }
        assertEquals(List(3) { PermissionKind.LOCATION }, provider.checks)
        assertEquals(List(3) { PermissionKind.LOCATION }, provider.requests)
    }

    @Test
    fun `when location check is cancelled then same cancellation propagates and request is skipped`() = runTest {
        val cancellation = CancellationException("location check cancelled")
        provider.checkFailure = cancellation
        assertFailureOrigin(cancellation, assertFailsWith<CancellationException> { useCase.execute(Unit) })
        assertEquals(listOf(PermissionKind.LOCATION), provider.checks)
        assertEquals(emptyList(), provider.requests)
    }

    @Test
    fun `when location request is cancelled then BaseUseCase propagates same cancellation`() = runTest {
        val cancellation = CancellationException("location dialog cancelled")
        provider.requestBehavior = { throw cancellation }
        assertFailureOrigin(cancellation, assertFailsWith<CancellationException> { useCase.execute(Unit) })
        assertEquals(listOf(PermissionKind.LOCATION), provider.checks)
        assertEquals(listOf(PermissionKind.LOCATION), provider.requests)
    }
}
