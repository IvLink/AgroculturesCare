package link.agroculturescare.diagnosis

import kotlinx.coroutines.CompletableDeferred
import link.agroculturescare.web.model.SearchWebParams
import link.agroculturescare.web.model.WebSearchResult

internal class PendingProductSearch(val params: SearchWebParams) {
    val reply = CompletableDeferred<Result<List<WebSearchResult>>>()
}
