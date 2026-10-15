package link.agroculturescare.domain.usecase

import kotlinx.coroutines.flow.MutableStateFlow
import link.agroculturescare.permissions.model.*
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.fail

internal class RecordingPermissionProvider : PermissionProvider {
    override val changes = MutableStateFlow<Map<PermissionKind, PermissionResult>>(emptyMap())
    val checks = mutableListOf<PermissionKind>()
    val requests = mutableListOf<PermissionKind>()
    val statuses = mutableMapOf(
        PermissionKind.CAMERA to PermissionResult(PermissionStatus.DENIED),
        PermissionKind.LOCATION to PermissionResult(PermissionStatus.UNAVAILABLE),
        PermissionKind.NOTIFICATIONS to PermissionResult(PermissionStatus.DENIED),
    )
    var checkFailure: Throwable? = null
    var requestBehavior: suspend (PermissionKind) -> PermissionResult = {
        PermissionResult(PermissionStatus.GRANTED,
            if (it == PermissionKind.LOCATION) LocationPermissionAccuracy.APPROXIMATE else null)
    }
    override fun check(kind: PermissionKind): PermissionResult {
        checks += kind
        checkFailure?.let { throw it }
        return statuses.getValue(kind)
    }
    override suspend fun request(kind: PermissionKind): PermissionResult {
        requests += kind
        return requestBehavior(kind)
    }
}

/** JVM coroutine stack-trace recovery may copy exceptions, preserving the original as a cause. */
internal fun assertFailureOrigin(original: Throwable, actual: Throwable?) {
    val observed = assertNotNull(actual)
    assertEquals(original::class, observed::class)
    assertEquals(original.message, observed.message)
    var current: Throwable? = observed
    repeat(8) {
        if (current === original) return
        current = current?.cause
    }
    fail("Expected original platform failure in recovered exception cause chain")
}
