package link.agroculturescare.domain.usecase

import kotlinx.coroutines.test.runTest
import link.agroculturescare.core.error.*
import link.agroculturescare.greenhouse.model.*
import kotlin.test.*

internal class EnablePushUseCaseTest {
    @Test
    fun `when API access is paired then explicit push optin uses no additional pairing code`() = runTest {
        val f = PushContractFixture()
        val access = SiteAccessFixture().apply { binding = initial }
        val enable = EnablePushUseCase(f.local, f.remote, f.registration, f.operations, f.availability,
            f.scheduler, f.status, f.context, f.resolver, access)
        assertEquals(PushStatus(true,true,true,true,false), enable.execute("").getOrThrow())
        assertEquals(listOf("fid", "identity", "pair::qa-installation:qa-fresh-fid", "save:true:false", "auto:true", "schedule"), f.calls)
    }
    @Test
    fun `when API access is absent then even legacy binding cannot reenable push`() = runTest {
        val f = PushContractFixture().apply { binding = initial }
        val enable = EnablePushUseCase(f.local, f.remote, f.registration, f.operations, f.availability,
            f.scheduler, f.status, f.context, f.resolver, SiteAccessFixture())
        assertEquals(SiteAccessErrorKeys.REQUIRED, assertIs<BusinessException>(enable.execute("ABCD2345").exceptionOrNull()).key)
        assertEquals(emptyList(), f.calls)
        assertEquals(f.initial, f.binding)
    }
    @Test
    fun `when code has case and spaces then normalized pair enables only after ack`() = runTest {
        val f = PushContractFixture()
        assertEquals(PushStatus(true,true,true,true,false), f.enable.execute("  abcd2345  ").getOrThrow())
        assertEquals(f.initial.copy(credential="qa-pair-ack"), f.binding)
        assertEquals(listOf("fid","identity","pair:ABCD2345:qa-installation:qa-fresh-fid","save:true:false","auto:true","schedule"), f.calls)
    }
    @Test
    fun `when existing disabled binding has blank code then authenticated reenable does not pair`() = runTest {
        val f = PushContractFixture(); f.binding = f.initial.copy(enabled=false,syncPending=true)
        assertEquals(PushStatus(true,true,true,true,false), f.enable.execute(" ").getOrThrow())
        assertEquals(f.initial, f.binding)
        assertEquals(listOf("fid","put:qa-synthetic-credential:qa-fresh-fid","save:true:false","auto:true","schedule"), f.calls)
    }
    @Test
    fun `when unsupported permission denied or invalid code then no SDK or network calls occur`() = runTest {
        for (mode in listOf("unsupported","permission","code")) {
            val f = PushContractFixture(); f.supported=mode!="unsupported"; f.permission=mode!="permission"
            val failure = assertIs<BusinessException.WarningException>(f.enable.execute(if(mode=="code")"12345678" else "ABCD2345").exceptionOrNull())
            assertEquals(if(mode=="code") PushErrorKeys.PAIRING_CODE else PushErrorKeys.FIREBASE, failure.key)
            assertNull(f.binding); assertEquals(emptyList(),f.calls)
        }
    }
}
