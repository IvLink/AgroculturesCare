package link.agroculturescare.domain.usecase

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import link.agroculturescare.core.error.BusinessException
import link.agroculturescare.domain.exception.PermissionExceptionsResolver
import link.agroculturescare.permissions.model.*
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.*

internal class CheckPermissionUseCaseTest {
    private val provider = RecordingPermissionProvider()
    private val useCase = CheckPermissionUseCase(provider, EmptyCoroutineContext, PermissionExceptionsResolver())

    @Test
    fun `when either kind is checked then exact result returns without platform request`() = runTest {
        val camera = PermissionResult(PermissionStatus.PERMANENTLY_DENIED)
        val location = PermissionResult(PermissionStatus.GRANTED, LocationPermissionAccuracy.PRECISE)
        provider.statuses[PermissionKind.CAMERA] = camera
        provider.statuses[PermissionKind.LOCATION] = location

        assertEquals(camera, useCase.execute(PermissionKind.CAMERA).getOrThrow())
        assertEquals(location, useCase.execute(PermissionKind.LOCATION).getOrThrow())
        assertEquals(listOf(PermissionKind.CAMERA, PermissionKind.LOCATION), provider.checks)
        assertEquals(emptyList(), provider.requests)
    }

    @Test
    fun `when check is cancelled then BaseUseCase propagates same cancellation instead of Result failure`() = runTest {
        val cancellation = CancellationException("check cancelled")
        provider.checkFailure = cancellation
        assertFailureOrigin(cancellation, assertFailsWith<CancellationException> { useCase.execute(PermissionKind.LOCATION) })
        assertEquals(listOf(PermissionKind.LOCATION), provider.checks)
        assertEquals(emptyList(), provider.requests)
    }

    @Test
    fun `when check has platform failure then warning retains original cause and no request occurs`() = runTest {
        val failure = IllegalStateException("host unavailable")
        provider.checkFailure = failure
        val warning = assertIs<BusinessException.WarningException>(useCase.execute(PermissionKind.CAMERA).exceptionOrNull())
        assertFailureOrigin(failure, warning.cause)
        assertEquals(failure.message, warning.message)
        assertEquals(listOf(PermissionKind.CAMERA), provider.checks)
        assertEquals(emptyList(), provider.requests)
    }
}
