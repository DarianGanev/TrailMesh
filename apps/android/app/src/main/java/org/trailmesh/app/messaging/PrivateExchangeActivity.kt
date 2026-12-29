package org.trailmesh.app.messaging

import android.app.Activity
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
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
            addView(label("Keep this screen open on each phone. Exchange queued messages and carry encrypted packets for other hikers for up to 24 hours. Nearby phones can recognize your inbox tag across encounters. Public reports stay separate.", 16f))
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
        val current = Session()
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

    private inner class Session {
        val client = Nearby.getConnectionsClient(applicationContext)
        val name = "TMP1|" + UUID.randomUUID().toString().replace("-", "")
        val live get() = session === this
        var endpoint: String? = null
        var link: PrivateRelay.Link? = null
        lateinit var relay: PrivateRelay
        val pattern = Regex("TMP1[|][0-9a-f]{32}")

        fun open() = scope.launch {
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
                    link?.let { exchange(it, null) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (live) stop("Couldn’t open the queue or start Nearby. Try again.")
            }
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

        fun failed(error: Exception) {
            if (!live) return
            extra = ReportNearbyPermissions.compatibility(Build.VERSION.SDK_INT,
                (error as? com.google.android.gms.common.api.ApiException)?.statusCode)
            stop("Exchange interrupted. Check Bluetooth and permissions, then try again.")
        }

        val discovery = object : EndpointDiscoveryCallback() {
            override fun onEndpointFound(id: String, info: DiscoveredEndpointInfo) {
                if (!live || endpoint != null || !pattern.matches(info.endpointName) || name >= info.endpointName) return
                endpoint = id
                client.requestConnection(name, id, lifecycle, ConnectionOptions.Builder()
                    .setConnectionType(ConnectionType.NON_DISRUPTIVE).setLowPower(true).build())
                    .addOnFailureListener(::failed)
            }
            override fun onEndpointLost(id: String) {}
        }

        val lifecycle: ConnectionLifecycleCallback = object : ConnectionLifecycleCallback() {
            override fun onConnectionInitiated(id: String, info: ConnectionInfo) {
                if (!live) return
                if (!pattern.matches(info.endpointName) || name == info.endpointName ||
                    (endpoint != null && endpoint != id) || link != null) {
                    client.rejectConnection(id)
                    return
                }
                endpoint = id
                client.acceptConnection(id, payloads).addOnFailureListener(::failed)
            }
            override fun onConnectionResult(id: String, result: ConnectionResolution) {
                if (!live || endpoint != id) return
                if (!result.status.isSuccess) return stop("Couldn’t connect. Try again.")
                status.text = "Connected · Check chats for delivery status."
                link = relay.Link()
                send(id, relay.hello(System.currentTimeMillis()))
            }
            override fun onDisconnected(id: String) {
                if (live && endpoint == id) stop("Phone disconnected. Start again for the next exchange.")
            }
        }

        val payloads = object : PayloadCallback() {
            override fun onPayloadReceived(id: String, payload: Payload) {
                if (!live || endpoint != id) return
                val data = payload.asBytes() ?: return stop("Unsupported data. Exchange stopped.")
                link?.let { exchange(it, data) }
            }
            override fun onPayloadTransferUpdate(id: String, update: PayloadTransferUpdate) {
                if (live && endpoint == id && update.status in listOf(PayloadTransferUpdate.Status.FAILURE,
                        PayloadTransferUpdate.Status.CANCELED)) stop("Transfer interrupted. Try again.")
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
                    if (live) frames.forEach { send(requireNotNull(endpoint), it) }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    if (live) stop("Couldn’t complete exchange. Check storage and try again.")
                }
            }
        }

        fun send(id: String, data: ByteArray) {
            client.sendPayload(id, Payload.fromBytes(data)).addOnFailureListener(::failed)
        }
    }
}
