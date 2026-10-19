package link.agroculturescare.domain

import link.agroculturescare.domain.usecase.GetSiteAccessStatusUseCase
import link.agroculturescare.domain.usecase.PairSiteAccessUseCase
import link.agroculturescare.greenhouse.model.SiteAccessUseCases
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

class SiteAccessUseCasesImpl : SiteAccessUseCases, KoinComponent {
    override val status by inject<GetSiteAccessStatusUseCase>()
    override val pair by inject<PairSiteAccessUseCase>()
}
