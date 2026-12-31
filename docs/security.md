# Private messages and security

[TrailMesh documentation](../TrailMesh.md)

The [private letter format](../protocol/private-letter-v1.md) describes the keys, messages and receipts exchanged by the apps.

## 14. Encrypted private messaging

### 14.1 Trust establishment

MVP messaging is one-to-one text between contacts added before separation. Exchange a QR contact card in person and compare a short fingerprint. The card contains version, Ed25519 identity public key, X25519 encryption public key, random inbox capability tag, and a signature binding those fields. It contains no private keys.

A fingerprint checked in person authenticates the intended contact key. A signature on an unverified QR card alone does not prove who presented it. Key changes require a clear warning and re-verification. No server-dependent key lookup is necessary during a hike.

### 14.2 Original encryption proposal

The apps use [private letters v1](../protocol/private-letter-v1.md) with HPKE through CryptoKit and Tink. The sealed-box design below is retained for comparison. Its wire format is incompatible with the apps.

Use reviewed library operations, not hand-written encryption. Proposed MVP: libsodium-compatible X25519 sealed boxes, with an Ed25519-signed inner plaintext. Sealed boxes protect content for the recipient but do not authenticate the sender by themselves. The inner signature supplies sender authentication against the saved contact key. [libsodium sealed boxes](https://libsodium.gitbook.io/doc/public-key_cryptography/sealed_boxes)

The inner object includes sender and recipient key fingerprints, random message ID, creation and expiry times, text, a random 32-byte receipt secret, and the sender's return inbox tag for the receipt. Sign a canonical representation with a distinct domain separator, then encrypt the signed inner object to the recipient. On decryption, verify the recipient binding, sender contact key, signature, lifetime, and duplicate message ID. The return tag is inside encryption and bound by the sender signature; use the sender's previously verified encryption key for the reply.

The outer envelope uses an ephemeral signing identity, recipient capability tag, suite ID, and ciphertext. Bind outer routing/time metadata inside the encrypted object as well and reject mismatches. Do not put sender display name, text, receipt secret, or exact destination location outside encryption.

The capability tag is a random contact-shared address, not an encryption key. It is linkable across bundles until rotated. Anyone who learns it can attempt spam; the recipient still rejects messages not authenticated by an accepted contact. For MVP, keep it stable for the trip and rotate through an explicit new contact-card exchange. Per-contact tags and automated rotation are stretch work.

Generate inbox tags with 32 cryptographically random bytes. A peer may optionally announce one of its tags during an established exchange to request direct delivery; this disclosure permits correlation and must be explained. Possession or announcement of a tag is not proof of recipient identity and cannot generate a delivery receipt. Without a tag announcement, messages can still travel under normal limited-copy policy and be recognized/decrypted locally after receipt.

### 14.3 Limits and honest guarantees

- Relays and the gateway do not need plaintext or recipient private keys.
- Transport encryption protects a single connection; this layer protects stored ciphertext across relays.
- Long-term recipient-key compromise can expose recorded past sealed-box messages. **Do not claim forward secrecy or Signal-equivalent security.**
- Endpoints can copy or screenshot plaintext. A compromised unlocked phone is outside the confidentiality guarantee.
- Timing, ciphertext size, address tag, relay participation, and some routing metadata remain visible.
- A malicious relay may delete or delay messages. Encryption does not guarantee delivery.

A ratcheting protocol would require a separate design for delayed/out-of-order messages, key recovery, and library integration. It is stretch scope, not a quick replacement using a few custom cryptographic calls.

### 14.4 Delivery receipts

Receiver creates a signed, encrypted receipt to the sender containing the message ID and original receipt secret. Sender marks delivered only after decryption, recipient signature verification against the saved contact, and secret/ID match. A receipt means the recipient app accepted and decrypted the message; it is not a read receipt.

Relays cannot read the receipt and therefore do not globally delete the corresponding message. They retain it until normal expiry/eviction. A public cancellation mechanism would leak additional linkage and is deferred.

### 14.5 Key storage and local privacy

Store identity/encryption secrets using platform-protected key storage or a protected wrapping key with encrypted application storage. Verify library support and exact accessibility behavior on the target OS. Store private message plaintext only encrypted at rest; decrypt into memory for display. Suppress plaintext notifications by default.

Do not store keys in source control, logs, test screenshots, or analytics. Separate test identities from real contacts. MVP has no cloud private-key recovery; explain that losing keys can make old messages unreadable.

## 19. Security, privacy, and abuse resistance

### 19.1 Assets and adversaries

Protect private text, private keys, contact relationships, route intent, stored data integrity, battery, storage, and the distinction between observation and verified fact.

Assume attackers can run modified clients, record traffic, create many identities, lie about location/time, replay bundles, drop data, send malformed frames, and attempt resource exhaustion. The gateway may be unavailable or curious. Phones may be lost. Radio interference and platform suspension are normal failures, not necessarily attacks.

### 19.2 Threat-control matrix

| Threat | Required mitigation | Residual limitation |
|---|---|---|
| Modify a public report in transit | Author signature and content ID verification | Author can still lie. |
| Read relayed private text | End-to-end encryption and protected local keys | Metadata and compromised endpoints remain exposed. |
| Impersonate a friend | Verified contact fingerprint and inner signature | First-contact verification can be skipped or fooled. |
| Replay an object | ID deduplication, expiry, seen-ID cache | Bounded caches and bad clocks limit perfection. |
| Forge “delivered” state | Recipient-authenticated encrypted receipt | Receipt may never return. |
| Storage/CPU flood | Preallocation limits, bounded parsing, quotas, early rejection | Distributed attackers can still consume some resources. |
| False consensus | Per-author caps and limited unknown-source weight | No strong offline Sybil resistance. |
| Track hikers | Temporary encounter IDs, no automatic exact route disclosure | Public author keys, locations, and inbox tags can remain linkable. |
| Drop or selectively forward | Multiple carriers and measurable delivery uncertainty | Availability cannot be guaranteed. |
| Token cheating | Durable local conservation and tests | Malicious peers can violate cooperative replication rules. |
| Gateway compromise | Signed public objects and no plaintext private payloads | Server can censor, correlate, or replay valid objects. |
| Malicious map/GPX input | Trusted package source, checksums, bounded parsers | Provider/data mistakes remain possible. |

### 19.3 Privacy defaults

- Exchange and relaying require explicit user activation.
- Exact GPX route and precise live location stay on device by default.
- Public report location is visible to recipients; warn at composition, not in every subsequent action.
- Advertising includes no name, contact list, permanent user identifier, or private text.
- Rotate application encounter identifiers between sessions; do not claim this prevents all radio tracking.
- No content analytics, contact-list uploads, or continuous location telemetry.
- Gateway upload and diagnostics export have separate choices.
- Keep emergency-themed wording out of the UI unless clearly explaining limitations.

### 19.4 Initial abuse budgets

Suggested receiver-side defaults: 50 newly admitted bundles per peer encounter, 256 KiB admitted bytes per encounter, 20 new public objects per author per hour, at most two incomplete transfers, and a bounded signature-verification queue. Maintain separate reserved capacity for known-contact messages and user-owned content.

These limits are tunable and apply independently of peer claims. A rotating identity can bypass per-author limits, so total per-session, time-window, and storage limits are essential. Rate-limit high-priority labels; an attacker cannot claim unlimited “urgent” traffic.

Block/mute controls stop display and forwarding according to local policy. Render text as text, not HTML. Do not fetch links, load remote images, or execute embedded content from reports. Defer photographs until metadata stripping, file validation, and storage policies exist.
