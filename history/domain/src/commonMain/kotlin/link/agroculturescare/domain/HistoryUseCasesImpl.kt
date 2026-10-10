package link.agroculturescare.domain

import link.agroculturescare.domain.usecase.DeleteObservationUseCase
import link.agroculturescare.domain.usecase.LoadObservationThumbnailUseCase
import link.agroculturescare.domain.usecase.LoadObservationsUseCase
import link.agroculturescare.domain.usecase.SaveObservationUseCase
import link.agroculturescare.history.model.HistoryUseCases
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

class HistoryUseCasesImpl : HistoryUseCases, KoinComponent {
    override val load by inject<LoadObservationsUseCase>()
    override val save by inject<SaveObservationUseCase>()
    override val delete by inject<DeleteObservationUseCase>()
    override val thumbnail by inject<LoadObservationThumbnailUseCase>()
}
