# Public report exchange

[TrailMesh documentation](../TrailMesh.md)

For interoperability, use the [report profile](../protocol/report-v1-profile.json), [exchange profile](../protocol/exchange-v1-profile.json) and their matching test vectors.

## 10. Protocol and encounter lifecycle

### 10.1 State machine

```text
Disabled → Ready → Discovering → Connecting → VerifyingLink
       → Negotiating → Summarizing → Transferring → Closing → Ready
```

Any active state can transition to `Cancelled`, `PermissionBlocked`, `RadioUnavailable`, or `Backoff`. These return to a recoverable state without deleting committed bundles.

Initial defaults: one active peer, 15-second connection attempt, 5-second application negotiation deadline, 10-second idle timeout, and a 30-second deliberate exchange budget. Tune after Gate A. Discovery may continue longer while the user explicitly waits.

### 10.2 Wire messages

| Message | Purpose and bound |
|---|---|
| `HELLO` | Supported major/minor versions, session nonce, feature bits, max frame size; ≤1 KiB. |
| `CAPABILITIES` | Bundle kinds, storage allowance, optional coarse interests; ≤4 KiB. |
| `SUMMARY` | At most 64 bundle descriptors per page and ≤16 KiB encoded. |
| `REQUEST` | Requested IDs in priority order; at most 32. |
| `OFFER` | Bundle ID, total size, transfer ID, and optional forwarding-token offer. |
| `CHUNK` | Bundle fragment with transfer ID, offset, and exact total length. |
| `RECEIVED` | Durable validated local acceptance, duplicate, or structured rejection. |
| `TOKEN_COMMIT` | Idempotent limited-copy token ownership transition, where used. |
| `CLOSE` | Normal completion or bounded reason code. |
| `ERROR` | Safe machine-readable error, without private content. |

No arbitrary file paths, executable commands, or URLs to automatically open are allowed in protocol messages.

### 10.3 Encounter flow

1. Discover the application service using the transport's documented mechanism.
2. Establish the link and complete required consent/authentication.
3. Exchange `HELLO`; reject incompatible major versions before inventory processing.
4. Negotiate the smaller of local and peer size limits. Local hard limits always win.
5. Exchange bounded capabilities and optional coarse interest cells.
6. Send summary pages selected for likely relevance and recency.
7. Each side requests missing objects; the sender checks its own policy too.
8. Alternate bounded transfer turns so one device cannot monopolize the encounter.
9. Reassemble inside reserved staging space, validate, and commit atomically.
10. ACK only after durable acceptance; close when complete or the budget ends.

Use randomized reconnect backoff. Resolve simultaneous connection attempts using temporary session identifiers, not permanent public identity keys. If the SDK handles this internally, the adapter still must not expose two competing application sessions for one link.

### 10.4 Framing and transfer recovery

Use a 4-byte unsigned big-endian frame length followed by one encoded message. Reject lengths over the negotiated maximum before allocation. For message-oriented SDKs, preserve this logical framing without assuming one callback is one complete application object. The default maximum application frame is 16 KiB.

The adapter reports a safe chunk size based on the actual transport limits. BLE chunks may be far smaller than 1 KiB; never assume a fixed ATT MTU or that a large write is atomic.

For MVP, an interrupted incomplete bundle may be discarded and retried from byte zero. Completed bundles remain available. Cross-encounter partial resumption is stretch scope. Within an encounter, reject overlapping chunks with inconsistent bytes; cap active transfer count at two.

The BLE fallback must explicitly document its link-security mode. Signed public reports and end-to-end encrypted private payloads do not encrypt inventories or route hints. If a reviewed authenticated link protocol is not available within the spike, limit that fallback to deliberate foreground public-report/ciphertext exchange, disable sensitive interest sharing, and disclose visible metadata. Do not invent a custom key agreement or label bare GATT an encrypted channel. Any later authenticated channel must use an established protocol/library with cross-platform verification and a defined peer-authentication method.

### 10.5 Inventory and deduplication

Use exact bundle IDs initially. Paginate by a stable local ordering and limit inventory work per contact. Do not send the whole database before the first useful transfer. Interleave summary pages with requests and data.

Summary descriptors are untrusted hints. Only the complete signed bundle can establish its metadata. Track discrepancies as peer misbehavior. A Bloom filter may later reduce inventory bytes, but false positives must never become authoritative evidence of delivery; periodic exact reconciliation remains necessary.

### 10.6 M2 signed-report exchange profile

The transport-independent product engines implement [exchange-v1](../protocol/exchange-v1-profile.json), separate from synthetic probe-v2. Its [literal valid/invalid frames](../protocol/exchange-v1-vectors.json) are shared by Python, Kotlin and Swift. The binary payload begins with `TMXR`, major/minor version and message type, then source and destination encounter nonces. A four-byte unsigned big-endian length precedes each payload. Negotiation accepts only supported versions and public-report capabilities; later frames bind both nonces. Local link generations prevent stale callbacks and actions from affecting a replacement encounter. These nonces do not authenticate a peer or encrypt the link.

The profile specializes the message families above into `HELLO`, `SUMMARY`, `REQUEST`, `OFFER`, `CHUNK`, `RECEIVED`, `CLOSE` and `DONE`. HELLO carries capabilities without identity keys, routes or a peer clock. Each direction advances one report at a time, allowing one incoming and one outgoing transfer. Inventory pages inspect at most eight stored candidates plus one lookahead and retain a continuation cursor even when all candidates are ineligible. The store persists a local scan cursor across encounters and restarts, resetting it at the end of the database for the next encounter. It never wraps within an active encounter. At most eight pages and 32 offered reports per direction are allowed. A later encounter can examine further inventory. Encoded traffic has a 256 KiB application processing/transmission budget per encounter, with one additional 44-byte terminal CLOSE allowed for bounded shutdown. Oversized SDK callbacks are discarded; this budget does not constrain malicious radio traffic before the SDK delivers it. Local hard bounds still apply after negotiating smaller frames and chunks.

The sender rechecks eligibility after a request. The receiver reserves at most one 8 KiB incoming object, accepts identical overlapping bytes, and rejects inconsistent overlaps. Durable validation, report insertion and remaining-hop persistence precede a positive `RECEIVED`. A storage or clock failure closes the encounter without a positive result. A cancelled generation suppresses its pending ACK even if its repository commit already completed; saved bytes remain intact. A received ACK is a peer's claim of local acceptance, not proof of recipient delivery.

For an offered hop budget `H`, the receiving store saves `H - 1` in additive schema v4 forwarding metadata. Duplicate input can reduce but never increase that budget. Zero-hop reports remain readable but cannot be advertised or forwarded. The immutable author hop cap, signed bytes, ID and observation time remain unchanged. Existing pre-exchange rows without forwarding metadata retain their author cap. These cooperative hop counters do not constrain hostile relays.

The caller supplies monotonic elapsed time for five-second negotiation, ten-second idle and thirty-second encounter limits and must drive timeout ticks when the link is quiet. Interrupted partial objects are discarded and retried from byte zero after reconnect. Completed objects are reconciled against the repository. Native fake-link tests exercise this contract. Product radio adapters connect these engines to Nearby cluster; physical session and relay acceptance remain #27 and #4.

The [API 26 storage measurement](../apps/android/benchmark-results/report-store-api26-v1.json) uses 5,154 signed synthetic reports near the 25 MiB logical budget. Full verified map/history/forwarding queries held the repository lock for about 12 seconds and delayed concurrent ingestion; a bounded eight-candidate inventory page took about 26 ms. This emulator result requires a map/history pagination or reviewed snapshot strategy before UI/radio integration in #26/#27. Preserve integrity and clock checks while addressing contention. The measurement does not establish physical-device performance or radio behavior.

#### Local relevance and bounded repository reads

Admission and replication permission are enforced before local transmission selection. Both repositories retain the 20 new remote reports per author per hour limit, the 25 MiB total store with a 5 MiB local-authoring reserve, and the 10,000 replay-marker bound. The selected exchange adapters delegate incoming admission to those repositories independently of local relevance. The encounter engines retain their 32-offer, eight-summary-page, 262,144-byte and 30-second limits. A report's local priority cannot increase these budgets. Relevance filters outgoing inventory and reloads, while observation time and ID determine local display ordering. No coarse interest hints or route geometry are transmitted.

`RelevancePolicy.diagnostics` provides aggregate candidate and selected counts with counts for each typed decision reason. These local diagnostic values contain neither report IDs nor route geometry. Selected-adapter regressions exercise the existing admission and resource limits alongside relevance filtering. The enforcement lives in native `ReportRepository`, `ExchangeSession` and the selected `ReportExchangeStore` adapters.

The [local relevance profile](../protocol/relevance-v1-profile.json) defines equivalent Python, Kotlin and Swift decisions over verified report projections. An explicit manual area, a usable GPS area, and an optional route corridor combine by union. Routes stay local. The area radius accepts 100 m through 50 km. Route corridors accept 100 m through 10 km, defaulting to 1 km, with at most 2,048 points. Spherical distance handles longitude wrap and polar coordinates. Report accuracy never widens the selected region. GPS fixes older than five minutes, dated in the future, or less accurate than 1 km require an explicit manual area or usable route. Missing usable configuration produces a configuration-required result.

Selection does not replace signature, expiry, quarantine, quota or forwarding checks. The encounter freezes its local context and rechecks outgoing eligibility when loading bytes. Changing interests requires replacing the affected encounter. Local candidate selection sorts newest observations first, then ID. Exchange inventories retain the existing ascending-ID wire contract and advance through empty filtered pages using the last inspected raw candidate.

Native map/history page APIs verify at most 64 raw candidates plus one unverified lookahead. They return a continuation cursor even when expiry or bounds remove every result. Observation-descending and ID-ascending index seeks release database access after each page. Additive schema v5 introduces the matching index while preserving signed bytes and v4 forwarding state. Existing full-result APIs remain available for compatibility; production consumers use bounded operations. The hiking interface and offline-map work remain separate milestone tasks.

#### Product session development test

The native product targets include a development panel for creating explicitly marked synthetic signed reports, consenting to public sharing, starting and stopping sessions, inspecting saved reports and exporting redacted evidence. The fixed synthetic area is centered on Sofia. Reports created by this control use a one-hour lifetime and a three-step forwarding cap. The [session profile](../protocol/session-v1-profile.json) fixes the separate product service, temporary advertisement format, resource bounds and diagnostic fields.

In Explore, use **Nearby** to start a field session. Choose the selected route or an area within 5 km of the map center, then consent to public report sharing. On iPhone, you can also tap a point on the map as the center. The session uses that selection until you stop. The route and area stay on the phone. Compatible phones in a field session discover each other over `org.trailmesh.reports.field.v1`. Diagnostics use `org.trailmesh.reports.v1` so synthetic test traffic stays separate. Both modes use the same signed-report exchange protocol.

For field acceptance, install builds from the same commit on two phones and download the Rila region on each. Choose overlapping areas and create a different in-area report on each phone. Start both Nearby sessions and check that each report appears in the other phone's map or report list without another consent prompt. Include a report outside its sender's selected area to check outgoing selection. Record what happens when each phone stops sharing, loses Bluetooth or permissions, or leaves the foreground. Use the diagnostics steps below for relay and restart evidence with synthetic data.

Each product session supports four connecting or active neighbors and a bounded waiting queue. Android uses a user-started foreground service with a Stop notification. The initial iPhone product mode requires the app in the foreground and pauses its radio work when backgrounded. Returning to the foreground resumes retained session intent. Process termination requires reopening and explicit Resume. Record the exact lifecycle state during each physical run.

Public-sharing consent allows compatible nearby participants to receive eligible signed public reports. Those participants have unverified identities. The report signature protects its immutable contents under the author's key. Exact route geometry stays local. The diagnostic export contains fixed event codes and verified hashes of saved synthetic reports. The export action is explicit and user initiated.

Use matching product APK and unsigned iPhone artifacts from one successful Quality run. Record the source commit, artifact checksums, model and OS from each device export, permission settings, radios and physical observations. The current target devices are an iPhone 17, Redmi Note 11 Pro 5G and an OPPO phone. Capture the OPPO model and each actual OS version from the exports.

In Explore, open **Developer tools**, then **Research diagnostics** (iPhone) or **Report session diagnostics** (Android). The report controls are available before downloading Rila. After restarting a phone, reopen this panel to continue the test.

1. Keep the iPhone app open. On A and B, create different signed test reports and start public sharing with consent. Record A's report ID and confirm both phones save the other's report.
2. Export A's evidence. Stop A and remove it from radio range or disable its Bluetooth. Keep C stopped until this step is complete.
3. Terminate B's application process, reopen it and inspect its saved report list before starting another encounter. Confirm A's original report remains, then Resume B.
4. Start C and allow B and C to exchange. Confirm C saves A's original report. Export B after its restart and export C.
5. Corroborate the original report ID, canonical-core hash, original-wire hash and observation time using the command below. Record A's absence, B's process restart and the encounter order in the physical evidence.
6. Run a separate three-phone concurrent test. Observe at least one phone with two active neighbors, then disconnect one neighbor while another continues. Record connection overlap, slot refill, Stop and radio/permission recovery outcomes.

```text
python -m tools.transport.validate_logs report phone-a.json phone-b-after-restart.json phone-c.json --bundle-id ORIGINAL_REPORT_ID
```

Automated coordinator tests exercise concurrent signed-report transfers, duplicate admission, interruption, clock changes and bounded recovery with fake radios and native databases. Physical radio, range and lifecycle acceptance is recorded under #4 and #54. The hiking interface and prepared-map acceptance remain under #26 and #52.

## 11. Bundle format and validation

### 11.1 Immutable and mutable separation

A bundle has an **immutable signed core** and separate **local/transfer metadata**. Relays MUST forward the original core bytes unchanged. Hop history, encounter timestamps, token ownership, queue scores, and ACK state are not part of the author's signed core.

Recommended v1 serialization: canonical JSON using the JSON Canonicalization Scheme, UTF-8, integer timestamps and coordinates, no floating point in signed fields, and no duplicate keys. Freeze exact schema and cross-language fixtures before real signing. Base64url encodes byte fields without padding. The example below explains shape; it is not a valid cryptographic test vector.

Use RFC 8785 canonicalization, preserve string data without post-signing Unicode normalization, reject invalid Unicode, and restrict integers to the exactly representable range within ±(2^53−1). Test escaping and key ordering across languages; ordinary “sort JSON keys” options are not sufficient evidence of compatibility. [JSON Canonicalization Scheme](https://www.rfc-editor.org/rfc/rfc8785)

```json
{
  "core": {
    "protocol": "trailmesh",
    "version": 1,
    "kind": "report",
    "author_key": "BASE64URL_ED25519_PUBLIC_KEY",
    "nonce": "BASE64URL_16_RANDOM_BYTES",
    "created_at_ms": 1789646400000,
    "expires_at_ms": 1789732800000,
    "max_hops": 12,
    "body": {
      "event_id": "BASE64URL_16_RANDOM_BYTES",
      "category": "water",
      "status": "dry",
      "observed_at_ms": 1789646100000,
      "lat_e7": 421790000,
      "lon_e7": 235850000,
      "accuracy_m": 30,
      "note": "No flow observed at the spring.",
      "supersedes": null
    }
  },
  "signature": "BASE64URL_ED25519_SIGNATURE",
  "bundle_id": "LOWERCASE_SHA256_HEX"
}
```

Signing input is the UTF-8 domain separator `TrailMesh/core/v1\n` followed by canonical `core` bytes. `signature` is Ed25519 over that input. `bundle_id` is SHA-256 of UTF-8 `TrailMesh/id/v1\n` followed by canonical `core` bytes. The signature is verified independently. Do not hash a pretty-printed JSON representation.

The public signing key is included in the signed core. Its identifier is a SHA-256 fingerprint used only where needed. A valid signature proves control of that key, not the truth of the report or a real-world identity.

For encrypted messages, use a fresh per-bundle outer signing key so public-report identity is not automatically exposed. The trusted sender identity is verified inside the encrypted payload. The outer signature provides object integrity, not trusted sender authentication.

### 11.2 Bundle kinds

| Kind | Visible body | Purpose |
|---|---|---|
| `report` | Observation and location | Public outdoor information. |
| `evidence` | Target report ID and supporting/contradicting observation | Add evidence without editing another author's object. |
| `retraction` | Target bundle ID and reason | Author retracts their own report; copies cannot be forcibly erased. |
| `private_message` | Recipient capability tag, encryption suite, ciphertext | Opaque store-carry-forward message. |
| `private_receipt` | Same opaque addressing shape | Encrypted acknowledgement for a message. |

All object types use the same core validation pipeline. A receipt cannot request a receipt, avoiding infinite receipt chains.

### 11.3 Initial limits

| Limit | Initial v1 policy |
|---|---|
| Signed envelope size | 8 KiB maximum, including signature and ID. |
| Public note | 500 Unicode scalar values and 2 KiB UTF-8 maximum. |
| Private plaintext text | 1 KiB UTF-8 maximum, allowing room for cryptographic overhead. |
| Lifetime | Positive and at most 72 hours for any bundle. |
| Hops | Author cap 12; local policy may be lower. |
| Future clock tolerance | Five minutes for normal acceptance. |
| JSON nesting | At most eight levels. |
| Coordinate bounds | Latitude ±90° and longitude ±180° using E7 integers. |
| Evidence references | One target per evidence bundle. |

Category defaults: transient crowding two hours; water and mud observations 12 hours; obstruction/hut observations 24 hours; private messages 24 hours. These are initial relevance choices, not claims that conditions remain safe until expiry. Users can choose a shorter lifetime. A report past its relevance window can remain in a local history view labeled expired.

### 11.4 Validation order

The [Python report reference](../tools/protocol/report.py) implements the initial public-report contract alongside a language-neutral [admission profile](../protocol/report-v1-profile.json) and [literal test vectors](../protocol/report-v1-vectors.json). `validate_report(raw: bytes, *, now_ms: int)` returns immutable verified canonical bytes and a report projection, or a typed `invalid`, `expired`, or `unsupported` rejection with a fixed redacted reason. The caller supplies a nonnegative safe-integer clock estimate; an invalid caller clock raises `ValueError`. This reference slice does not perform persistence, duplicate/quota decisions, ACKs, or peer trust checks. Native stores must pass these vectors before integration.

The profile fixes exact envelope/core/body field sets, canonical unpadded binary encodings, and the initial category/status vocabulary. It rejects booleans and floating-point numbers even where a JSON library could coerce them to integers. Wire bytes must be UTF-8 without a BOM. A quote/escape-aware depth check runs before recursive JSON parsing; malformed JSON is still rejected by the strict parser. Cheap structural/range checks may precede signature verification, but signature verification precedes clock-relative freshness admission. Expiry is inclusive (`now_ms >= expires_at_ms`); receipt never refreshes signed times. The author hop cap accepts 0 through 12, with forwarding permission handled separately. Changes to this admission profile require cross-platform compatibility review.

1. Enforce byte, depth, string, collection, and staging limits.
2. Decode strict schema; reject duplicate keys, invalid enums, malformed base64, and unsupported major versions.
3. Recompute canonical bytes and bundle ID.
4. Verify the signature and key sizes.
5. Validate time order, lifetime, coordinates, kind-specific fields, and author authority for retractions.
6. Check expiry, local block rules, duplicate IDs, and admission quotas.
7. Commit core bytes, projections, and receipt state in a transaction.
8. ACK with `stored`, `duplicate`, `expired`, `invalid`, `quota`, or `unsupported`.

Unknown fields in a v1 core are rejected unless explicitly defined as optional extensions in the frozen schema. Do not silently remove fields before verification.

### 11.5 Time and hop limitations

An author chooses its clock and may lie. Use the original observation time for freshness; local receipt time never refreshes the report. Keep a local trusted-time estimate from previous reliable clock synchronization, with uncertainty, and use monotonic elapsed time during a session. If the clock jumps or uncertainty is large, label/quarantine questionable bundles instead of presenting precise freshness. Never use an untrusted peer's clock to reset local time.

Expire at the earlier of the signed expiry and the local admission time plus the permitted maximum lifetime; this bounds local retention even with a bad clock. Across offline reboots and malicious reintroduction, perfect real-time expiry is not guaranteed. Keep a bounded seen-ID cache and document the residual risk.

Hop counts are cooperative metadata. A hostile relay can reset them; they are not a security boundary. Cryptographically verified author lifetime limits, resource caps, and replay controls remain necessary.

## 13. Freshness, evidence, and trust

Maintain separate concepts:

- **Integrity:** do these bytes verify under the stated key?
- **Identity trust:** does the user recognize or verify that key?
- **Evidence:** what independent observations support or contradict this event?
- **Freshness:** how old is the original observation?
- **Relevance:** does it matter to this user's area/route?

One is not a substitute for another. Twenty relays of one observation remain one source.

### 13.1 Evidence model

An evidence bundle references a report ID, says `supports`, `contradicts`, or `no_longer_present`, and includes its own observation time and optional public note. Count at most one effective vote per author per target in the scoring window. Author self-confirmations do not add independent support. Locally blocked identities contribute no score.

MVP uses direct references. Automatic spatial clustering of independently created reports is stretch scope: nearby pins may describe different springs or trail segments. Never merge them solely because their coordinates are close.

### 13.2 Proposed explainable score

Let each eligible source contribute a bounded weight based on local trust class and age. Default unknown identity weight 0.25, verified personal contact 0.75, and explicitly enrolled local organization 1.0. Enrollment must be real; a display name such as “Park Ranger” has no authority.

```text
support = sum(decayed support weights), capped at 3
conflict = sum(decayed contradiction weights), capped at 3
evidence_score = (1 + support) / (2 + support + conflict)
```

This is a ranking heuristic, not a calibrated probability. Show descriptive labels and counts, not “92% safe.” Freshness is applied separately. Keep one unverified report visible at low confidence when relevant; low confidence should not silently hide a potentially important observation.

Sybil identities are cheap. Distinct keys are not proof of distinct people. Cap the benefit of unknown identities, flag suspicious bursts, and evaluate coordinated false reports. No purely offline scheme in this scope can guarantee truthful crowdsourcing.

### 13.3 Updates and retractions

An edit creates a new signed report with `supersedes` pointing to an earlier report by the same author and the same event. Preserve both objects. A same-author retraction suppresses the original in the normal view but does not erase remote copies or prove that the location is safe.

If an author publishes concurrent conflicting revisions, mark the event conflicted instead of choosing a universally “true” version by wall clock. Use a deterministic ID tie-break only for rendering order. Third-party disagreement remains evidence, not an unauthorized edit.
