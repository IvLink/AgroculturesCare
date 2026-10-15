package link.agroculturescare

import android.os.Bundle
import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import link.agroculturescare.navigation.AgroAppEntryPoint
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import java.util.UUID

class MainActivity : ComponentActivity() {
    private var siteRequest by mutableStateOf<String?>(null)
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        siteRequest = if (savedInstanceState != null) savedInstanceState.getString("site_notification_request") else request(intent)
        setContent { AgroAppEntryPoint(siteRequest) { siteRequest = null } }
    }
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        siteRequest = request(intent)
    }
    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("site_notification_request", siteRequest)
        super.onSaveInstanceState(outState)
    }
    private fun request(intent: Intent): String? {
        val uri = intent.data ?: return null
        if (!intent.getBooleanExtra("open_site", false) || uri.scheme != "agroai" || uri.host != "site-event") return null
        val parts = uri.pathSegments
        if (parts.size != 2 || parts[1] !in setOf("active", "recovered")) return null
        try { UUID.fromString(parts[0]) } catch (_: IllegalArgumentException) { return null }
        return "${uri}#${UUID.randomUUID()}"
    }
}
