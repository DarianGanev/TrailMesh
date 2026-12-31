package org.trailmesh.foregroundprobe

import com.google.android.gms.nearby.connection.*

private const val ACK_TIMEOUT = 15_000L
private const val FINISH_TIMEOUT = 5_000L

internal fun ProbeSessionService.payloadCallback(link: ProbeLink) = object : PayloadCallback() {
    override fun onPayloadReceived(endpointId: String, payload: Payload) = onLinkMain(link) {
        if (!current(link) || endpointId != link.endpoint) return@onLinkMain
        if (!link.exchange.acceptPacket()) {
            event(link, "peer_frame_limit")
            if (!current(link)) return@onLinkMain
            val peer = link.peer
            if (!durable { ledger!!.abandon(peer.sessionID) }) return@onLinkMain
            depart(link)
            if (!active) return@onLinkMain
            status("Peer sent too many frames. Other cluster links continue; Resume can retry saved progress.")
            return@onLinkMain
        }
        val bytes = payload.asBytes() ?: run {
            client.cancelPayload(payload.id)
            event(link, "invalid_frame", "reason" to "non_bytes_cancelled")
            return@onLinkMain
        }
        try {
            when {
                ForegroundFrame.isHelloMessage(bytes) -> hello(link, ForegroundFrame.decodeHelloMessage(bytes))
                ForegroundFrame.isFinishMessage(bytes) -> finish(link, ForegroundFrame.decodeFinishMessage(bytes))
                ForegroundFrame.isSessionAckMessage(bytes) -> acknowledge(link, ForegroundFrame.decodeSessionAckMessage(bytes))
                else -> receive(link, ForegroundFrame.decodeSessionDataMessage(bytes))
            }
        } catch (_: IllegalArgumentException) { event(link, "invalid_frame", "reason" to "validation_failed") }
    }
    override fun onPayloadTransferUpdate(endpointId: String, update: PayloadTransferUpdate) = onLinkMain(link) {
        if (!current(link) || endpointId != link.endpoint) return@onLinkMain
        if (update.status == PayloadTransferUpdate.Status.IN_PROGRESS) return@onLinkMain
        val transfer = link.transfers.remove(update.payloadId) ?: return@onLinkMain
        if (!scope.accepts(transfer.token, endpointId)) return@onLinkMain
        if (update.status == PayloadTransferUpdate.Status.SUCCESS) {
            if (transfer.purpose == "finish_ack") { link.exchange.finishAckDelivered(); maybeCompletePeer(link) }
        } else if (transfer.purpose == "data") {
            if (link.pendingSend?.serial == transfer.sendSerial) retryAttempt(link, "payload_transfer_failed")
        } else if (transfer.purpose == "hello" || transfer.purpose == "finish") {
            recover(link, "control_transfer_failed")
        } else event(link, "acknowledgement_transfer_failed")
    }
}

private fun ProbeSessionService.hello(link: ProbeLink, value: ForegroundFrame.HelloMessage) {
    if (link.helloReceived) return
    link.exchange.hello(value, localContext(), link.peer)
    cancel(link, "hello")
    event(link, "hello_validated")
    if (link.connected) sendNext(link)
}

private fun ProbeSessionService.receive(link: ProbeLink, value: ForegroundFrame.SessionDataMessage) {
    require(link.helloReceived && value.sessionID == link.peer.sessionID &&
        value.attemptIndex in 0 until SessionLedger.ATTEMPTS && value.frame.payload.size == localContext().payloadSize)
    val expected = ForegroundFrame.makeTestPayload(localContext().payloadSize, value.attemptIndex)
    val matches = expected.contentEquals(value.frame.payload)
    val previous = ledger!!.peer(value.sessionID)!!.incoming[value.attemptIndex]
    val accepted = if (previous != 0) previous == 1 else matches
    val evidence = evidence(link, if (previous != 0) "payload_duplicate" else "payload_received", "attempt_index" to "${value.attemptIndex}",
        "payload_size_bytes" to "${value.frame.payload.size}", "success" to "$accepted",
        "direction" to direction(link, false), "expected_sha256" to ForegroundFrame.sha256Hex(expected),
        "received_sha256" to ForegroundFrame.hex(value.frame.digest))
    if (!durable { ledger!!.receive(value.sessionID, value.attemptIndex, matches, evidence) }) return
    if (previous == 0 && accepted && link.timers.containsKey("finish_wait")) {
        schedule(link, "finish_wait", 60_000) { recover(link, "reciprocal_progress_timeout") }
    }
    if (!current(link)) return
    sendControl(link, ForegroundFrame.encodeSessionAckMessage(value.sessionID, value.attemptIndex,
        accepted, value.frame.digest), "ack")
    publish()
}

private fun ProbeSessionService.acknowledge(link: ProbeLink, value: ForegroundFrame.SessionAckMessage) {
    if (link.pendingSend == null) return
    if (!link.exchange.matchesAck(value, localContext().sessionID)) {
        event(link, "stale_acknowledgement_ignored")
        return
    }
    completeAttempt(link, value.accepted, if (value.accepted) "acknowledged" else "peer_rejected", value.digest)
}

internal fun ProbeSessionService.sendNext(link: ProbeLink) {
    if (!current(link) || !link.connected || !link.helloReceived || link.pendingSend != null) return
    val peer = ledger!!.peer(link.peer.sessionID)!!
    if (peer.nextOutgoing >= SessionLedger.ATTEMPTS) { sendFinish(link); return }
    if (peer.transmissions >= SessionLedger.MAX_TRANSMISSIONS) { completeAttempt(link, false, "transmission_limit"); return }
    if (!durable { ledger!!.beginTransmission(peer.sessionID) }) return
    val bytes = ForegroundFrame.makeTestPayload(localContext().payloadSize, peer.nextOutgoing)
    val pending = link.exchange.beginSend(peer.nextOutgoing, ForegroundFrame.sha256(bytes))
    event(link, "payload_sent", "attempt_index" to "${pending.index}", "transmission" to "${peer.transmissions + 1}",
        "payload_size_bytes" to "${bytes.size}", "direction" to direction(link, true), "expected_sha256" to ForegroundFrame.hex(pending.digest))
    if (!current(link)) return
    sendBytes(link, ForegroundFrame.encodeSessionDataMessage(localContext().sessionID, pending.index, bytes), "data", pending.serial)
    schedule(link, "ack", ACK_TIMEOUT) { if (link.pendingSend?.serial == pending.serial) retryAttempt(link, "acknowledgement_timeout") }
}

private fun ProbeSessionService.retryAttempt(link: ProbeLink, reason: String) {
    if (!current(link) || link.pendingSend == null) return
    val peer = ledger!!.peer(link.peer.sessionID)!!
    if (peer.transmissions >= SessionLedger.MAX_TRANSMISSIONS) completeAttempt(link, false, reason)
    else {
        cancel(link, "ack")
        link.exchange.clearPending()
        event(link, "attempt_retry", "reason" to reason)
        schedule(link, "next_send", 300) { sendNext(link) }
    }
}

private fun ProbeSessionService.completeAttempt(link: ProbeLink, success: Boolean, reason: String, receivedDigest: ByteArray? = null) {
    val peer = link.peer
    val index = ledger!!.peer(peer.sessionID)!!.nextOutgoing
    cancel(link, "ack")
    val digest = ForegroundFrame.sha256(ForegroundFrame.makeTestPayload(localContext().payloadSize, index))
    val result = evidence(link, "attempt_result", "attempt_index" to "$index", "payload_size_bytes" to "${localContext().payloadSize}",
        "direction" to direction(link, true), "success" to "$success", "failure_reason" to if (success) "none" else reason,
        "expected_sha256" to ForegroundFrame.hex(digest), "received_sha256" to (receivedDigest?.let(ForegroundFrame::hex) ?: "unavailable"))
    if (!durable { ledger!!.completeOutgoing(peer.sessionID, success, result) }) return
    link.exchange.clearPending()
    link.transfers.entries.removeAll { it.value.purpose == "data" }
    schedule(link, "next_send", 100) { sendNext(link) }
    publish()
}

private fun ProbeSessionService.sendFinish(link: ProbeLink) {
    if (!active || link.localFinishAcknowledged || link.timers.containsKey("finish")) { maybeCompletePeer(link); return }
    if (link.finishTransmissions >= SessionLedger.MAX_TRANSMISSIONS) { recover(link, "finish_timeout"); return }
    val peer = ledger!!.peer(link.peer.sessionID)!!
    if (peer.nextOutgoing != SessionLedger.ATTEMPTS) return
    link.finishTransmissions++
    sendControl(link, ForegroundFrame.encodeFinishMessage(localContext().sessionID, peer.sessionID, false,
        peer.successfulOutgoing, peer.failedOutgoing), "finish")
    schedule(link, "finish", FINISH_TIMEOUT) { sendFinish(link) }
}

private fun ProbeSessionService.finish(link: ProbeLink, value: ForegroundFrame.FinishMessage) {
    require(link.helloReceived && value.sessionID == link.peer.sessionID && value.peerSessionID == localContext().sessionID)
    val peer = ledger!!.peer(link.peer.sessionID)!!
    if (value.acknowledgement) {
        link.exchange.finishAck(value, localContext().sessionID, peer)
        cancel(link, "finish")
        event(link, "finish_acknowledged")
    } else {
        if (!durable { ledger!!.remoteFinished(peer.sessionID, value.successfulAttempts, value.failedAttempts) }) return
        cancel(link, "departure")
        link.finishingGrace = false
        link.exchange.remoteFinished()
        event(link, "remote_finished", "successful_attempts" to "${value.successfulAttempts}", "failed_attempts" to "${value.failedAttempts}")
        if (!current(link)) return
        sendControl(link, ForegroundFrame.encodeFinishMessage(localContext().sessionID, peer.sessionID, true,
            value.successfulAttempts, value.failedAttempts), "finish_ack")
    }
    maybeCompletePeer(link)
}

private fun ProbeSessionService.maybeCompletePeer(link: ProbeLink) {
    if (!current(link) || !link.connected || link.finishingGrace) return
    val complete = ledger!!.peer(link.peer.sessionID)!!.nextOutgoing == SessionLedger.ATTEMPTS
    if (!link.exchange.canDepart(complete) || link.transfers.values.any { it.purpose == "finish_ack" }) {
        if (complete && !link.timers.containsKey("finish_wait")) schedule(link, "finish_wait", 60_000) { recover(link, "reciprocal_progress_timeout") }
        return
    }
    cancel(link, "finish_wait")
    link.finishingGrace = true
    schedule(link, "departure", 2_000) {
        val peer = link.peer
        if (!link.exchange.canDepart(ledger!!.peer(peer.sessionID)!!.nextOutgoing == SessionLedger.ATTEMPTS) ||
            link.transfers.values.any { it.purpose == "finish_ack" }) {
            link.finishingGrace = false
            maybeCompletePeer(link)
            return@schedule
        }
        if (!durable { ledger!!.markComplete(peer.sessionID) }) return@schedule
        event(link, "peer_batch_complete", "sent_successes" to "${ledger!!.peer(peer.sessionID)!!.successfulOutgoing}",
            "sent_failures" to "${ledger!!.peer(peer.sessionID)!!.failedOutgoing}",
            "received_unique" to "${ledger!!.peer(peer.sessionID)!!.receivedAccepted}")
        if (!current(link)) return@schedule
        status("Peer finished. Other cluster links continue; finding the next compatible peer.")
        depart(link)
    }
}

internal fun ProbeSessionService.sendControl(link: ProbeLink, bytes: ByteArray, purpose: String) { if (current(link)) sendBytes(link, bytes, purpose) }
private fun ProbeSessionService.sendBytes(link: ProbeLink, bytes: ByteArray, purpose: String, serial: Long? = null) {
    if (!current(link)) return
    if (link.transfers.size >= 64) { recover(link, "pending_payload_limit"); return }
    val endpoint = link.endpoint
    val token = link.token
    val payload = Payload.fromBytes(bytes)
    link.transfers[payload.id] = ProbeTransfer(token, purpose, serial)
    client.sendPayload(endpoint, payload).addOnFailureListener { onMain {
        val transfer = link.transfers.remove(payload.id) ?: return@onMain
        if (!scope.accepts(transfer.token, endpoint)) return@onMain
        event(link, "payload_send_failed", "kind" to purpose)
        if (purpose == "data" && link.pendingSend?.serial == serial) retryAttempt(link, "payload_send_failed")
        else if (purpose == "hello" || purpose == "finish") recover(link, "control_send_failed")
    } }
}
