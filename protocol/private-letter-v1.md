# Private letters v1 (M3 draft)

PrivateMailbox handles the encrypted payload of a one-to-one message or receipt. The public report exchange does not accept these packets. Use a separate foreground Nearby session for private traffic. The user starts it from Private contacts and stops it by leaving the exchange screen.

## Contact card

Concatenate these fields in order. All lengths are in bytes. Domain strings are UTF-8 without a terminator.

| Field | Length |
| --- | ---: |
| Version (1) | 1 |
| Ed25519 public key | 32 |
| X25519 public key | 32 |
| Random inbox tag | 32 |
| Ed25519 signature | 64 |

Sign the first 97 bytes prefixed with `TrailMesh/contact/v1`. Hash the same input with SHA-256 for the contact digest. Display the first ten digest bytes as five groups of four uppercase hexadecimal digits. Compare in person before trusting a contact. Any change to the signed fields requires comparison again. Keep the display name local.

Encode a QR as the literal prefix `trailmesh:contact:1:` followed by standard padded Base64 of the signed 161-byte card, with no whitespace. Scan in both directions. Each person checks the five groups against the other screen before saving. A duplicate name or changed card never overwrites a verified contact. Remove the old entry and repeat verification to change keys. Private messaging uses a separate signing identity from public reports.

## Message and receipt

Use RFC 9180 HPKE base mode with X25519, HKDF-SHA256 and ChaCha20-Poly1305. This draft uses the existing Tink and CryptoKit implementations in place of the proposed libsodium sealed boxes in [the original proposal](../docs/security.md#142-original-encryption-proposal). The two formats are incompatible.

1. Form the header from version 1 (one byte), the 32-byte destination tag, creation time and expiry. Times are nonnegative signed 64-bit big-endian Unix milliseconds. Send with a 24-hour lifetime. Reject expired packets, later-than-24-hour expiry, and creation more than five minutes ahead.
2. Form the body from kind (one byte), a random 32-byte message ID and a random 32-byte receipt secret. For kind 1 append 1вЂ“1024 bytes of UTF-8 text. For kind 2 echo the original ID and secret with no text.
3. Sign `TrailMesh/letter/v1` followed by the header, full sender digest, full recipient digest and body. Both contacts have already exchanged cards, so the return address comes from the verified sender card.
4. Encrypt the 64-byte signature followed by the body with a fresh HPKE sender, the header as info, and empty associated data. Emit the header, 32-byte encapsulated key and ciphertext including the authentication tag. No Tink key prefix.
5. The recipient checks the header, decrypts, verifies the signature against the expected contact and checks the body. Issue a receipt only after accepting the message. Match the verified recipient, original ID and secret before marking it delivered. A transport acknowledgment cannot establish delivery.

The Android and Swift mailbox tests share an Android-generated packet with synthetic keys. Never reuse the fixture seeds in a live app.

## Private exchange

Use Nearby cluster service `org.trailmesh.letters.v1` with ASCII advertisement `TMP2|` and 32 lowercase hex digits chosen per session. The lower advertisement initiates. One opt-in lasts while the private exchange screen stays open in the foreground. Exchange with one peer at a time. Restart discovery after a disconnect, a 30-second handshake timeout or 20 seconds of inactivity. The initiator gives other phones priority for 45 seconds after a connection or 8 seconds after a failed attempt. Connected peers are untrusted. They learn the stable inbox tag and a summary of ciphertext hashes, which can link encounters. Keep these out of advertisements and logs.

Each Nearby byte payload is one frame. Integers below are single bytes. A parcel ID is SHA-256 of the entire encrypted letter or receipt.

| Kind | Remaining bytes |
| --- | --- |
| 0 | Local inbox tag (32), then up to 128 active parcel IDs (32 each) |
| 1 | Random transfer ID (16), copy count, ephemeral Ed25519 public key (32), signature (64), encrypted letter or receipt |
| 2 | Stored transfer ID (16) |
| 3 | Committed transfer ID (16) |
| 4 | Activated transfer ID (16) |

Sign the UTF-8 bytes of `TrailMesh/relay/v1` followed by the encrypted packet. The v1 service fixes the HPKE suite. The ephemeral signature protects the packet against accidental alteration. Only the inner signature authenticates a verified contact.

Start with eight copies. For a new carrier, durably deduct half before transmitting. Store the received grant inactive before replying with kind 2. Only a matching kind 3 on the same connection activates it. The carrier saves the active grant before replying with kind 4. Both peers must advertise TMP2 for this handshake. On disconnection abandon uncertain grants without refunding the sender. A direct delivery uses zero copies and needs no grant. Delivery requires a verified encrypted receipt matching the original pending message. A message is pending until its first offer. Save delivery unknown before releasing the offer so an interruption or restart cannot imply success. An activation acknowledgement for that transfer changes it to relayed. Neither state proves delivery. Private exchange retries the same encrypted packet and ID until expiry. A valid receipt can still resolve an expired message during the receipt’s own lifetime. Delivered means the recipient app accepted the message, without implying the person read it.

The encrypted queue holds 128 parcels, with at most 64 carried for strangers and 96 total entries other than local receipts. Additional outgoing messages wait in encrypted history for space on a subsequent encounter. Stop forwarding after 24 hours and prune on the next start. Local conversation history has separate retention. Phones without a paired contact can carry packets but cannot read them.
