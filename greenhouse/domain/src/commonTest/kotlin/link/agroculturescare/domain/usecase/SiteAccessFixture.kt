package link.agroculturescare.domain.usecase

import link.agroculturescare.data.local.SiteAccessLocalSource
import link.agroculturescare.greenhouse.model.SiteAccessBinding

internal class SiteAccessFixture : SiteAccessLocalSource {
    val initial = SiteAccessBinding("qa-installation", "qa-zone", "qa-site", "qa-api-credential")
    var binding: SiteAccessBinding? = null
    val calls = mutableListOf<String>()
    var saveFailure: Exception? = null
    override suspend fun load() = binding
    override suspend fun save(binding: SiteAccessBinding) {
        calls += "save"
        saveFailure?.let { throw it }
        this.binding = binding
    }
    override suspend fun installationId(): String { calls += "identity"; return initial.installationId }
    override suspend fun invalidate(credential: String) {
        calls += "reject:$credential"
        if (binding?.credential == credential) binding = null
    }
}
