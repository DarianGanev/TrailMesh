# Synchronization and interfaces

[TrailMesh documentation](../TrailMesh.md)

The [pilot gateway](../gateway/README.md) uses Python and SQLite. The broader API and backend options below are design proposals.

## 17. Synchronization and optional gateway

### 17.1 Peer sync

Peer sync is bounded set reconciliation over immutable bundle IDs. A peer can be missing data, stale, malicious, or unable to store more. Rejections do not delete the sender's copy. A claimed inventory entry does not prove the peer actually possesses durable bytes.

Public conflict resolution is append-only evidence and author revision rules. Private messages deduplicate both outer bundle IDs and authenticated inner message IDs. No global last-write-wins document replaces original signed observations.

### 17.2 Gateway role

The optional gateway is another way to exchange public bundles when internet becomes available. It can distribute regional public updates and retain a bounded archive. It is not required for identity creation, local maps after download, or peer relaying.

Initial backend: a small Python/FastAPI service, PostgreSQL with PostGIS for regional queries, and a single deployable container. Treat this as a suggested implementation, not a mandatory platform. No Kubernetes or distributed queue is needed for the diploma.

The server uses the same schema, ID, signature, TTL, and moderation/admission rules. Uploading cannot refresh expiry or create a new author. Index trusted projections only after validating signed content.

### 17.3 Cloud-sync semantics

- Public upload is an explicit setting with a clear explanation that public reports may become more widely visible.
- Use idempotent bundle IDs and bounded batches.
- Download by coarse region and an opaque server cursor based on server ingestion order, not client timestamps.
- Cursor invalidation returns a bounded resynchronization instruction.
- Apply each page durably before advancing; retries must be safe.
- Distinguish authorization errors, throttling, offline status, and malformed content.
- Use exponential retry backoff with jitter and a maximum interval; never retry continuously in the background.

Private cloud mailboxes are stretch scope. If implemented, require separate sender consent, recipient retrieval authentication, per-mailbox quotas, encrypted payload-only storage, and traffic-metadata disclosure. Do not enable a globally enumerable open inbox API.

The gateway can withhold abuse from its own feed but cannot delete copies already circulating offline. Locally known blocking rules still apply.

## 18. Internal interfaces and HTTP APIs

### 18.1 Domain interfaces

Language-neutral contracts:

```text
TransportAdapter
  capabilities() -> AdapterCapabilities
  startDiscovery(sessionConfig) -> event stream
  connect(peerHandle) -> Link
  stop() -> completion

Link
  send(frameBytes) -> transportResult
  receive() -> bounded frame stream
  close(reason)

BundleValidator
  validate(rawBytes, clockContext, localPolicy) -> ValidatedBundle | Rejection

BundleRepository
  ingest(validatedBundle, receiptContext) -> Stored | Duplicate | Rejected
  candidates(query, limit) -> bundle descriptors
  commitTransferTransition(transferId, transition) -> durable result

RoutingPolicy
  admit(bundle, localState) -> admission decision
  rank(candidates, peerContext, contactBudget) -> ordered transfer plan
  forwardingGrant(bundle, peerContext) -> grant | denied
  evictionCandidates(localState) -> bounded ordered IDs

CryptoService
  signCore(core) -> signature
  encryptForContact(innerMessage, contact) -> ciphertext
  decryptAndVerify(ciphertext, localIdentity) -> authenticated inner object

Clock
  wallTimeEstimate() -> time with uncertainty
  monotonicElapsed() -> duration
```

Inject clock, randomness, storage, and transport so tests can control failures. Production randomness must use the operating system's cryptographic generator; seeded simulation randomness is never used for real keys or nonces.

### 18.2 Optional HTTP v1

| Endpoint | Semantics |
|---|---|
| `GET /v1/capabilities` | Supported versions, public size limits, and API policy version. |
| `POST /v1/public-bundles:batch` | At most 64 canonical signed envelopes and 256 KiB total; per-item results. |
| `GET /v1/public-bundles?cell=...&cursor=...&limit=...` | Bounded region feed; maximum 128 items with continuation cursor. |
| `GET /v1/public-bundles/{id}` | Fetch an eligible public object by ID; no private object enumeration. |
| `GET /health/live` | Process liveness without sensitive details. |
| `GET /health/ready` | Storage readiness for deployment checks. |

Reject excessive cells, large ranges, invalid cursor scopes, and expired objects. Return structured errors with safe codes: `invalid_schema`, `invalid_signature`, `expired`, `quota_exceeded`, `unsupported_version`. Do not log request bodies. Return `429` with retry guidance for quotas; use HTTPS for deployed endpoints.

Trial gateway authentication can use provisioned test-client tokens, stored securely and separate from content-signing keys. That limits abuse in a small experiment without making offline use depend on accounts. Define token issuance/revocation before any public deployment.
