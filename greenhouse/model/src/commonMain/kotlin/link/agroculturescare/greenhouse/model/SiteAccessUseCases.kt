package link.agroculturescare.greenhouse.model

import link.agroculturescare.core.usecase.UseCase

interface SiteAccessUseCases {
    val status: UseCase<Unit, Boolean>
    val pair: UseCase<String, Unit>
}
