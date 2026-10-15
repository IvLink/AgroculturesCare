package link.agroculturescare.greenhouse.flow

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.runCurrent
import link.agroculturescare.core.error.BusinessException
import link.agroculturescare.core.error.ErrorKeys
import link.agroculturescare.core.usecase.UseCase
import link.agroculturescare.greenhouse.model.*
import kotlin.test.*

@OptIn(ExperimentalCoroutinesApi::class)
internal class GreenhousePushDelegateTest {
    private var status = PushStatus(true, false, false, true, false)
    private val calls = mutableListOf<String>()
    private val useCases = object : GreenhousePushUseCases {
        override val status = object : UseCase<Unit, PushStatus> { override suspend fun execute(param: Unit) = Result.success(this@GreenhousePushDelegateTest.status) }
        override val enable = object : UseCase<String, PushStatus> {
            override suspend fun execute(param: String): Result<PushStatus> {
                calls += "enable:$param"
                this@GreenhousePushDelegateTest.status = PushStatus(true,true,true,true,false)
                return Result.success(this@GreenhousePushDelegateTest.status)
            }
        }
        override val disable = object : UseCase<Unit, PushStatus> {
            override suspend fun execute(param: Unit): Result<PushStatus> {
                calls += "disable"
                this@GreenhousePushDelegateTest.status = PushStatus(true,true,false,true,true)
                return Result.failure(BusinessException.WarningException(null, key = ErrorKeys.CONNECTION))
            }
        }
        override val sync = status
    }
    @Test
    fun `when initial permission grants then status reads but explicit optin alone can enable`() = runTest {
        val state = MutableStateFlow(GreenhouseViewState())
        val delegate = GreenhousePushDelegate(state, backgroundScope, useCases, PushUiMapperImpl())
        delegate.onPermissionResult(true); runCurrent()
        assertEquals(emptyList(), calls)
        delegate.onCodeChanged("ab!cd2345")
        assertEquals("ABCD2345", state.value.pairingCode)
        assertTrue(delegate.onBeginPermissionRequest()); assertFalse(delegate.onBeginPermissionRequest())
        delegate.onPermissionResult(true); runCurrent()
        assertEquals(listOf("enable:ABCD2345"), calls)
        assertEquals(PushUIState(true,true,true,true,false), state.value.pushStatus)
        assertFalse(state.value.isPushBusy); assertEquals("", state.value.pairingCode)
    }
    @Test
    fun `when explicit notification permission is denied then no enrollment occurs`() = runTest {
        val state = MutableStateFlow(GreenhouseViewState())
        val delegate = GreenhousePushDelegate(state, backgroundScope, useCases, PushUiMapperImpl())
        assertTrue(delegate.onBeginPermissionRequest()); delegate.onPermissionResult(false); runCurrent()
        assertEquals(emptyList(), calls); assertEquals(PushUIError.PERMISSION, state.value.pushError)
        assertFalse(state.value.isPushBusy); assertFalse(state.value.pushAwaitingPermission)
    }
    @Test
    fun `when completed background optout is reread then pending state and obsolete error clear without enrollment`() = runTest {
        status = PushStatus(true,true,true,true,false)
        val state = MutableStateFlow(GreenhouseViewState())
        val delegate = GreenhousePushDelegate(state, backgroundScope, useCases, PushUiMapperImpl())
        delegate.onStatusRefresh(); runCurrent(); delegate.onDisable(); runCurrent()
        assertEquals(PushUIState(true,true,false,true,true), state.value.pushStatus)
        assertEquals(PushUIError.CONNECTION, state.value.pushError)
        status = PushStatus(true,true,false,true,false)
        delegate.onStatusRefresh(); runCurrent()
        assertEquals(PushUIState(true,true,false,true,false), state.value.pushStatus)
        assertNull(state.value.pushError)
        assertEquals(listOf("disable"), calls)
        assertFalse(state.value.isPushBusy)
    }
    @Test
    fun `when offline disable fails then reloaded local status remains disabled pending sync`() = runTest {
        status = PushStatus(true,true,true,true,false)
        val state = MutableStateFlow(GreenhouseViewState())
        val delegate = GreenhousePushDelegate(state, backgroundScope, useCases, PushUiMapperImpl())
        delegate.onStatusRefresh(); runCurrent(); delegate.onDisable(); runCurrent()
        assertEquals(listOf("disable"), calls)
        assertEquals(PushUIState(true,true,false,true,true), state.value.pushStatus)
        assertEquals(PushUIError.CONNECTION, state.value.pushError); assertFalse(state.value.isPushBusy)
    }
}
