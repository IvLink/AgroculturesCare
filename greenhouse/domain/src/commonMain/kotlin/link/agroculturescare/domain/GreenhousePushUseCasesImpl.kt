package link.agroculturescare.domain

import link.agroculturescare.domain.usecase.*
import link.agroculturescare.greenhouse.model.GreenhousePushUseCases
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

class GreenhousePushUseCasesImpl : GreenhousePushUseCases, KoinComponent {
    override val status by inject<GetPushStatusUseCase>()
    override val enable by inject<EnablePushUseCase>()
    override val disable by inject<DisablePushUseCase>()
    override val sync by inject<SyncPushUseCase>()
}
