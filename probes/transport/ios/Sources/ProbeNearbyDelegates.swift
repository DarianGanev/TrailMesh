import Foundation
import Combine
import NearbyConnections
import UIKit

extension ProbeModel: DiscovererDelegate, AdvertiserDelegate, ConnectionManagerDelegate {
    func discoverer(_ discoverer: Discoverer, didFind endpointID: EndpointID, with context: Data) {
        guard self.discoverer === discoverer, mayStartWork, !finishingInBackground,
              let remote = ProbePeerContext.parse(context), let localContext,
              localContext.isCompatible(with: remote), localContext.canInitiate(to: remote) else { return }
        let candidate = ProbePeerCandidate(endpointID: endpointID, context: remote)
        guard candidateMayContinue(candidate) else { return }
        _ = pool.offer(candidate)
        fillSlots()
    }

    func discoverer(_ discoverer: Discoverer, didLose endpointID: EndpointID) {
        guard self.discoverer === discoverer else { return }
        pool.removeWaiting(endpointID: endpointID)
        refreshPublishedState()
        // Discovery loss does not establish that an existing connection has failed.
    }

    func advertiser(_ advertiser: Advertiser, didReceiveConnectionRequestFrom endpointID: EndpointID,
                    with context: Data, connectionRequestHandler: @escaping (Bool) -> Void) {
        guard self.advertiser === advertiser, mayStartWork, !finishingInBackground,
              let manager = connectionManager, let localContext,
              let remote = ProbePeerContext.parse(context), remote.canInitiate(to: localContext) else {
            connectionRequestHandler(false); return
        }
        let candidate = ProbePeerCandidate(endpointID: endpointID, context: remote)
        guard candidateIsEligible(candidate), let reservation = pool.reserveIncoming(candidate),
              makeLink(reservation, manager: manager) != nil else { connectionRequestHandler(false); return }
        connectionRequestHandler(true)
    }

    func connectionManager(_ connectionManager: ConnectionManager, didReceive verificationCode: String,
                           from endpointID: EndpointID, verificationHandler: @escaping (Bool) -> Void) {
        guard self.connectionManager === connectionManager, let link = links[endpointID], isCurrent(link), mayStartWork else {
            verificationHandler(false); return
        }
        // Automatic verification remains limited to generated synthetic test bytes.
        let saved = record("sdk_verification_code_auto_accepted_test_mode", fields: ["peer_session_id": link.remote])
        verificationHandler(saved && isCurrent(link))
    }

    func connectionManager(_ connectionManager: ConnectionManager, didReceive data: Data,
                           withID payloadID: PayloadID, from endpointID: EndpointID) {
        guard self.connectionManager === connectionManager else { return }
        links[endpointID]?.receive(data)
    }

    func connectionManager(_ connectionManager: ConnectionManager, didReceive stream: InputStream, withID payloadID: PayloadID,
                           from endpointID: EndpointID, cancellationToken token: CancellationToken) {
        token.cancel()
        guard self.connectionManager === connectionManager else { return }
        links[endpointID]?.rejectUnsupportedPayload()
    }

    func connectionManager(_ connectionManager: ConnectionManager, didStartReceivingResourceWithID payloadID: PayloadID,
                           from endpointID: EndpointID, at localURL: URL, withName name: String, cancellationToken token: CancellationToken) {
        token.cancel()
        guard self.connectionManager === connectionManager else { return }
        links[endpointID]?.rejectUnsupportedPayload()
    }

    func connectionManager(_ connectionManager: ConnectionManager, didReceiveTransferUpdate update: TransferUpdate,
                           from endpointID: EndpointID, forPayload payloadID: PayloadID) {
        guard self.connectionManager === connectionManager, let link = links[endpointID] else { return }
        switch update {
        case .failure, .canceled: link.transferUpdated(payloadID: payloadID, succeeded: false)
        case .success: link.transferUpdated(payloadID: payloadID, succeeded: true)
        case .progress: break
        }
    }

    func connectionManager(_ connectionManager: ConnectionManager, didChangeTo state: ConnectionState, for endpointID: EndpointID) {
        guard self.connectionManager === connectionManager, let link = links[endpointID], isCurrent(link) else { return }
        switch state {
        case .connected: link.didConnect()
        case .connecting: break
        case .disconnected: linkFailed(link, reason: "peer_disconnected")
        case .rejected: linkFailed(link, reason: "connection_rejected")
        }
    }
}
