package link.agroculturescare.domain.usecase

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import link.agroculturescare.domain.exception.PermissionExceptionsResolver
import link.agroculturescare.permissions.model.*
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.*

internal class RequestNotificationsPermissionUseCaseTest {
    private val provider = RecordingPermissionProvider()
    private val useCase = RequestNotificationsPermissionUseCase(provider,EmptyCoroutineContext,PermissionExceptionsResolver())
    @Test
    fun `when notification permission is granted then no dialog or settings request occurs`() = runTest {
        val expected = PermissionResult(PermissionStatus.GRANTED)
        provider.statuses[PermissionKind.NOTIFICATIONS] = expected
        assertEquals(expected,useCase.execute(Unit).getOrThrow())
        assertEquals(listOf(PermissionKind.NOTIFICATIONS),provider.checks)
        assertEquals(emptyList(),provider.requests)
    }
    @Test
    fun `when notifications are denied then explicit request targets only notifications and returns platform result`() = runTest {
        for(initial in listOf(PermissionStatus.DENIED,PermissionStatus.PERMANENTLY_DENIED)) {
            provider.statuses[PermissionKind.NOTIFICATIONS] = PermissionResult(initial)
            provider.requestBehavior = { PermissionResult(PermissionStatus.PERMANENTLY_DENIED) }
            assertEquals(PermissionResult(PermissionStatus.PERMANENTLY_DENIED),useCase.execute(Unit).getOrThrow())
        }
        assertEquals(List(2){PermissionKind.NOTIFICATIONS},provider.checks)
        assertEquals(List(2){PermissionKind.NOTIFICATIONS},provider.requests)
    }
    @Test
    fun `when notification request is cancelled then same cancellation propagates`() = runTest {
        val cancelled = CancellationException("notification dialog cancelled")
        provider.requestBehavior = { throw cancelled }
        assertFailureOrigin(cancelled,assertFailsWith<CancellationException>{useCase.execute(Unit)})
        assertEquals(listOf(PermissionKind.NOTIFICATIONS),provider.requests)
    }
}
