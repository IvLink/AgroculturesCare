package link.agroculturescare.domain.usecase

import link.agroculturescare.core.error.BusinessException
import link.agroculturescare.data.local.HistoryLocalSource
import link.agroculturescare.history.model.*
import kotlin.test.assertIs
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.time.Instant

internal fun observationFixture() = Observation(
    id = "13572468-bdf0-4ace-8fed-0123456789ab",
    capturedAt = Instant.parse("2026-10-09T23:30:12.345Z"),
    result = ObservationResult.DISEASE_CANDIDATE,
    confidence = 0.875f,
    modelId = "tomato-classifier-r9-fp16",
    diseaseId = "tomato.late-blight",
    diseaseName = "Фитофтороз",
)

internal fun thumbnailFixture() = byteArrayOf(-1, -40, 17, 34, 51, -1, -39)

internal class RecordingHistoryLocalSource : HistoryLocalSource {
    val saves = mutableListOf<SaveObservationParams>()
    val loads = mutableListOf<ObservationWindowQuery>()
    val deletes = mutableListOf<String>()
    val thumbnails = mutableListOf<String>()
    var saveResult: Observation? = null
    var loadResult: List<Observation> = emptyList()
    var thumbnailResult: ByteArray? = null
    var failure: Throwable? = null

    override suspend fun save(params: SaveObservationParams): Observation {
        saves += params
        failure?.let { throw it }
        return saveResult ?: params.observation
    }

    override suspend fun load(query: ObservationWindowQuery): List<Observation> {
        loads += query
        failure?.let { throw it }
        return loadResult
    }

    override suspend fun delete(id: String) {
        deletes += id
        failure?.let { throw it }
    }

    override suspend fun thumbnail(id: String): ByteArray? {
        thumbnails += id
        failure?.let { throw it }
        return thumbnailResult
    }
}

internal fun assertInvalidHistoryInput(result: Result<*>) {
    val failure = assertIs<BusinessException.WarningException>(result.exceptionOrNull())
    assertIs<IllegalArgumentException>(failure.cause)
}

internal fun assertRecoveredHistoryCause(expected: Throwable, actual: Throwable?) {
    // Coroutine stack-trace recovery may copy an exception and attach the original as cause.
    var root = assertNotNull(actual)
    assertEquals(expected::class, root::class)
    assertEquals(expected.message, root.message)
    while (root.cause != null) root = root.cause!!
    assertSame(expected, root)
}
