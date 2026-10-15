package link.agroculturescare.domain.usecase

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import link.agroculturescare.core.error.*
import link.agroculturescare.greenhouse.model.*
import kotlin.test.*

internal class SyncPushUseCaseTest {
    @Test
    fun `when missing idle disabled or pending then only pending disable reaches network`() = runTest {
        for(mode in listOf("missing","idle","pending")) {
            val f=PushContractFixture(); if(mode!="missing") f.binding=f.initial.copy(enabled=false,syncPending=mode=="pending")
            assertEquals(PushStatus(true,mode!="missing",false,true,false),f.sync.execute(Unit).getOrThrow())
            assertEquals(if(mode=="pending")listOf("delete:qa-synthetic-credential","cas") else emptyList(),f.calls)
        }
    }
    @Test
    fun `when optout races enabled sync then CAS cannot resurrect it`() = runTest {
        val f=PushContractFixture(); f.binding=f.initial.copy(syncPending=true)
        val optedOut=f.initial.copy(enabled=false,syncPending=true); f.remoteEffect={f.binding=optedOut}
        assertEquals(PushStatus(true,true,false,true,true),f.sync.execute(Unit).getOrThrow())
        assertEquals(optedOut,f.binding)
        assertEquals(listOf("fid","put:qa-synthetic-credential:qa-fresh-fid","cas"),f.calls)
    }
    @Test
    fun `when invalid binding then credentials clear and SDK auto init stops`() = runTest {
        val f=PushContractFixture(); f.binding=f.initial
        val failure=BusinessException.WarningException(null,key=PushErrorKeys.INVALID_BINDING); f.remoteEffect={throw failure}
        assertSame(failure,f.sync.execute(Unit).exceptionOrNull()); assertNull(f.binding)
        assertEquals(listOf("fid","put:qa-synthetic-credential:qa-fresh-fid","cas","auto:false"),f.calls)
    }
    @Test
    fun `when sync cancelled then pending record survives and cancellation propagates`() = runTest {
        val f=PushContractFixture(); f.binding=f.initial.copy(syncPending=true); f.remoteEffect={throw CancellationException("qa")}
        assertFailsWith<CancellationException>{f.sync.execute(Unit)}
        assertEquals(f.initial.copy(syncPending=true),f.binding)
        assertEquals(listOf("fid","put:qa-synthetic-credential:qa-fresh-fid"),f.calls)
    }
}
