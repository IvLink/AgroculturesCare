package link.agroculturescare.history.model

import link.agroculturescare.core.usecase.UseCase

interface HistoryUseCases {
    val load: UseCase<ObservationQuery, List<Observation>>
    val save: UseCase<SaveObservationParams, Observation>
    val delete: UseCase<String, Unit>
    val thumbnail: UseCase<String, ByteArray?>
}
