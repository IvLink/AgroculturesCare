package link.agroculturescare.domain.usecase

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.test.runTest
import link.agroculturescare.core.error.BusinessException
import link.agroculturescare.domain.exception.PermissionExceptionsResolver
import link.agroculturescare.permissions.model.*
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.*

internal class RequestCameraPermissionUseCaseTest {
    private val provider = RecordingPermissionProvider()
    private val useCase = RequestCameraPermissionUseCase(provider, EmptyCoroutineContext, PermissionExceptionsResolver())

    @Test
    fun `when camera already granted then exact current result returns without platform request`() = runTest {
        val granted = PermissionResult(PermissionStatus.GRANTED)
        provider.statuses[PermissionKind.CAMERA] = granted
        assertEquals(granted, useCase.execute(Unit).getOrThrow())
        assertEquals(listOf(PermissionKind.CAMERA), provider.checks)
        assertEquals(emptyList(), provider.requests)
    }

    @Test
    fun `when camera is not granted then all denial states request only camera and retain exact platform result`() = runTest {
        val initialStates = listOf(PermissionStatus.DENIED, PermissionStatus.PERMANENTLY_DENIED, PermissionStatus.UNAVAILABLE)
        val results = listOf(PermissionStatus.GRANTED, PermissionStatus.DENIED, PermissionStatus.PERMANENTLY_DENIED, PermissionStatus.UNAVAILABLE)
        initialStates.forEach { initial ->
            results.forEach { status ->
                provider.statuses[PermissionKind.CAMERA] = PermissionResult(initial)
                val expected = PermissionResult(status)
                provider.requestBehavior = { expected }
                assertEquals(expected, useCase.execute(Unit).getOrThrow())
            }
        }
        assertEquals(List(12) { PermissionKind.CAMERA }, provider.checks)
        assertEquals(List(12) { PermissionKind.CAMERA }, provider.requests)
    }

    @Test
    fun `when camera check is cancelled then same cancellation propagates and platform request is skipped`() = runTest {
        val cancellation = CancellationException("camera check cancelled")
        provider.checkFailure = cancellation
        assertFailureOrigin(cancellation, assertFailsWith<CancellationException> { useCase.execute(Unit) })
        assertEquals(listOf(PermissionKind.CAMERA), provider.checks)
        assertEquals(emptyList(), provider.requests)
    }

    @Test
    fun `when camera request is cancelled then same cancellation propagates rather than business failure`() = runTest {
        val cancellation = CancellationException("camera dialog cancelled")
        provider.requestBehavior = { throw cancellation }
        assertFailureOrigin(cancellation, assertFailsWith<CancellationException> { useCase.execute(Unit) })
        assertEquals(listOf(PermissionKind.CAMERA), provider.checks)
        assertEquals(listOf(PermissionKind.CAMERA), provider.requests)
    }

    @Test
    fun `when caller cancels suspended camera request then coroutine exits without publishing a Result`() = runTest {
        val entered = CompletableDeferred<Unit>()
        val reply = CompletableDeferred<PermissionResult>()
        var returned = false
        provider.requestBehavior = { entered.complete(Unit); reply.await() }
        val requesting = async { useCase.execute(Unit).also { returned = true } }
        entered.await()
        requesting.cancelAndJoin()
        assertFalse(returned)
        assertTrue(requesting.isCancelled)
        assertFalse(reply.isCancelled, "Caller cancellation must not own the platform reply")
        assertEquals(listOf(PermissionKind.CAMERA), provider.requests)
        reply.cancel()
    }

    @Test
    fun `when platform request fails then Result warning retains cause instead of becoming denial`() = runTest {
        val failure = IllegalStateException("no attached launcher")
        provider.requestBehavior = { throw failure }
        val warning = assertIs<BusinessException.WarningException>(useCase.execute(Unit).exceptionOrNull())
        assertFailureOrigin(failure, warning.cause)
        assertEquals(listOf(PermissionKind.CAMERA), provider.checks)
        assertEquals(listOf(PermissionKind.CAMERA), provider.requests)
    }
}
