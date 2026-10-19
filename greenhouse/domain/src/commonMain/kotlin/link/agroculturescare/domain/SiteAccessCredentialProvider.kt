package link.agroculturescare.domain

interface SiteAccessCredentialProvider {
    suspend fun credential(): String
    suspend fun rejected(credential: String)
}
