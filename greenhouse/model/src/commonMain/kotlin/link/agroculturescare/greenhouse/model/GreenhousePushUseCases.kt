package link.agroculturescare.greenhouse.model

import link.agroculturescare.core.usecase.UseCase

interface GreenhousePushUseCases {
    val status: UseCase<Unit, PushStatus>
    val enable: UseCase<String, PushStatus>
    val disable: UseCase<Unit, PushStatus>
    val sync: UseCase<Unit, PushStatus>
}
