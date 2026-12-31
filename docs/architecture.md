# Architecture and local storage

[TrailMesh documentation](../TrailMesh.md)

The component boundaries describe the design. The [repository map](#23-implementation-and-repository-layout) points to the implementations.

## 9. System architecture

```text
                    iPhone / Android application
  +---------------------------------------------------------+
  | Map, report editor, nearby exchange, messages, settings   |
  +---------------------------------------------------------+
  | Use cases: create / inspect / exchange / deliver / expire |
  +----------------------+----------------------------------+
  | Domain               | Services                         |
  | Bundle validation    | Encounter coordinator             |
  | Evidence scoring     | Transfer scheduler                |
  | Routing policy       | Crypto and contact keys           |
  | Message state        | Optional gateway synchronization  |
  +----------------------+----------------------------------+
  | SQLite | Key store | Map cache | Bounded diagnostics     |
  +---------------------------------------------------------+
  | Transport adapter: Nearby / BLE / test link / local LAN  |
  +---------------------------------------------------------+
                         ↕ nearby peer

  Separate: simulator + trace analysis + optional HTTP gateway
```

Rules:

1. UI reads local state; network availability does not determine whether data exists.
2. Transport adapters move framed bytes and expose capabilities. They do not decide report truth or forwarding policy.
3. The encounter coordinator manages peer state, timeouts, cancellation, and fair transfer turns.
4. Routing receives immutable inputs and returns deterministic recommendations.
5. Crypto verification and persistence precede a durable acceptance ACK.
6. Optional cloud sync uses the same ingest validator and bundle IDs as peer sync.
7. Simulator logic cannot silently use global knowledge unavailable to real phones.

Use a single serialized state owner per encounter and a bounded worker pool for decoding/crypto. UI work remains on the platform UI thread. Cancellation closes sessions, releases staging reservations, and preserves already committed data.

## 16. Data model and persistence

Use SQLite with migrations, indexed queries, transactional ingest, and platform-appropriate concurrency. The native report repositories use GRDB on iPhone and Room on Android. Keep map renderer storage separate from protocol storage.

### 16.1 Tables

| Table | Main fields and constraints |
|---|---|
| `bundles` | `bundle_id` PK, canonical core blob, signature, kind, author key, created/expiry times, size, validation status. |
| `reports` | Bundle FK, event ID, category, status, observation time, E7 coordinates, accuracy, superseded ID. |
| `evidence` | Bundle FK, target ID, author key, stance, observation time; index target and author. |
| `contacts` | Local contact ID, display label, verified public keys, inbox tag, verification date. |
| `private_messages` | Local message ID, bundle FK, direction, encrypted local content, delivery state. |
| `routes` | Local route ID, encrypted/local geometry, name, import date, sharing preference. |
| `map_regions` | Renderer region ID, bounds, style/version, state, size, licensing metadata. |
| `relay_state` | Bundle FK, admission time, expiry policy, forwarding tokens, hop estimate, queue class. |
| `transfers` | Transfer ID PK, peer/session scope, bundle ID, bytes, state, token reservation/commit. |
| `encounters` | Random local event ID, adapter, lifecycle state, coarse timing and byte counters. |
| `seen_ids` | Bundle ID, rejection/expiry reason, bounded retention deadline. |
| `sync_state` | Gateway scope, opaque cursor, retry state, last successful application. |
| `settings` | Versioned local preferences and consent flags. |

Use foreign keys where appropriate and indexes on expiry, kind, event ID, and report bounding-box lookup. Add SQLite R-tree or another spatial index when query measurements justify it. Do not store secret keys in plain SQLite columns.

### 16.2 Transaction rules

- Authoring: create immutable core and signature, insert bundle/projection/outbox state atomically, then update UI.
- Ingest: validate outside a short transaction, recheck dedup/admission inside it, insert canonical bytes and projections, then ACK.
- If a bundle already exists, verify consistency and return `duplicate`; do not update its original observation time.
- Store token reservations and transition state before sending messages that depend on them.
- Gateway batch cursor moves only after all applied items and rejection decisions are durably recorded.

Use database durability settings appropriate for the ACK promise; test crash behavior rather than assuming a commit callback proves survival under every power-loss condition.

### 16.3 Retention and deletion

Suggested defaults: relay payloads until expiry; expired public history seven days locally; redacted diagnostics seven days; seen-ID records until original expiry plus 24 hours, capped by storage. User-owned messages remain until explicit deletion or a clearly communicated retention setting.

The current native public-report repositories use a stricter clock-safety policy: expired report bytes and elapsed seen IDs are reclaimed only after explicit confirmation of clock accuracy and deletion. Admission reports quota instead of automatically deleting data under an unverified clock. This replaces automatic seven-day public-history deletion for this implementation. After a confirmed backward clock correction, existing reports are quarantined as identifiable history, never forwarded or presented as current, and remote author allowance is conservatively retained for one hour. Open **Reports → Report storage** for expired-report cleanup and clock recovery.

On expiry, remove forwarding eligibility immediately even if history is retained. On user deletion, remove local data and keys as requested; explain that already distributed public observations and ciphertext copies cannot be remotely recalled. A retraction can propagate, but it is not guaranteed erasure.

## 22. Observability and diagnostics

Structured local events should capture session ID, adapter/version, lifecycle state, stage durations, byte counts, bundle kind counts, rejection codes, and storage usage. Do not log message text, secret keys, complete contact cards, exact routes, or raw inbox tags.

For controlled tests, bundle IDs can be included in an explicit debug export with test identities. Normal logs should use short per-export pseudonyms so unrelated sessions cannot trivially be correlated. Exports are user-initiated, bounded, and redact sensitive data by default.

A diagnostic screen should answer: Is the radio available? Which permissions are missing? Is discovery active? What was the last failure? How many bundles were durably received? What capability is known for this lifecycle state?

Simulator telemetry is richer but must be labeled synthetic. Avoid a live map of real strangers or a global social-contact graph as a debugging convenience.

## 23. Implementation and repository layout

| Area | Where to start |
| --- | --- |
| Android | [Kotlin app](../apps/android/), [Room storage and tests](../apps/android/README.md) |
| iPhone | [SwiftUI app](../apps/ios/Product/), [Swift package and GRDB](../apps/ios/Package.swift) |
| Offline navigation | [MapLibre map packs](../tools/maps/README.md), [iPhone Valhalla build](../apps/ios/NativeRouting/README.md), [place data](../tools/maps/guides.md) |
| Peer exchange | [Wire formats and fixtures](../protocol/), [Python checks](../tools/protocol/), [device log validators](../tools/transport/) |
| Transport experiments | [Native test probes and evidence](../probes/transport/) |
| Public report gateway | [Optional Python and SQLite pilot](../gateway/README.md) |
| Evaluation | [Python simulator, NumPy analysis and Matplotlib charts](../simulator/README.md) |

Inside each app, separate domain, persistence, transport, cryptography, features, and diagnostics. Keep the probes available as an independent transport baseline while product integration develops.

Build outputs, local SDK settings, map packs, personal traces, and signing material belong outside tracked Git content. Keep small redacted evidence summaries and reproducible fixtures in the repository.
