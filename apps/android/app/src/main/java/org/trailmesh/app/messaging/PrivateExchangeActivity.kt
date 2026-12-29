package org.trailmesh.app.messaging

import android.app.Activity
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.widget.*
import com.google.android.gms.nearby.Nearby
import com.google.android.gms.nearby.connection.*
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.trailmesh.app.AtlasPalette
import org.trailmesh.app.session.ReportNearbyPermissions
import org.trailmesh.app.session.ReportRadioOwner
import java.util.UUID

class PrivateExchangeActivity : Activity() {
    private val scope = MainScope()
    private lateinit var status: TextView
    private lateinit var toggle: Button
    private var session: Session? = null
    private val service = "org.trailmesh.letters.v1"
    private val io = Mutex()
    private val now get() = SystemClock.elapsedRealtime()
    private var extra = emptyList<String>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val palette = AtlasPalette(this)
        val inset = (20 * resources.displayMetrics.density).toInt()
        fun label(value: String, size: Float) = TextView(this).apply {
            textSize = size
            text = value
            setTextColor(palette.ink)
            setPadding(0, inset, 0, inset)
        }
        status = label("Stopped", 16f)
        toggle = Button(this).apply {
            text = "Start exchange"
            isAllCaps = false
            setOnClickListener { if (session == null) start() else stop("Stopped") }
        }
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(inset, inset, inset, inset)
            addView(Button(context).apply { text = "Back"; setOnClickListener { finish() } })
            addView(label("Private exchange", 24f))
            addView(label("Start once and keep this screen open. TrailMesh automatically exchanges messages with nearby phones and carries encrypted packets for up to 24 hours. Nearby phones can recognize your inbox tag across encounters. Public reports stay separate.", 16f))
            addView(status)
            addView(toggle)
        }
        setContentView(ScrollView(this).apply {
            fitsSystemWindows = true
            setBackgroundColor(palette.paper)
            addView(panel)
        })
    }

    private fun start() {
        val sdk = Build.VERSION.SDK_INT
        val missing = (ReportNearbyPermissions.required(sdk) + extra).distinct()
            .filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isNotEmpty()) {
            requestPermissions(ReportNearbyPermissions.forRequest(sdk, missing).toTypedArray(), 1)
            return
        }
        if (!ReportRadioOwner.acquire(this)) {
            status.text = "Stop public Nearby sharing first."
            return
        }
        toggle.text = "Stop exchange"
        status.text = "Opening private queue…"
        val current = Session("TMP1|" + UUID.randomUUID().toString().replace("-", ""), EncounterSchedule())
        session = current
        current.open()
    }

    override fun onRequestPermissionsResult(code: Int, permissions: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(code, permissions, results)
        status.text = if (results.isNotEmpty() && results.all { it == PackageManager.PERMISSION_GRANTED })
            "Ready. Tap Start exchange." else "Allow Nearby permissions in Settings and try again."
    }

    private fun stop(message: String) {
        val current = session ?: return
        session = null
        current.close()
        ReportRadioOwner.release(this)
        status.text = message
        toggle.text = "Start exchange"
    }

    override fun onStop() {
        stop("Stopped when this screen closed.")
        super.onStop()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private inner class Session(val name: String, val schedule: EncounterSchedule) {
        val client = Nearby.getConnectionsClient(applicationContext)
        private val waiting = linkedMapOf<String, String>()
        val live get() = session === this
        var endpoint: String? = null
        var link: PrivateRelay.Link? = null
        lateinit var relay: PrivateRelay
        val pattern = Regex("TMP1[|][0-9a-f]{32}")

        fun open(after: Long = 0) = scope.launch {
            delay(after)
            if (!live) return@launch
            try {
                relay = io.withLock {
                    withContext(Dispatchers.IO) {
                        ContactStore(applicationContext).relay().apply { open(System.currentTimeMillis()) }
                    }
                }
                if (!live) return@launch
                status.text = "Looking for nearby phones…"
                client.startAdvertising(name, service, lifecycle, AdvertisingOptions.Builder()
                    .setStrategy(Strategy.P2P_CLUSTER).setConnectionType(ConnectionType.NON_DISRUPTIVE)
                    .setLowPower(true).build()).addOnFailureListener(::failed)
                client.startDiscovery(service, discovery, DiscoveryOptions.Builder()
                    .setStrategy(Strategy.P2P_CLUSTER).setLowPower(true).build()).addOnFailureListener(::failed)
                while (live) {
                    delay(4000)
                    if (!live) break
                    if (schedule.timedOut(now)) {
                        resumeDiscovery()
                        break
                    }
                    if (endpoint == null) connectNext()
                    link?.let { exchange(it, null) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (live) stop("Couldn’t open the queue or start Nearby. Try again.")
            }
        }

        private fun resumeDiscovery() {
            if (!live) return
            schedule.finish(now)
            // Retire callbacks before stopping Nearby, even when it reuses an endpoint ID.
            val next = Session(name, schedule)
            session = next
            close()
            status.text = "Looking for the next phone…"
            next.open(after = 1500)
        }

        fun close() {
            try {
                client.stopAdvertising()
                client.stopDiscovery()
                client.stopAllEndpoints()
            } catch (_: SecurityException) {
                status.text = "Nearby permission changed."
            }
        }

        private fun linkFailed(error: Exception) {
            val code = (error as? com.google.android.gms.common.api.ApiException)?.statusCode
            if (error is SecurityException || ReportNearbyPermissions.compatibility(Build.VERSION.SDK_INT, code).isNotEmpty()) {
                failed(error)
            } else {
                resumeDiscovery()
            }
        }

        fun failed(error: Exception) {
            if (!live) return
            extra = ReportNearbyPermissions.compatibility(Build.VERSION.SDK_INT,
                (error as? com.google.android.gms.common.api.ApiException)?.statusCode)
            stop("Exchange interrupted. Check Bluetooth and permissions, then try again.")
        }

        private fun connectNext() {
            if (!live || endpoint != null) return
            val (id, remote) = waiting.entries.firstOrNull { schedule.available(it.value, now) } ?: return
            endpoint = id
            schedule.begin(remote, now)
            status.text = "Connecting…"
            try {
                client.requestConnection(name, id, lifecycle, ConnectionOptions.Builder()
                    .setConnectionType(ConnectionType.NON_DISRUPTIVE).setLowPower(true).build())
                    .addOnFailureListener(::linkFailed)
            } catch (error: SecurityException) {
                failed(error)
            }
        }

        val discovery = object : EndpointDiscoveryCallback() {
            override fun onEndpointFound(id: String, info: DiscoveredEndpointInfo) {
                if (!live || !pattern.matches(info.endpointName) || name >= info.endpointName) return
                if (waiting.size < 64) waiting[id] = info.endpointName
                connectNext()
            }

            override fun onEndpointLost(id: String) {
                waiting.remove(id)
                if (endpoint == id && link == null) resumeDiscovery()
            }
        }

        val lifecycle: ConnectionLifecycleCallback = object : ConnectionLifecycleCallback() {
            override fun onConnectionInitiated(id: String, info: ConnectionInfo) {
                if (!live) return
                val remote = info.endpointName
                val incoming = endpoint == null
                if (!pattern.matches(remote) || link != null ||
                    (incoming && remote >= name) || (!incoming && (endpoint != id || waiting[id] != remote))) {
                    client.rejectConnection(id)
                    return
                }
                if (incoming) schedule.begin(remote, now)
                endpoint = id
                client.acceptConnection(id, payloads).addOnFailureListener(::linkFailed)
            }
            override fun onConnectionResult(id: String, result: ConnectionResolution) {
                if (!live || endpoint != id) return
                if (!result.status.isSuccess) return resumeDiscovery()
                status.text = "Connected · Check chats for delivery status."
                schedule.activity(now)
                link = relay.Link()
                send(id, relay.hello(System.currentTimeMillis()))
            }
            override fun onDisconnected(id: String) {
                if (live && endpoint == id) resumeDiscovery()
            }
        }

        val payloads = object : PayloadCallback() {
            override fun onPayloadReceived(id: String, payload: Payload) {
                if (!live || endpoint != id) return
                if (payload.type != Payload.Type.BYTES) return resumeDiscovery()
                val data = payload.asBytes() ?: return resumeDiscovery()
                schedule.activity(now)
                link?.let { exchange(it, data) }
            }
            override fun onPayloadTransferUpdate(id: String, update: PayloadTransferUpdate) {
                if (live && endpoint == id && update.status in listOf(PayloadTransferUpdate.Status.FAILURE,
                        PayloadTransferUpdate.Status.CANCELED)) resumeDiscovery()
            }
        }

        fun exchange(current: PrivateRelay.Link, data: ByteArray?) {
            scope.launch {
                try {
                    val frames = io.withLock {
                        if (!live || current !== link) return@launch
                        withContext(Dispatchers.IO) {
                            val now = System.currentTimeMillis()
                            if (data == null) current.offers(now) else current.receive(data, now)
                        }
                    }
                    if (live && frames.isNotEmpty()) {
                        schedule.activity(now)
                        frames.forEach { send(requireNotNull(endpoint), it) }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    if (live) stop("Couldn’t complete exchange. Check storage and try again.")
                }
            }
        }

        fun send(id: String, data: ByteArray) {
            client.sendPayload(id, Payload.fromBytes(data)).addOnFailureListener(::linkFailed)
        }
    }
}
