package link.agroculturescare.security

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import link.agroculturescare.data.local.PushLocalSource
import link.agroculturescare.data.local.SiteAccessLocalSource
import link.agroculturescare.greenhouse.model.SiteAccessBinding
import link.agroculturescare.greenhouse.model.SiteApiConfig
import link.agroculturescare.push.AndroidPushKeyProvider
import link.agroculturescare.push.PushKeyProvider
import org.json.JSONObject

class AndroidSiteAccessLocalSource(context: Context, config: SiteApiConfig, private val identity: PushLocalSource,
    keyProvider: PushKeyProvider = AndroidPushKeyProvider()) : SiteAccessLocalSource {
    private val storage = EncryptedSiteStorage(context, config, "site-access", keyProvider)
    override suspend fun load() = withContext(Dispatchers.IO) { storage.locked { binding(storage.read()) } }
    override suspend fun installationId() = identity.installationId()
    override suspend fun save(binding: SiteAccessBinding) = withContext(Dispatchers.IO) {
        storage.locked { storage.write(JSONObject().apply {
            put("installation_id", binding.installationId); put("zone_id", binding.zoneId)
            put("site_id", binding.siteId); put("credential", binding.credential)
        }) }
    }
    override suspend fun invalidate(credential: String) = withContext(Dispatchers.IO) {
        storage.locked {
            if (binding(storage.read())?.credential == credential) storage.write(JSONObject())
        }
    }
    private fun binding(root: JSONObject): SiteAccessBinding? = if (!root.has("credential")) null else SiteAccessBinding(
        root.getString("installation_id"), root.getString("zone_id"), root.getString("site_id"), root.getString("credential"))
}
