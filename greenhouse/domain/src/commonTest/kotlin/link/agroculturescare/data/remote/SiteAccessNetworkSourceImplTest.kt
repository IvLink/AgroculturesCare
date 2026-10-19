package link.agroculturescare.data.remote

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.*
import io.ktor.http.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import link.agroculturescare.core.error.*
import link.agroculturescare.domain.SiteAccessCredentialProvider
import link.agroculturescare.domain.GreenhouseClockProvider
import link.agroculturescare.greenhouse.model.*
import kotlin.test.*
import kotlin.time.Instant

internal class SiteAccessNetworkSourceImplTest {
    private val config = SiteApiConfig("https://qa.invalid/", "zone-1")
    private val iid = "2fe5edb2-6d93-4e99-9411-3cbf38414130"
    private val site = "f7f205ff-becf-4479-bc14-a2080262f393"
    private val credential = "synthetic-" + "a".repeat(40)
    private val body = """{"installation_id":"$iid","zone_id":"zone-1","site_id":"$site","credential":"$credential"}"""
    private val rejected = mutableListOf<String>()
    private val access = object : SiteAccessCredentialProvider {
        override suspend fun credential() = this@SiteAccessNetworkSourceImplTest.credential
        override suspend fun rejected(credential: String) { rejected += credential }
    }
    @Test
    fun `when pairing succeeds then exact endpoint body and scope map without URL or log secrets`() = runTest {
        val client = HttpClient(MockEngine { request ->
            assertEquals(HttpMethod.Post, request.method)
            assertEquals("https://qa.invalid/api/v1/access/pair", request.url.toString())
            assertNull(request.headers[HttpHeaders.Authorization])
            assertEquals("""{"code":"ABCD2345","installation_id":"$iid"}""", request.body.toByteArray().decodeToString())
            respond(body, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
        })
        try {
            val result = SiteAccessNetworkSourceImpl(client, config).pair("ABCD2345", iid)
            assertEquals(SiteAccessBinding(iid, "zone-1", site, credential), result)
            assertFalse(result.toString().contains(credential))
        } finally { client.close() }
    }
    @Test
    fun `when malformed or wrong scope response then no credential-bearing cause survives`() = runTest {
        for (payload in listOf(body.replace(iid, "other"), body.replace("zone-1", "other"), body.replace(site, "invalid"), body.replace(credential, "short"), body + "broken")) {
            val client = HttpClient(MockEngine { respond(payload) })
            try {
                val failure = assertFailsWith<BusinessException> { SiteAccessNetworkSourceImpl(client, config).pair("ABCD2345", iid) }
                assertEquals(ErrorKeys.INVALID_RESPONSE, failure.key)
                assertNull(failure.cause)
                assertFalse(failure.toString().contains(credential))
            } finally { client.close() }
        }
    }
    @Test
    fun `when pairing rejects or service fails then status maps without decoding HTML`() = runTest {
        for ((status, key) in listOf(400 to SiteAccessErrorKeys.CODE, 429 to SiteAccessErrorKeys.RATE_LIMIT,
            503 to ErrorKeys.SERVICE, 422 to ErrorKeys.REQUEST_REJECTED)) {
            val client = HttpClient(MockEngine { respond("<html>unavailable</html>", HttpStatusCode.fromValue(status)) })
            try { assertEquals(key, assertFailsWith<BusinessException> { SiteAccessNetworkSourceImpl(client, config).pair("ABCD2345", iid) }.key) }
            finally { client.close() }
        }
    }
    @Test
    fun `when telemetry or push returns unauthorized then the actual credential is invalidated`() = runTest {
        val client = HttpClient(MockEngine { request ->
            assertEquals("Bearer $credential", request.headers[HttpHeaders.Authorization])
            assertFalse(request.url.toString().contains(credential))
            respond("<html>unauthorized</html>", HttpStatusCode.Unauthorized)
        })
        try {
            val source = SiteNetworkSourceImpl(client, config, GreenhouseClockProvider { Instant.parse("2026-10-15T12:00:00Z") }, access)
            assertEquals(SiteAccessErrorKeys.REQUIRED, assertFailsWith<BusinessException> { source.load(GreenhouseScenario.NORMAL) }.key)
            assertEquals(PushErrorKeys.INVALID_BINDING, assertFailsWith<BusinessException> { PushNetworkSourceImpl(client, config, access).register("obsolete", "a".repeat(22)) }.key)
            assertEquals(listOf(credential, credential), rejected)
        } finally { client.close() }
    }
    @Test
    fun `when cancellation or plaintext remote is used then no credential request is allowed`() = runTest {
        val client = HttpClient(MockEngine { throw CancellationException("cancel") })
        try {
            assertFailsWith<CancellationException> { SiteAccessNetworkSourceImpl(client, config).pair("ABCD2345", iid) }
            assertFailsWith<IllegalArgumentException> { SiteAccessNetworkSourceImpl(client, config.copy(baseUrl="http://192.168.1.10")) }
            assertFailsWith<IllegalArgumentException> { SiteNetworkSourceImpl(client, config.copy(baseUrl="http://192.168.1.10"), GreenhouseClockProvider { Instant.parse("2026-10-15T12:00:00Z") }, access) }
        } finally { client.close() }
    }
}
