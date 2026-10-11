package link.agroculturescare.domain

import kotlinx.coroutines.test.runTest
import link.agroculturescare.di.permissionsDomainModule
import link.agroculturescare.domain.exception.PermissionExceptionsResolver
import link.agroculturescare.domain.usecase.*
import link.agroculturescare.permissions.model.*
import org.koin.core.parameter.parametersOf
import org.koin.dsl.koinApplication
import org.koin.dsl.module
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.*

internal class PermissionUseCasesImplTest {
    @Test
    fun `when aggregate is resolved then child usecases are lazy and cached per aggregate`() {
        val provider = RecordingPermissionProvider()
        val created = mutableListOf<String>()
        val countedFactories = module {
            factory { (supplied: PermissionProvider) ->
                assertSame(provider, supplied)
                created += "camera"
                RequestCameraPermissionUseCase(supplied, EmptyCoroutineContext, PermissionExceptionsResolver())
            }
            factory { (supplied: PermissionProvider) ->
                assertSame(provider, supplied)
                created += "location"
                RequestLocationPermissionUseCase(supplied, EmptyCoroutineContext, PermissionExceptionsResolver())
            }
            factory { (supplied: PermissionProvider) ->
                assertSame(provider, supplied)
                created += "check"
                CheckPermissionUseCase(supplied, EmptyCoroutineContext, PermissionExceptionsResolver())
            }
        }
        val graph = koinApplication { modules(permissionsDomainModule, countedFactories) }
        try {
            val aggregate = graph.koin.get<PermissionUseCases> { parametersOf(provider) }
            assertEquals(emptyList(), created)
            assertEquals(emptyList(), provider.checks)
            assertEquals(emptyList(), provider.requests)
            val check = aggregate.check
            assertEquals(listOf("check"), created)
            assertSame(check, aggregate.check)
            val camera = aggregate.requestCamera
            val location = aggregate.requestLocation
            assertSame(camera, aggregate.requestCamera)
            assertSame(location, aggregate.requestLocation)
            assertEquals(listOf("check", "camera", "location"), created)
            assertEquals(emptyList(), provider.checks)
            assertEquals(emptyList(), provider.requests)
        } finally { graph.close() }
    }

    @Test
    fun `when two isolated containers resolve aggregates then every operation uses supplied provider without global Koin`() = runTest {
        val first = RecordingPermissionProvider()
        val second = RecordingPermissionProvider()
        first.statuses[PermissionKind.CAMERA] = PermissionResult(PermissionStatus.GRANTED)
        first.statuses[PermissionKind.LOCATION] = PermissionResult(PermissionStatus.GRANTED, LocationPermissionAccuracy.APPROXIMATE)
        second.requestBehavior = { PermissionResult(PermissionStatus.PERMANENTLY_DENIED) }
        val firstGraph = koinApplication { modules(permissionsDomainModule) }
        val secondGraph = koinApplication { modules(permissionsDomainModule) }
        try {
            val a = firstGraph.koin.get<PermissionUseCases> { parametersOf(first) }
            val b = secondGraph.koin.get<PermissionUseCases> { parametersOf(second) }
            assertEquals(PermissionResult(PermissionStatus.GRANTED), a.requestCamera.execute(Unit).getOrThrow())
            assertEquals(PermissionResult(PermissionStatus.PERMANENTLY_DENIED), b.requestCamera.execute(Unit).getOrThrow())
            assertEquals(PermissionResult(PermissionStatus.GRANTED, LocationPermissionAccuracy.APPROXIMATE), a.requestLocation.execute(Unit).getOrThrow())
            assertEquals(PermissionResult(PermissionStatus.PERMANENTLY_DENIED), b.requestLocation.execute(Unit).getOrThrow())
            assertEquals(first.statuses.getValue(PermissionKind.LOCATION), a.check.execute(PermissionKind.LOCATION).getOrThrow())
            assertEquals(second.statuses.getValue(PermissionKind.CAMERA), b.check.execute(PermissionKind.CAMERA).getOrThrow())
            assertEquals(listOf(PermissionKind.CAMERA, PermissionKind.LOCATION, PermissionKind.LOCATION), first.checks)
            assertEquals(listOf(PermissionKind.CAMERA, PermissionKind.LOCATION, PermissionKind.CAMERA), second.checks)
            assertEquals(emptyList(), first.requests)
            assertEquals(listOf(PermissionKind.CAMERA, PermissionKind.LOCATION), second.requests)
        } finally { firstGraph.close(); secondGraph.close() }
    }

    @Test
    fun `when one container creates aggregates for different providers then factory does not share child instances`() = runTest {
        val first = RecordingPermissionProvider()
        val second = RecordingPermissionProvider()
        first.requestBehavior = { PermissionResult(PermissionStatus.DENIED) }
        second.requestBehavior = { PermissionResult(PermissionStatus.GRANTED) }
        val graph = koinApplication { modules(permissionsDomainModule) }
        try {
            val a = graph.koin.get<PermissionUseCases> { parametersOf(first) }
            val b = graph.koin.get<PermissionUseCases> { parametersOf(second) }
            assertNotSame(a, b)
            assertNotSame(a.requestCamera, b.requestCamera)
            assertEquals(PermissionResult(PermissionStatus.DENIED), a.requestCamera.execute(Unit).getOrThrow())
            assertEquals(PermissionResult(PermissionStatus.GRANTED), b.requestCamera.execute(Unit).getOrThrow())
            assertEquals(listOf(PermissionKind.CAMERA), first.requests)
            assertEquals(listOf(PermissionKind.CAMERA), second.requests)
        } finally { graph.close() }
    }
}
