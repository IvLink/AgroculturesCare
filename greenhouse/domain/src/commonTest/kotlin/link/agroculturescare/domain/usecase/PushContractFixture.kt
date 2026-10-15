package link.agroculturescare.domain.usecase

import link.agroculturescare.core.error.*
import link.agroculturescare.data.local.PushLocalSource
import link.agroculturescare.data.remote.PushNetworkSource
import link.agroculturescare.data.repository.*
import link.agroculturescare.domain.*
import link.agroculturescare.greenhouse.model.*
import kotlin.coroutines.EmptyCoroutineContext

internal class PushContractFixture {
    val initial = PushBinding("qa-installation", "qa-zone", "qa-synthetic-credential", true)
    var binding: PushBinding? = null
    var supported = true
    var permission = true
    var remoteEffect: suspend () -> Unit = {}
    val calls = mutableListOf<String>()
    val local = PushLocalRepository(object : PushLocalSource {
        override suspend fun load() = binding
        override suspend fun save(binding: PushBinding) { calls += "save:${binding.enabled}:${binding.syncPending}"; this@PushContractFixture.binding = binding }
        override suspend fun installationId(): String { calls += "identity"; return initial.installationId }
        override suspend fun compareAndSet(expected: PushBinding, replacement: PushBinding?): Boolean {
            calls += "cas"; if (binding != expected) return false; binding = replacement; return true
        }
    })
    val remote = PushRepository(object : PushNetworkSource {
        override suspend fun pair(code: String, installationId: String, fid: String): PushBinding {
            calls += "pair:$code:$installationId:$fid"; remoteEffect(); return initial.copy(credential = "qa-pair-ack")
        }
        override suspend fun register(credential: String, fid: String) { calls += "put:$credential:$fid"; remoteEffect() }
        override suspend fun disable(credential: String) { calls += "delete:$credential"; remoteEffect() }
    })
    val registration = object : PushRegistrationIdProvider {
        override suspend fun registrationId(): String { calls += "fid"; return "qa-fresh-fid" }
        override fun setAutoInit(enabled: Boolean) { calls += "auto:$enabled" }
    }
    val availability = object : PushAvailabilityProvider {
        override fun supported() = supported
        override fun permissionGranted() = permission
    }
    val scheduler = PushSyncScheduler { calls += "schedule" }
    val operations = PushOperationsProvider()
    val resolver = DefaultExceptionsResolver()
    val context = EmptyCoroutineContext
    val status = GetPushStatusUseCase(local, availability, context, resolver)
    val enable = EnablePushUseCase(local, remote, registration, operations, availability, scheduler, status, context, resolver)
    val disable = DisablePushUseCase(local, remote, registration, scheduler, operations, status, context, resolver)
    val sync = SyncPushUseCase(local, remote, registration, operations, status, context, resolver)
}
