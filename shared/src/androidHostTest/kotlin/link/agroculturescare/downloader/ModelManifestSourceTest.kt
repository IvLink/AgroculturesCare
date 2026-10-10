package link.agroculturescare.downloader

import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import java.io.IOException
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import kotlin.test.*

internal class ModelManifestSourceTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test
    fun `when manifest is fetched then unknown JSON is ignored and exact validated schema is decoded`() = runTest {
        val f = ModelDownloadTestFixture(temporary.newFolder())
        var calls = 0
        f.withClient({ request ->
            calls++
            assertEquals("https://models.example.test/manifest.json", request.url.toString())
            respond(f.json.dropLast(1) + ",\"futureField\":true}", headers = headersOf("Content-Type", "application/json"))
        }) { client ->
            val source = ModelManifestSource(client)
            assertEquals(f.manifest, source.fetch("https://models.example.test/manifest.json"))
            assertEquals(f.manifest, source.decode(source.encode(f.manifest)))
            assertEquals(1, calls)
        }
    }

    @Test
    fun `when manifest HTTP is not successful then fetch throws instead of trusting body`() = runTest {
        val f = ModelDownloadTestFixture(temporary.newFolder())
        f.withClient({ respond(f.json, HttpStatusCode.ServiceUnavailable) }) { client ->
            assertFailsWith<IOException> { ModelManifestSource(client).fetch("https://models.example.test/manifest.json") }
        }
    }

    @Test
    fun `when manifest schema is unsafe or incomplete then decode rejects it`() = runTest {
        val f = ModelDownloadTestFixture(temporary.newFolder())
        f.withClient({ error("decode must not perform IO") }) { client ->
            val source = ModelManifestSource(client)
            val invalid = listOf(
                "{}", "not-json", f.json.replace("\"version\":3", "\"version\":0"),
                f.json.replace("https://", "http://"), f.json.replace("nested/model.bin", "../model.bin"),
                f.json.replace("nested/model.bin", "/model.bin"), f.json.replace("nested/model.bin", "nested//model.bin"),
                f.json.replace("\"size\":${f.file.size}", "\"size\":0"), f.json.replace(f.file.sha256, "bad-hash"),
                """{"version":1,"base_url":"https://models.example.test","files":[]}""",
                """{"version":1,"base_url":"https://models.example.test","files":[{"key":"x","size":1,"sha256":"${f.file.sha256}"},{"key":"x","size":2,"sha256":"${f.file.sha256}"}]}""",
            )
            invalid.forEach { text -> assertFailsWith<IllegalArgumentException> { source.decode(text) } }
        }
    }
}
