package link.agroculturescare.di

import link.agroculturescare.domain.GreenhouseSnapshotCacheKeyProvider
import link.agroculturescare.greenhouse.model.GreenhouseScenario
import link.agroculturescare.greenhouse.model.SiteApiConfig
import org.koin.dsl.koinApplication
import org.koin.dsl.module
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull

internal class GreenhouseSnapshotCacheKeyProviderTest {
    @Test
    fun `when REST URL or zone changes then production DI cache key cannot reuse another endpoint snapshot`() {
        val original = key(SiteApiConfig("http://site-a:8080/", "zone-1"))
        assertEquals("SIMULATOR:http://site-a:8080:zone-1", original)
        assertEquals(original, key(SiteApiConfig("http://site-a:8080", "zone-1")))
        assertNotEquals(original, key(SiteApiConfig("http://site-b:8080", "zone-1")))
        assertNotEquals(original, key(SiteApiConfig("http://site-a:8080", "zone-2")))
    }

    @Test
    fun `when REST scenarios change then same endpoint and zone retain same durable key`() {
        val config = SiteApiConfig("http://site-a:8080", "zone-1")
        GreenhouseScenario.entries.forEach { scenario ->
            assertEquals("SIMULATOR:http://site-a:8080:zone-1", key(config, scenario))
        }
    }

    @Test
    fun `when REST is absent empty or blank then demo has no durable snapshot key`() {
        listOf(null, SiteApiConfig(), SiteApiConfig(" \t ")).forEach { config ->
            GreenhouseScenario.entries.forEach { scenario -> assertNull(key(config, scenario)) }
        }
    }

    private fun key(config: SiteApiConfig?, scenario: GreenhouseScenario = GreenhouseScenario.NORMAL): String? {
        val application = koinApplication {
            modules(greenhouseDomainModule, module { if (config != null) single { config } })
        }
        return try { application.koin.get<GreenhouseSnapshotCacheKeyProvider>().key(scenario) }
        finally { application.close() }
    }
}
