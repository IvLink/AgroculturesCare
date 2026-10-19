package link.agroculturescare.security

import android.content.Context
import android.util.AtomicFile
import android.util.Base64
import link.agroculturescare.core.error.rethrowIfUnrecoverable
import link.agroculturescare.greenhouse.model.SiteApiConfig
import link.agroculturescare.push.AndroidPushKeyProvider
import link.agroculturescare.push.PushKeyProvider
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec

/** Separate no-backup files per server/zone/purpose; no keys or plaintext credentials leave Keystore storage. */
class EncryptedSiteStorage(context: Context, config: SiteApiConfig, purpose: String,
    private val keyProvider: PushKeyProvider = AndroidPushKeyProvider()) {
    private val scope = MessageDigest.getInstance("SHA-256").digest("${config.baseUrl.trimEnd('/')}|${config.zoneId}".toByteArray())
        .joinToString("") { "%02x".format(it) }
    private val file = AtomicFile(File(context.noBackupFilesDir, "$purpose-$scope.json"))
    // Existing push files predate AAD. Access credentials always authenticate their storage scope.
    private val associatedData = if (purpose == "site-push") null else "$purpose|$scope".toByteArray()
    private val lock = Any()
    fun <T> locked(block: () -> T): T = synchronized(lock, block)
    fun read(): JSONObject = try {
        if (!file.baseFile.exists()) JSONObject() else {
            val envelope = file.openRead().use { JSONObject(it.readBytes().decodeToString()) }
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, keyProvider.key(), GCMParameterSpec(128, Base64.decode(envelope.getString("iv"), Base64.NO_WRAP)))
            associatedData?.let(cipher::updateAAD)
            JSONObject(cipher.doFinal(Base64.decode(envelope.getString("ciphertext"), Base64.NO_WRAP)).decodeToString())
        }
    } catch (failure: Exception) {
        failure.rethrowIfUnrecoverable()
        JSONObject() // Missing/corrupt enrollment never grants access or consent.
    }
    fun write(root: JSONObject) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, keyProvider.key())
        associatedData?.let(cipher::updateAAD)
        val envelope = JSONObject().apply {
            put("iv", Base64.encodeToString(cipher.iv, Base64.NO_WRAP))
            put("ciphertext", Base64.encodeToString(cipher.doFinal(root.toString().toByteArray()), Base64.NO_WRAP))
        }
        val output = file.startWrite()
        try { output.write(envelope.toString().toByteArray()); file.finishWrite(output) }
        catch (failure: Throwable) { file.failWrite(output); throw failure }
    }
}
