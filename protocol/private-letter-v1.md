# Private letters v1 (M3 draft)

PrivateMailbox handles the encrypted payload of a one-to-one message or receipt. The public report exchange does not accept these packets. Relay framing, durable duplicate suppression and key storage are separate integration steps.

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

Use RFC 9180 HPKE base mode with X25519, HKDF-SHA256 and ChaCha20-Poly1305. This draft uses the existing Tink and CryptoKit implementations in place of the proposed libsodium sealed boxes in TrailMesh.md §14.2. The two formats are incompatible.

1. Form the header from version 1 (one byte), the 32-byte destination tag, creation time and expiry. Times are nonnegative signed 64-bit big-endian Unix milliseconds. Send with a 24-hour lifetime. Reject expired packets, later-than-24-hour expiry, and creation more than five minutes ahead.
2. Form the body from kind (one byte), a random 32-byte message ID and a random 32-byte receipt secret. For kind 1 append 1–1024 bytes of UTF-8 text. For kind 2 echo the original ID and secret with no text.
3. Sign `TrailMesh/letter/v1` followed by the header, full sender digest, full recipient digest and body. Both contacts have already exchanged cards, so the return address comes from the verified sender card.
4. Encrypt the 64-byte signature followed by the body with a fresh HPKE sender, the header as info, and empty associated data. Emit the header, 32-byte encapsulated key and ciphertext including the authentication tag. No Tink key prefix.
5. The recipient checks the header, decrypts, verifies the signature against the expected contact and checks the body. Issue a receipt only after accepting the message. Match the verified recipient, original ID and secret before marking it delivered. A transport acknowledgment cannot establish delivery.

The Android and Swift mailbox tests share an Android-generated packet with synthetic keys. Never reuse the fixture seeds in a live app.
