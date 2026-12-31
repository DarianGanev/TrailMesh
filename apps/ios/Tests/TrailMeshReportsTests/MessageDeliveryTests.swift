import XCTest
@testable import TrailMeshReports

final class MessageDeliveryTests: XCTestCase {
    func testTransportCannotConfirmDelivery() {
        let sent = MessageDelivery.pending.applying(.transportAccepted)
        XCTAssertEqual(sent, .pending)
        let uncertain = sent.applying(.confirmationLost)
        XCTAssertEqual(uncertain, .unknown)
        let relayed = uncertain.applying(.relayStored)
        XCTAssertEqual(relayed, .relayed)
        XCTAssertEqual(relayed.applying(.confirmationLost), .relayed)
    }

    func testOnlyVerifiedReceiptCanResolveExpiry() {
        let expired = MessageDelivery.relayed.applying(.lifetimeEnded)
        XCTAssertEqual(expired, .expired)
        XCTAssertEqual(expired.applying(.relayStored), .expired)
        let delivered = expired.applying(.verifiedRecipientReceipt)
        XCTAssertEqual(delivered, .delivered)
        XCTAssertEqual(delivered.applying(.lifetimeEnded), .delivered)
    }
}
