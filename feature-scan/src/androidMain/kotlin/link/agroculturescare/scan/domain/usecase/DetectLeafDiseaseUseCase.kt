package link.agroculturescare.scan.domain.usecase

import androidx.camera.core.ImageProxy
import kotlin.coroutines.CoroutineContext
import link.agroculturescare.core.error.ExceptionsResolver
import link.agroculturescare.core.usecase.BaseUseCase
import link.agroculturescare.scan.domain.DetectedDisease
import link.agroculturescare.scan.domain.LeafDetector

class DetectLeafDiseaseUseCase(
    private val detector: LeafDetector,
    context: CoroutineContext,
    resolver: ExceptionsResolver
) : BaseUseCase<ImageProxy, DetectedDisease?>(context, resolver) {

    override suspend fun executeActual(param: ImageProxy): DetectedDisease? = detector.detect(param)
}
