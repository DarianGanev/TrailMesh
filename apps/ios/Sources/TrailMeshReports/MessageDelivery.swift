public enum MessageDelivery: String, Codable, Equatable, Sendable {
    case pending, relayed, unknown, expired, delivered

    public enum Event: Sendable {
        case transportAccepted, relayStored, confirmationLost, lifetimeEnded, verifiedRecipientReceipt
    }

    // Only the receipt verifier may supply verifiedRecipientReceipt for this message.
    public func applying(_ event: Event) -> Self {
        switch (self, event) {
        case (.delivered, _), (_, .verifiedRecipientReceipt): .delivered
        case (.expired, _), (_, .lifetimeEnded): .expired
        case (_, .relayStored): .relayed
        case (.pending, .confirmationLost): .unknown
        default: self
        }
    }
}
