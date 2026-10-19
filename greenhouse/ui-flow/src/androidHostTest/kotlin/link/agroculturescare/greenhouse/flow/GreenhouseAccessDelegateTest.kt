package link.agroculturescare.greenhouse.flow

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.runCurrent
import link.agroculturescare.core.error.*
import link.agroculturescare.core.usecase.UseCase
import link.agroculturescare.greenhouse.model.SiteAccessUseCases
import kotlin.test.*

@OptIn(ExperimentalCoroutinesApi::class)
internal class GreenhouseAccessDelegateTest {
    private val state = MutableStateFlow(GreenhouseViewState(hasAccessEnrollment=true))
    private var authorized = false
    private var authorizedEvents = 0
    private val calls = mutableListOf<String>()
    private var result: Result<Unit> = Result.success(Unit)
    private var gate: CompletableDeferred<Unit>? = null
    private val useCases = object : SiteAccessUseCases {
        override val status = object : UseCase<Unit, Boolean> {
            override suspend fun execute(param: Unit) = Result.success(authorized)
        }
        override val pair = object : UseCase<String, Unit> {
            override suspend fun execute(param: String): Result<Unit> {
                calls += param; gate?.await()
                if (result.isSuccess) authorized = true
                return result
            }
        }
    }
    @Test
    fun `when initialized then status alone never enrolls and explicit pairing needs no push action`() = runTest {
        val delegate = GreenhouseAccessDelegate(state, backgroundScope, useCases, SiteAccessUiMapperImpl()) { authorizedEvents++ }
        delegate.onStatusRefresh(); runCurrent()
        assertFalse(state.value.siteAuthorized); assertEquals(emptyList(), calls)
        delegate.onCodeChanged("ab!cd2345")
        assertEquals("ABCD2345", state.value.accessCode)
        gate = CompletableDeferred()
        delegate.onPair(); delegate.onPair(); runCurrent()
        assertTrue(state.value.isAccessBusy); assertEquals("", state.value.accessCode)
        assertEquals(listOf("ABCD2345"), calls)
        delegate.onCodeChanged("ZZZZ2345"); assertEquals("", state.value.accessCode)
        gate!!.complete(Unit); runCurrent()
        assertTrue(state.value.siteAuthorized); assertFalse(state.value.isAccessBusy)
        assertNull(state.value.accessError); assertNull(state.value.pushStatus)
        assertEquals(1, authorizedEvents)
        delegate.onPair(); runCurrent(); assertEquals(1, calls.size)
        authorized = false; delegate.onStatusRefresh(); runCurrent()
        assertFalse(state.value.siteAuthorized)
    }
    @Test
    fun `when pairing fails offline then no authorization callback or push consent is fabricated`() = runTest {
        val delegate = GreenhouseAccessDelegate(state, backgroundScope, useCases, SiteAccessUiMapperImpl()) { authorizedEvents++ }
        result = Result.failure(BusinessException.WarningException(null, key=ErrorKeys.CONNECTION))
        delegate.onCodeChanged("ABCD2345"); delegate.onPair(); runCurrent()
        assertEquals(listOf("ABCD2345"), calls)
        assertFalse(state.value.siteAuthorized); assertFalse(state.value.isAccessBusy)
        assertEquals(SiteAccessUIError.CONNECTION, state.value.accessError)
        assertEquals(0, authorizedEvents); assertEquals("", state.value.accessCode)
        delegate.onCodeChanged("WXYZ2345"); assertNull(state.value.accessError)
    }
}
