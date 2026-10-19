package link.agroculturescare.security

import android.app.Application
import kotlinx.coroutines.test.runTest
import link.agroculturescare.greenhouse.model.*
import link.agroculturescare.push.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import javax.crypto.spec.SecretKeySpec
import kotlin.test.*

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], application = Application::class, shadows = [FaithfulAtomicFileShadow::class])
internal class SiteAccessStorageTest {
    private val context: Application get() = RuntimeEnvironment.getApplication()
    private val config = SiteApiConfig("https://qa.invalid", "zone-1")
    private val key = PushKeyProvider { SecretKeySpec(ByteArray(32) { 42 }, "AES") }
    private val binding = SiteAccessBinding("qa-install", "zone-1", "qa-site", "synthetic-access-credential-not-a-real-key")
    private val push get() = AndroidPushLocalSource(context, config, key)
    private fun source(config: SiteApiConfig = this.config) = AndroidSiteAccessLocalSource(context, config, push, key)
    @Test
    fun `when access persists then ciphertext reopens only in its URL zone scope without push optin`() = runTest {
        source().save(binding)
        assertEquals(binding, source().load())
        assertNull(push.load())
        assertNull(source(config.copy(baseUrl="https://other.invalid")).load())
        assertNull(source(config.copy(zoneId="zone-2")).load())
        val files = context.noBackupFilesDir.listFiles()!!.filter { it.name.startsWith("site-access-") }
        assertEquals(1, files.size)
        assertFalse(files.single().readText().contains(binding.credential))
        assertFalse(binding.toString().contains(binding.credential))
    }
    @Test
    fun `when stale rejection arrives then newer access survives but actual rejection clears only access`() = runTest {
        val pushBinding = PushBinding(binding.installationId,binding.zoneId,"synthetic-push",true,siteId=binding.siteId)
        push.save(pushBinding)
        source().save(binding)
        source().invalidate("obsolete")
        assertEquals(binding, source().load())
        source().invalidate(binding.credential)
        assertNull(source().load())
        assertEquals(pushBinding, push.load())
        assertEquals(binding.installationId, source().installationId())
    }
    @Test
    fun `when encrypted access is copied into another URL file then authenticated scope rejects it`() = runTest {
        source().save(binding)
        val original = context.noBackupFilesDir.listFiles()!!.single { it.name.startsWith("site-access-") }
        val otherConfig = config.copy(baseUrl="https://other.invalid")
        source(otherConfig).save(binding)
        val other = context.noBackupFilesDir.listFiles()!!.single { it.name.startsWith("site-access-") && it != original }
        original.copyTo(other, overwrite=true)
        assertNull(source(otherConfig).load())
        assertEquals(binding, source().load())
    }
}
