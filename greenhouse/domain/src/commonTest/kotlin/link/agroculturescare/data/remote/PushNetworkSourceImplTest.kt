package link.agroculturescare.data.remote

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.http.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import link.agroculturescare.core.error.BusinessException
import link.agroculturescare.core.error.ErrorKeys
import link.agroculturescare.greenhouse.model.*
import kotlin.test.*

internal class PushNetworkSourceImplTest {
    private val config = SiteApiConfig("https://qa.invalid/", "zone-1")
    private val installation = "2fe5edb2-6d93-4e99-9411-3cbf38414130"
    private val site = "f7f205ff-becf-4479-bc14-a2080262f393"
    private val credential = "synthetic-credential-" + "a".repeat(32)
    private val body = """{"installation_id":"$installation","zone_id":"zone-1","site_id":"$site","credential":"$credential"}"""

    @Test
    fun `when enrollment acknowledges then identities and scope survive mapping and no secret goes in URL`() = runTest {
        withSource(body) { source, requests ->
            assertEquals(PushBinding(installation, "zone-1", credential, true, siteId=site), source.pair("ABCD2345", installation, "a".repeat(22)))
            val request = requests.single()
            assertEquals(HttpMethod.Post, request.method)
            assertEquals("https://qa.invalid/api/v1/push/pair", request.url.toString())
            assertNull(request.headers[HttpHeaders.Authorization])
            assertEquals(ContentType.Application.Json, request.body.contentType)
        }
    }
    @Test
    fun `when binding updates or disables then Bearer is only in headers and exact methods are used`() = runTest {
        withSource("""{"ok":true}""") { source, requests ->
            source.register(credential,"b".repeat(22)); source.disable(credential)
            assertEquals(listOf(HttpMethod.Put,HttpMethod.Delete),requests.map { it.method })
            assertEquals(List(2){"https://qa.invalid/api/v1/push/registration"},requests.map{it.url.toString()})
            assertEquals(List(2){"Bearer $credential"},requests.map{it.headers[HttpHeaders.Authorization]})
        }
    }
    @Test
    fun `when HTTP error body is HTML or structured then status wins over response decoding`() = runTest {
        for ((status, payload, key) in listOf(
            Triple(HttpStatusCode.ServiceUnavailable,"<html>offline</html>",ErrorKeys.SERVICE),
            Triple(HttpStatusCode.BadRequest,"""{"detail":{"code":"invalid_pairing_code"}}""",PushErrorKeys.PAIRING_CODE),
            Triple(HttpStatusCode.TooManyRequests,"""{"detail":{"code":"pairing_rate_limit"}}""",PushErrorKeys.RATE_LIMIT),
            Triple(HttpStatusCode.Unauthorized,"""{"detail":{"code":"invalid_binding"}}""",PushErrorKeys.INVALID_BINDING),
        )) withSource(payload,status) { source, _ ->
            assertEquals(key,assertFailsWith<BusinessException.WarningException>{source.pair("ABCD2345",installation,"a".repeat(22))}.key)
        }
    }
    @Test
    fun `when acknowledged pair has wrong zone installation missing site or malformed credential then no binding is created`() = runTest {
        for (payload in listOf(body.replace("zone-1","zone-2"),body.replace(installation,"different"),
            body.replace(site,"invalid"),body.replace(credential,"short"))) withSource(payload) { source, _ ->
            assertEquals(ErrorKeys.INVALID_RESPONSE,assertFailsWith<BusinessException.WarningException>{source.pair("ABCD2345",installation,"a".repeat(22))}.key)
        }
    }
    @Test
    fun `when mutation lacks positive acknowledgement then local optout cannot be marked synced`() = runTest {
        for(payload in listOf("{}","""{"ok":false}""","<html>ok</html>")) withSource(payload) { source, _ ->
            assertEquals(ErrorKeys.INVALID_RESPONSE,assertFailsWith<BusinessException.WarningException>{source.disable(credential)}.key)
        }
    }
    @Test
    fun `when transport is cancelled then cancellation propagates`() = runTest {
        val client=HttpClient(MockEngine{throw CancellationException("qa")})
        try { assertFailsWith<CancellationException>{PushNetworkSourceImpl(client,config).disable(credential)} }
        finally {client.close()}
    }
    @Test
    fun `when address is plaintext nonlocal then pairing source rejects it before any request`() {
        val client=HttpClient(MockEngine{error("must not send")})
        try {
            assertFailsWith<IllegalArgumentException>{PushNetworkSourceImpl(client,config.copy(baseUrl="http://192.168.0.10:8000"))}
            PushNetworkSourceImpl(client,config.copy(baseUrl="http://127.0.0.1:8000"))
        } finally {client.close()}
    }
    private suspend fun withSource(body: String, status: HttpStatusCode=HttpStatusCode.OK,
        block: suspend (PushNetworkSourceImpl,List<HttpRequestData>)->Unit) {
        val requests=mutableListOf<HttpRequestData>()
        val client=HttpClient(MockEngine { requests+=it; respond(body,status,headersOf("Content-Type","application/json")) })
        try {block(PushNetworkSourceImpl(client,config),requests)} finally {client.close()}
    }
}
