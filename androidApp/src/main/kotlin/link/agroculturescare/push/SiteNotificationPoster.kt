package link.agroculturescare.push

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.app.NotificationCompat
import link.agroculturescare.MainActivity
import link.agroculturescare.R
import org.json.JSONObject
import java.util.UUID
import kotlin.time.Instant
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import link.agroculturescare.domain.PushAvailabilityProvider
import link.agroculturescare.core.error.rethrowIfUnrecoverable

class SiteNotificationPoster(private val context: Context, private val store: AndroidPushLocalSource,
    private val availability: PushAvailabilityProvider) {
    private val receipts = android.util.AtomicFile(java.io.File(context.noBackupFilesDir, "site-push-receipts.json"))
    private val lock = Any()
    fun post(data: Map<String, String>) = synchronized(lock) {
        val binding = store.bindingSnapshot() ?: return@synchronized
        if (!binding.enabled || binding.siteId.isBlank() || !availability.permissionGranted() || data["zone_id"] != binding.zoneId || data["site_id"] != binding.siteId || data["version"] != "1") return@synchronized
        val id = data["event_id"] ?: return@synchronized
        try { UUID.fromString(id) } catch (_: IllegalArgumentException) { return@synchronized }
        val phase = data["phase"] ?: return@synchronized
        if (phase !in setOf("active", "recovered")) return@synchronized
        val title = when (data["rule"]) {
            "overheat" -> R.string.site_push_overheat
            "cold_soil" -> R.string.site_push_cold_soil
            "dry_soil" -> R.string.site_push_dry_soil
            "usb_disconnected" -> if (phase == "active") R.string.site_push_usb_disconnected else R.string.site_push_usb_recovered
            else -> return@synchronized
        }
        val time = try { Instant.parse(data["event_time"] ?: return@synchronized) } catch (_: IllegalArgumentException) { return@synchronized }
        val history = try { receipts.openRead().use { JSONObject(it.readBytes().decodeToString()) } } catch (failure: Exception) { failure.rethrowIfUnrecoverable(); JSONObject() }
        val key = "$id:$phase"
        if (history.has(key) || (phase == "active" && history.has("$id:recovered"))) return@synchronized
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, context.getString(R.string.site_push_channel), NotificationManager.IMPORTANCE_HIGH))
        val local = time.toLocalDateTime(TimeZone.currentSystemDefault())
        val stamp = "%02d.%02d %02d:%02d:%02d".format(local.day, local.monthNumber, local.hour, local.minute, local.second)
        val text = context.getString(if (phase == "active") R.string.site_push_active else R.string.site_push_recovered, stamp)
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            this.data = Uri.parse("agroai://site-event/$id/$phase")
            putExtra("open_site", true)
        }
        val pending = PendingIntent.getActivity(context, id.hashCode(), intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val notification = NotificationCompat.Builder(context, CHANNEL).setSmallIcon(R.drawable.ic_stat_site_event)
            .setContentTitle(context.getString(title)).setContentText(text).setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(pending).setAutoCancel(true).build()
        manager.notify(id, 0, notification) // Recovery replaces activation for this episode, not an unrelated event.
        history.put(key, time.toEpochMilliseconds())
        val cutoff = System.currentTimeMillis() - 7 * 24 * 60 * 60 * 1000L
        history.keys().asSequence().toList().filter { history.optLong(it) < cutoff }.forEach(history::remove)
        val output = receipts.startWrite()
        try { output.write(history.toString().toByteArray()); receipts.finishWrite(output) }
        catch (failure: Throwable) { receipts.failWrite(output); throw failure }
    }
    private companion object { const val CHANNEL = "site-events" }
}
