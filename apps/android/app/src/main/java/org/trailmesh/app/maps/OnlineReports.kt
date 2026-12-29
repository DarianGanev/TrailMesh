package org.trailmesh.app.maps

import android.app.Activity
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.text.InputType
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import java.net.URI
import java.util.Base64
import javax.net.ssl.HttpsURLConnection
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.trailmesh.app.session.ProductReportAccess
import org.trailmesh.app.AtlasUi
import org.trailmesh.app.persistence.ReportRepository
import org.trailmesh.app.persistence.StoreOutcome

internal enum class ReportNetwork(val label: String) {
    OFF("Offline only"), WIFI("Wi-Fi only"), ANY("Wi-Fi and mobile data")
}

internal fun reportEndpoint(address: String): URI {
    val uri = URI(address.trim())
    require(uri.scheme == "https" && uri.host != null && uri.userInfo == null &&
        uri.path in listOf("", "/") && uri.query == null && uri.fragment == null)
    return uri.resolve("/v1/reports")
}

internal suspend fun importFeed(db: ReportRepository, lines: List<String>, clock: () -> Long): String {
    require(lines.size <= 32)
    var saved = 0
    var skipped = 0
    for (line in lines) {
        currentCoroutineContext().ensureActive()
        val wire = runCatching { Base64.getDecoder().decode(line) }.getOrNull()
        if (wire == null || wire.size !in 1..8192) {
            skipped++
            continue
        }
        when (db.ingestOnline(wire, clock)) {
            is StoreOutcome.Stored -> saved++
            is StoreOutcome.Rejected -> skipped++
            is StoreOutcome.Duplicate -> Unit
        }
    }
    return "New reports saved: $saved. Rejected: $skipped."
}

internal fun onlineReports(
    activity: Activity, atlas: AtlasUi, scope: CoroutineScope, publishID: String? = null,
    refresh: () -> Unit,
): LinearLayout {
    val prefs = activity.getSharedPreferences("onlineReports", Activity.MODE_PRIVATE)
    val panel = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    val modes = RadioGroup(activity)
    val address = EditText(activity).apply {
        hint = "https://your-server"
        setText(prefs.getString("server", ""))
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        setSingleLine()
        setTextColor(atlas.muted)
    }
    val status = atlas.text("", 15f)
    val options = ReportNetwork.entries
    val buttons = options.map { mode ->
        RadioButton(activity).apply {
            text = mode.label
            setTextColor(atlas.muted)
            modes.addView(this)
            isChecked = mode.name == prefs.getString("mode", "OFF")
        }
    }
    val action = atlas.button(if (publishID == null) "Download recent reports" else "Publish this report", primary = true) {}
    fun selected() = options.getOrNull(buttons.indexOfFirst { it.isChecked }) ?: ReportNetwork.OFF
    fun enable(idle: Boolean) {
        buttons.forEach { it.isEnabled = idle }
        address.isEnabled = idle && selected() != ReportNetwork.OFF
        action.isEnabled = address.isEnabled
    }
    modes.setOnCheckedChangeListener { _, _ ->
        prefs.edit().putString("mode", selected().name).apply()
        enable(true)
    }
    enable(true)
    panel.addView(modes)
    panel.addView(address)
    val explanation = if (publishID == null) "Fetch up to 32 public reports. Nothing is uploaded."
        else "Anyone can read the location, time, note and signing key on this report. Only publish to a server you trust."
    panel.addView(atlas.text(explanation, 15f, atlas.muted))
    panel.addView(action)
    panel.addView(status)
    action.setOnClickListener {
        val mode = selected()
        if (mode == ReportNetwork.OFF) return@setOnClickListener
        if (prefs.getString("mode", "OFF") != mode.name) {
            status.text = "Network settings changed. Select the connection again."
            return@setOnClickListener
        }
        val endpoint = runCatching { reportEndpoint(address.text.toString()) }.getOrNull()
        if (endpoint == null) {
            status.text = "Enter the HTTPS address of a TrailMesh server."
            return@setOnClickListener
        }
        prefs.edit().putString("server", "https://" + endpoint.rawAuthority).apply()
        enable(false)
        status.text = "Connecting…"
        scope.launch {
            try {
                status.text = withContext(Dispatchers.IO) {
                    val manager = activity.getSystemService(ConnectivityManager::class.java)
                    val network = manager.activeNetwork ?: return@withContext "No network available."
                    val capabilities = manager.getNetworkCapabilities(network)
                    if (mode == ReportNetwork.WIFI && (capabilities?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) != true ||
                            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR))) {
                        return@withContext "Connect to Wi-Fi to continue."
                    }
                    val db = ProductReportAccess.open(activity.applicationContext)
                    try {
                        val connection = network.openConnection(endpoint.toURL()) as HttpsURLConnection
                        try {
                            connection.instanceFollowRedirects = false
                            connection.connectTimeout = 10000
                            connection.readTimeout = 15000
                            connection.useCaches = false
                            if (publishID != null) {
                                val report = db.loadForExchange(publishID, System.currentTimeMillis())
                                    ?: return@withContext "This report is no longer available."
                                connection.doOutput = true
                                connection.setRequestProperty("Content-Type", "application/json")
                                connection.setFixedLengthStreamingMode(report.wire.size)
                                connection.outputStream.use { it.write(report.wire) }
                                when {
                                    connection.responseCode !in 200..201 -> "Server declined the report."
                                    connection.getHeaderField("TrailMesh-Feed") != "1" -> "Publication unconfirmed. Check the server."
                                    else -> "Published."
                                }
                            } else {
                                check(connection.responseCode == 200 && connection.getHeaderField("TrailMesh-Feed") == "1")
                                val lines = connection.inputStream.use { input ->
                                    val bytes = ByteArray(350001)
                                    var count = 0
                                    while (count < bytes.size) {
                                        currentCoroutineContext().ensureActive()
                                        val n = input.read(bytes, count, bytes.size - count)
                                        if (n < 0) break
                                        count += n
                                    }
                                    require(count < bytes.size)
                                    String(bytes, 0, count, Charsets.US_ASCII).trimEnd().lineSequence().filter { it.isNotEmpty() }.take(33).toList()
                                }
                                importFeed(db, lines, System::currentTimeMillis)
                            }
                        } finally { connection.disconnect() }
                    } finally { db.close() }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                status.text = if (publishID != null) "Publication unconfirmed. Retry to check." else "Download interrupted. Check the server and try again."
            } finally {
                enable(true)
                if (publishID == null) refresh()
            }
        }
    }
    return panel
}
