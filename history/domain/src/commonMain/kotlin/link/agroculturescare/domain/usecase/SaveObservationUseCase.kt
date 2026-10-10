package link.agroculturescare.domain.usecase

import link.agroculturescare.core.error.ExceptionsResolver
import link.agroculturescare.core.usecase.BaseUseCase
import link.agroculturescare.data.repository.HistoryRepository
import link.agroculturescare.history.model.Observation
import link.agroculturescare.history.model.ObservationResult
import link.agroculturescare.history.model.SaveObservationParams
import kotlin.coroutines.CoroutineContext

class SaveObservationUseCase(
    private val repository: HistoryRepository,
    context: CoroutineContext,
    resolver: ExceptionsResolver,
) : BaseUseCase<SaveObservationParams, Observation>(context, resolver) {
    override suspend fun executeActual(param: SaveObservationParams): Observation {
        val observation = param.observation
        require(observation.id.matches(Regex("[a-fA-F0-9]{8}(-[a-fA-F0-9]{4}){3}-[a-fA-F0-9]{12}")))
        require(observation.modelId.isNotBlank())
        val confidence = observation.confidence
        require(confidence == null || confidence.isFinite() && confidence in 0f..1f)
        require(param.thumbnailJpeg.isNotEmpty() && param.thumbnailJpeg.size <= 1_048_576)
        if (observation.result == ObservationResult.DISEASE_CANDIDATE) {
            require(!observation.diseaseId.isNullOrBlank() && !observation.diseaseName.isNullOrBlank())
        } else {
            require(observation.diseaseId == null && observation.diseaseName == null)
        }
        return repository.save(param.copy(thumbnailJpeg = param.thumbnailJpeg.copyOf()))
    }
}
