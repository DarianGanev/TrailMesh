package org.trailmesh.app.maps

import android.app.Activity
import org.trailmesh.app.allowedNetwork
import org.trailmesh.app.internetMode
import android.widget.LinearLayout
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
    OFF("Offline only"), WIFI("Wi-Fi only"), ANY("Wi-Fi & mobile data")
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
    val panel = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    val endpoint = reportGateway(activity)
    val status = atlas.text("", 14f, atlas.muted)
    val mode = activity.internetMode
    if (endpoint == null || mode == ReportNetwork.OFF) {
        status.text = if (endpoint == null) "Online reports aren’t available yet. Nearby works offline."
            else "Online reports are off. Change Internet access in Settings."
        panel.addView(status)
        return panel
    }
    if (publishID != null) {
        panel.addView(atlas.text("Anyone can read the location, time, note and signing key on this report.", 15f, atlas.muted))
        lateinit var send: android.view.View
        send = atlas.button("Publish this report", primary = true) {
            send.isEnabled = false
            status.text = "Publishing…"
            scope.launch {
                status.text = transferReport(activity, endpoint, publishID)
                send.isEnabled = true
            }
        }
        panel.addView(send)
    } else {
        status.text = "Checking for public reports…"
        scope.launch {
            status.text = transferReport(activity, endpoint, null)
            refresh()
        }
    }
    panel.addView(status)
    return panel
}

internal fun reportGateway(context: android.content.Context): URI? = runCatching {
    val config = context.assets.open("guides/services.json").bufferedReader().use { org.json.JSONObject(it.readText()) }
    reportEndpoint(config.getString("reportGateway"))
}.getOrNull()

internal suspend fun transferReport(activity: Activity, endpoint: URI, publishID: String?): String =
    withContext(Dispatchers.IO) {
        val network = activity.allowedNetwork() ?: return@withContext "Waiting for an allowed connection."
        try {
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
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            if (publishID != null) "Publication unconfirmed. Retry to check." else "Couldn't update reports. Showing saved reports."
        }
    }
