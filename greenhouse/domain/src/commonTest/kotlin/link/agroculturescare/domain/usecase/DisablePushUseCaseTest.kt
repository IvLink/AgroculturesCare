package link.agroculturescare.domain.usecase

import kotlinx.coroutines.test.runTest
import link.agroculturescare.core.error.*
import link.agroculturescare.greenhouse.model.*
import kotlin.test.*

internal class DisablePushUseCaseTest {
    @Test
    fun `when delete fails then durable local optout and scheduling precede network`() = runTest {
        val f=PushContractFixture(); f.binding=f.initial
        val failure=BusinessException.WarningException(null,key="qa-offline")
        f.remoteEffect={ assertEquals(f.initial.copy(enabled=false,syncPending=true),f.binding); throw failure }
        assertSame(failure,f.disable.execute(Unit).exceptionOrNull())
        assertEquals(f.initial.copy(enabled=false,syncPending=true),f.binding)
        assertEquals(listOf("auto:false","save:false:true","schedule","delete:qa-synthetic-credential"),f.calls)
    }
    @Test
    fun `when delete succeeds or credential revoked then optout completes without reenable`() = runTest {
        for(invalid in listOf(false,true)) {
            val f=PushContractFixture(); f.binding=f.initial
            if(invalid) f.remoteEffect={ throw BusinessException.WarningException(null,key=PushErrorKeys.INVALID_BINDING) }
            assertEquals(PushStatus(true,!invalid,false,true,false),f.disable.execute(Unit).getOrThrow())
            assertEquals(if(invalid)null else f.initial.copy(enabled=false),f.binding)
            assertEquals(listOf("auto:false","save:false:true","schedule","delete:qa-synthetic-credential")+List(if(invalid)2 else 1){"cas"},f.calls)
        }
    }
}
