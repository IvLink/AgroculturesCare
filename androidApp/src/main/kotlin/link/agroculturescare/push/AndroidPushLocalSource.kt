package link.agroculturescare.push

import android.content.Context
import android.util.AtomicFile
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import link.agroculturescare.core.error.rethrowIfUnrecoverable
import link.agroculturescare.data.local.PushLocalSource
import link.agroculturescare.greenhouse.model.PushBinding
import link.agroculturescare.greenhouse.model.SiteApiConfig
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec

/** Per-server/zone credentials encrypted with an unexportable key; files are never backed up. */
class AndroidPushLocalSource(context: Context, config: SiteApiConfig, private val keyProvider: PushKeyProvider = AndroidPushKeyProvider()) : PushLocalSource {
    private val scope = MessageDigest.getInstance("SHA-256").digest("${config.baseUrl.trimEnd('/')}|${config.zoneId}".toByteArray())
        .joinToString("") { "%02x".format(it) }
    private val file = AtomicFile(File(context.noBackupFilesDir, "site-push-$scope.json"))
    private val lock = Any()
    override suspend fun load() = withContext(Dispatchers.IO) { bindingSnapshot() }
    fun bindingSnapshot(): PushBinding? = synchronized(lock) { binding(read()) }
    override suspend fun installationId(): String = withContext(Dispatchers.IO) { synchronized(lock) {
        val root = read()
        root.optString("installation_id").takeIf { it.isNotBlank() } ?: UUID.randomUUID().toString().also {
            root.put("installation_id", it); write(root)
        }
    } }
    override suspend fun save(binding: PushBinding) = withContext(Dispatchers.IO) { synchronized(lock) { write(encode(binding)) } }
    override suspend fun compareAndSet(expected: PushBinding, replacement: PushBinding?): Boolean = withContext(Dispatchers.IO) { synchronized(lock) {
        if (binding(read()) != expected) false else {
            write(replacement?.let(::encode) ?: JSONObject().put("installation_id", expected.installationId)); true
        }
    } }
    private fun encode(binding: PushBinding) = JSONObject().apply {
        put("installation_id", binding.installationId); put("zone_id", binding.zoneId); put("credential", binding.credential)
        put("enabled", binding.enabled); put("sync_pending", binding.syncPending)
        put("site_id", binding.siteId)
    }
    private fun binding(root: JSONObject): PushBinding? = if (!root.has("credential")) null else PushBinding(
        root.getString("installation_id"), root.getString("zone_id"), root.getString("credential"), root.getBoolean("enabled"), root.getBoolean("sync_pending"), root.optString("site_id"))
    private fun read(): JSONObject = try {
        if (!file.baseFile.exists()) JSONObject() else {
            val envelope = file.openRead().use { JSONObject(it.readBytes().decodeToString()) }
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, keyProvider.key(), GCMParameterSpec(128, Base64.decode(envelope.getString("iv"), Base64.NO_WRAP)))
            JSONObject(cipher.doFinal(Base64.decode(envelope.getString("ciphertext"), Base64.NO_WRAP)).decodeToString())
        }
    } catch (failure: Exception) {
        failure.rethrowIfUnrecoverable()
        JSONObject() // Corrupt/unrestorable enrollment never grants consent; a new pairing repairs it.
    }
    private fun write(root: JSONObject) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, keyProvider.key())
        val envelope = JSONObject().apply {
            put("iv", Base64.encodeToString(cipher.iv, Base64.NO_WRAP))
            put("ciphertext", Base64.encodeToString(cipher.doFinal(root.toString().toByteArray()), Base64.NO_WRAP))
        }
        val output = file.startWrite()
        try { output.write(envelope.toString().toByteArray()); file.finishWrite(output) }
        catch (failure: Throwable) { file.failWrite(output); throw failure }
    }
}
