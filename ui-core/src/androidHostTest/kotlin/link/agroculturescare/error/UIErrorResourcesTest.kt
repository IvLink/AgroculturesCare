package link.agroculturescare.error

import link.agroculturescare.core.error.ErrorKeys
import link.agroculturescare.uicore.resources.*
import kotlin.test.*

internal class UIErrorResourcesTest {
    private val resources = UIErrorResources()

    @Test
    fun `when internet or service failure is shown then distinct title and description resources are chosen`() {
        assertEquals(Res.string.error_connection_title, resources.title(ErrorKeys.CONNECTION))
        assertEquals(Res.string.error_connection_description, resources.description(ErrorKeys.CONNECTION))
        assertEquals(Res.string.error_service_title, resources.title(ErrorKeys.SERVICE))
        assertEquals(Res.string.error_service_description, resources.description(ErrorKeys.SERVICE))
        assertNotEquals(resources.title(ErrorKeys.CONNECTION), resources.title(ErrorKeys.SERVICE))
        assertNotEquals(resources.description(ErrorKeys.CONNECTION), resources.description(ErrorKeys.SERVICE))
    }

    @Test
    fun `when classified search failures are shown then each specific resource pair is preserved`() {
        val cases = listOf(
            Triple(ErrorKeys.TIMEOUT, Res.string.error_timeout_title, Res.string.error_timeout_description),
            Triple(ErrorKeys.RATE_LIMIT, Res.string.error_rate_limit_title, Res.string.error_rate_limit_description),
            Triple(ErrorKeys.AUTHORIZATION, Res.string.error_search_unavailable_title, Res.string.error_search_unavailable_description),
            Triple(ErrorKeys.NOT_CONFIGURED, Res.string.error_search_unavailable_title, Res.string.error_search_unavailable_description),
            Triple(ErrorKeys.REQUEST_REJECTED, Res.string.error_request_rejected_title, Res.string.error_request_rejected_description),
            Triple(ErrorKeys.INVALID_RESPONSE, Res.string.error_invalid_response_title, Res.string.error_invalid_response_description),
        )
        cases.forEach { (key, title, description) ->
            assertEquals(title, resources.title(key))
            assertEquals(description, resources.description(key))
            assertNotEquals(title, description)
        }
    }

    @Test
    fun `when key is missing or unknown then generic title and message fallback remain available`() {
        listOf(null, "unknown-key").forEach { key ->
            assertEquals(Res.string.error_title, resources.title(key))
            assertNull(resources.description(key))
        }
    }
}
