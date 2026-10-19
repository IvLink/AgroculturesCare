package link.agroculturescare.push

import android.app.Application
import android.app.NotificationManager
import kotlinx.coroutines.test.runTest
import link.agroculturescare.domain.PushAvailabilityProvider
import link.agroculturescare.greenhouse.model.PushBinding
import link.agroculturescare.greenhouse.model.SiteApiConfig
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import javax.crypto.spec.SecretKeySpec
import kotlin.test.*

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], application = Application::class, shadows = [FaithfulAtomicFileShadow::class])
internal class PushStorageAndNotificationTest {
    private val context: Application get() = RuntimeEnvironment.getApplication()
    private val config = SiteApiConfig("https://qa.invalid", "zone-1")
    private val key = PushKeyProvider { SecretKeySpec(ByteArray(32) { 42 }, "AES") }
    private val binding = PushBinding("qa-install", "zone-1", "synthetic-secret-credential-not-a-real-key", true,
        siteId = "899c315e-8343-4b8e-bc20-56921d9252fd")
    private val availability = object : PushAvailabilityProvider {
        override fun supported() = true
        override fun permissionGranted() = true
    }
    private val payload = mapOf("version" to "1", "zone_id" to "zone-1", "site_id" to binding.siteId,
        "event_id" to "465878b9-4681-4499-a3fa-58191f6c008d", "phase" to "active", "rule" to "overheat",
        // Receipt pruning uses wall-clock age; an October 12 literal expires after October 19.
        "event_time" to kotlin.time.Instant.fromEpochMilliseconds(System.currentTimeMillis()).toString())

    @Test
    fun `when atomic file is replaced then completed bytes are current`() {
        val file = android.util.AtomicFile(java.io.File(context.noBackupFilesDir, "qa-atomic.json"))
        for (value in listOf("first", "second")) {
            val output = file.startWrite()
            output.write(value.toByteArray())
            file.finishWrite(output)
            assertEquals(value, file.openRead().use { it.readBytes().decodeToString() })
        }
    }

    @Test
    fun `when binding persists then ciphertext is private and reopen preserves scoped data`() = runTest {
        val source = AndroidPushLocalSource(context, config, key)
        source.save(binding)
        assertEquals(binding, AndroidPushLocalSource(context, config, key).load())
        val files = context.noBackupFilesDir.listFiles()!!.filter { it.name.startsWith("site-push-") }
        assertTrue(files.isNotEmpty())
        assertTrue(files.all { !it.readText().contains(binding.credential) })
        assertNull(AndroidPushLocalSource(context, config.copy(baseUrl = "https://other.invalid"), key).load())
        assertNull(AndroidPushLocalSource(context, config.copy(zoneId = "zone-2"), key).load())
        assertFalse(binding.toString().contains(binding.credential))
    }
    @Test
    fun `when optout changed record then older CAS cannot restore consent and clearing preserves identity`() = runTest {
        val source = AndroidPushLocalSource(context, config, key)
        source.save(binding)
        val disabled = binding.copy(enabled = false, syncPending = true)
        source.save(disabled)
        assertEquals(disabled, source.load(), "Opt-out must be readable before any compare-and-set")
        assertFalse(source.compareAndSet(binding, binding.copy(syncPending = false)))
        assertEquals(disabled, source.load())
        assertTrue(source.compareAndSet(disabled, null))
        assertNull(source.load())
        assertEquals(binding.installationId, source.installationId())
    }
    @Test
    fun `when duplicate and out of order phases arrive then recovery replaces activation and cannot roll back`() = runTest {
        val source = AndroidPushLocalSource(context, config, key); source.save(binding)
        val poster = SiteNotificationPoster(context, source, availability)
        val manager = context.getSystemService(NotificationManager::class.java)
        poster.post(payload); poster.post(payload)
        assertEquals(1, manager.activeNotifications.size)
        poster.post(payload + ("phase" to "recovered"))
        assertEquals(1, manager.activeNotifications.size)
        val recovered = manager.activeNotifications.single().notification.extras.getCharSequence("android.text").toString()
        assertTrue(recovered.startsWith("Норма восстановлена"))
        poster.post(payload)
        assertEquals(recovered, manager.activeNotifications.single().notification.extras.getCharSequence("android.text").toString())
        SiteNotificationPoster(context, AndroidPushLocalSource(context, config, key), availability).post(payload)
        assertEquals(recovered, manager.activeNotifications.single().notification.extras.getCharSequence("android.text").toString())
    }
    @Test
    fun `when wrong site zone permission or local optout then no notification is posted`() = runTest {
        val source = AndroidPushLocalSource(context, config, key); source.save(binding)
        val poster = SiteNotificationPoster(context, source, availability)
        poster.post(payload + ("site_id" to "other-site")); poster.post(payload + ("zone_id" to "zone-2"))
        assertEquals(0, context.getSystemService(NotificationManager::class.java).activeNotifications.size)
        val denied = object : PushAvailabilityProvider {
            override fun supported() = true
            override fun permissionGranted() = false
        }
        SiteNotificationPoster(context, source, denied).post(payload)
        source.save(binding.copy(enabled = false)); poster.post(payload)
        assertEquals(0, context.getSystemService(NotificationManager::class.java).activeNotifications.size)
    }
    @Test
    fun `when USB activation and recovery arrive then localized link notification replaces same episode`() = runTest {
        val source = AndroidPushLocalSource(context, config, key); source.save(binding)
        val poster = SiteNotificationPoster(context, source, availability)
        val manager = context.getSystemService(NotificationManager::class.java)
        val usb = payload + ("rule" to "usb_disconnected")
        poster.post(usb)
        assertEquals("Нет свежих данных Pico/USB", manager.activeNotifications.single().notification.extras.getCharSequence("android.title").toString())
        poster.post(usb + ("phase" to "recovered"))
        val restored = manager.activeNotifications.single()
        assertEquals(usb["event_id"],restored.tag)
        assertEquals("Свежие данные Pico/USB восстановлены",restored.notification.extras.getCharSequence("android.title").toString())
        poster.post(usb)
        assertEquals("Свежие данные Pico/USB восстановлены",manager.activeNotifications.single().notification.extras.getCharSequence("android.title").toString())
    }
}
