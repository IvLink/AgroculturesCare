package link.agroculturescare.diagnosis.model

import link.agroculturescare.rag.model.RetrievedDocument

data class BuildProductSearchParams(
    val disease: String,
    val documents: List<RetrievedDocument>
)
