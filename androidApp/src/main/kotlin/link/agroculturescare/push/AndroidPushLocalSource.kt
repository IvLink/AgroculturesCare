package link.agroculturescare.push

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import link.agroculturescare.data.local.PushLocalSource
import link.agroculturescare.greenhouse.model.PushBinding
import link.agroculturescare.greenhouse.model.SiteApiConfig
import org.json.JSONObject
import java.util.UUID
import link.agroculturescare.security.EncryptedSiteStorage

/** Per-server/zone credentials encrypted with an unexportable key; files are never backed up. */
class AndroidPushLocalSource(context: Context, config: SiteApiConfig, keyProvider: PushKeyProvider = AndroidPushKeyProvider()) : PushLocalSource {
    private val storage = EncryptedSiteStorage(context, config, "site-push", keyProvider)
    override suspend fun load() = withContext(Dispatchers.IO) { bindingSnapshot() }
    fun bindingSnapshot(): PushBinding? = storage.locked { binding(storage.read()) }
    override suspend fun installationId(): String = withContext(Dispatchers.IO) { storage.locked {
        val root = storage.read()
        root.optString("installation_id").takeIf { it.isNotBlank() } ?: UUID.randomUUID().toString().also {
            root.put("installation_id", it); storage.write(root)
        }
    } }
    override suspend fun save(binding: PushBinding) = withContext(Dispatchers.IO) { storage.locked { storage.write(encode(binding)) } }
    override suspend fun compareAndSet(expected: PushBinding, replacement: PushBinding?): Boolean = withContext(Dispatchers.IO) { storage.locked {
        if (binding(storage.read()) != expected) false else {
            storage.write(replacement?.let(::encode) ?: JSONObject().put("installation_id", expected.installationId)); true
        }
    } }
    private fun encode(binding: PushBinding) = JSONObject().apply {
        put("installation_id", binding.installationId); put("zone_id", binding.zoneId); put("credential", binding.credential)
        put("enabled", binding.enabled); put("sync_pending", binding.syncPending)
        put("site_id", binding.siteId)
    }
    private fun binding(root: JSONObject): PushBinding? = if (!root.has("credential")) null else PushBinding(
        root.getString("installation_id"), root.getString("zone_id"), root.getString("credential"), root.getBoolean("enabled"), root.getBoolean("sync_pending"), root.optString("site_id"))
}
