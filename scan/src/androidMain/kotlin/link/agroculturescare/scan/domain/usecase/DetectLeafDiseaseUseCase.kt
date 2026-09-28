package link.agroculturescare.scan.domain.usecase

import kotlin.coroutines.CoroutineContext
import link.agroculturescare.core.error.ExceptionsResolver
import link.agroculturescare.core.usecase.BaseUseCase
import link.agroculturescare.scan.domain.LeafDetectionResult
import link.agroculturescare.scan.domain.LeafDetector
import link.agroculturescare.scan.domain.LeafImage

class DetectLeafDiseaseUseCase(
    private val detector: LeafDetector,
    context: CoroutineContext,
    resolver: ExceptionsResolver
) : BaseUseCase<LeafImage, LeafDetectionResult>(context, resolver) {

    override suspend fun executeActual(param: LeafImage): LeafDetectionResult = detector.detect(param)
}
