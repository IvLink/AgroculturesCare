package link.agroculturescare.domain.usecase

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import link.agroculturescare.core.error.*
import link.agroculturescare.data.remote.SiteAccessNetworkSource
import link.agroculturescare.data.repository.*
import link.agroculturescare.domain.SiteAccessEvents
import link.agroculturescare.domain.SiteAccessCredentialProviderImpl
import link.agroculturescare.greenhouse.model.*
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.*

internal class PairSiteAccessUseCaseTest {
    private val local = SiteAccessFixture()
    private val resolver = DefaultExceptionsResolver()
    private var remoteFailure: Exception? = null
    private var events = 0
    private val remoteCalls = mutableListOf<Pair<String, String>>()
    private val remote = object : SiteAccessNetworkSource {
        override suspend fun pair(code: String, installationId: String): SiteAccessBinding {
            remoteCalls += code to installationId
            remoteFailure?.let { throw it }
            return local.initial
        }
    }
    private val useCase = PairSiteAccessUseCase(SiteAccessLocalRepository(local), SiteAccessRepository(remote),
        SiteAccessEvents { events++; assertEquals(local.initial, local.binding) }, EmptyCoroutineContext, resolver)

    @Test
    fun `when normalized code pairs then access persists before scheduling without Firebase or permission`() = runTest {
        assertEquals(Unit, useCase.execute("  abcd2345  ").getOrThrow())
        assertEquals(listOf("ABCD2345" to "qa-installation"), remoteCalls)
        assertEquals(listOf("identity", "save"), local.calls)
        assertEquals(local.initial, local.binding)
        assertEquals(1, events)
        assertTrue(GetSiteAccessStatusUseCase(SiteAccessLocalRepository(local), EmptyCoroutineContext, resolver).execute(Unit).getOrThrow())
    }
    @Test
    fun `when code is invalid then no identity network storage or events occur`() = runTest {
        for (code in listOf("", "12345678", "ABCD234", "ABCD23456")) {
            val failure = assertIs<BusinessException.WarningException>(useCase.execute(code).exceptionOrNull())
            assertEquals(SiteAccessErrorKeys.CODE, failure.key)
        }
        assertEquals(emptyList(), remoteCalls)
        assertEquals(emptyList(), local.calls)
        assertNull(local.binding); assertEquals(0, events)
    }
    @Test
    fun `when remote fails then prior binding is not overwritten and no event occurs`() = runTest {
        local.binding = local.initial.copy(credential = "prior")
        remoteFailure = BusinessException.WarningException(null, key = ErrorKeys.CONNECTION)
        assertEquals(ErrorKeys.CONNECTION, assertIs<BusinessException>(useCase.execute("ABCD2345").exceptionOrNull()).key)
        assertEquals(local.initial.copy(credential = "prior"), local.binding)
        assertEquals(listOf("identity"), local.calls); assertEquals(0, events)
    }
    @Test
    fun `when storage fails then scheduling cannot claim successful enrollment`() = runTest {
        local.saveFailure = IllegalStateException("storage unavailable")
        assertIs<BusinessException>(useCase.execute("ABCD2345").exceptionOrNull())
        assertNull(local.binding); assertEquals(0, events)
        assertEquals(listOf("identity", "save"), local.calls)
    }
    @Test
    fun `when pairing is cancelled then cancellation propagates with no save or event`() = runTest {
        remoteFailure = CancellationException("cancel")
        assertFailsWith<CancellationException> { useCase.execute("ABCD2345") }
        assertEquals(listOf("identity"), local.calls); assertNull(local.binding); assertEquals(0, events)
    }
    @Test
    fun `when access is missing or rejected then provider fails closed without clearing a newer binding`() = runTest {
        val provider = SiteAccessCredentialProviderImpl(local)
        assertEquals(SiteAccessErrorKeys.REQUIRED, assertFailsWith<BusinessException> { provider.credential() }.key)
        local.binding = local.initial
        assertEquals(local.initial.credential, provider.credential())
        provider.rejected("older")
        assertEquals(local.initial, local.binding)
        provider.rejected(local.initial.credential)
        assertNull(local.binding)
        assertFalse(GetSiteAccessStatusUseCase(SiteAccessLocalRepository(local), EmptyCoroutineContext, resolver).execute(Unit).getOrThrow())
    }
}
