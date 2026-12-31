# Product design

[TrailMesh documentation](../TrailMesh.md)

The [iPhone](../apps/ios/Product/) and [Android](../apps/android/) apps both let hikers download maps, plan routes with stops, follow a hike, share reports and exchange private messages. See the [app guide](../README.md) for a walkthrough and the [field tests](testing.md) for the checks that require phones.

The requirements below describe the design targets. For example, a three-phone relay needs its own test even when the simulator delivers the same report.

## 2. Vision and research contribution

### 2.1 Product vision

An offline map answers “what is usually here?” TrailMesh adds “what did someone recently observe here?” It combines a prepared offline map with timestamped community observations and delayed private messages.

Examples:

- A mapped water source was dry when someone visited 40 minutes ago.
- A fallen tree blocks a trail segment.
- A hut was closed at the time of a recent observation.
- A friend receives “We are waiting at the hut” after another hiker carries the encrypted message.

Information is useful even if it arrives late, provided its age, uncertainty, and origin are clear. A message may arrive minutes later, hours later, or never. There must be a sequence of suitable encounters before it expires.

### 2.2 Technical identity

TrailMesh is an application-level **opportunistic delay-tolerant network**. Each participating phone is a store, carrier, and forwarding node. It does not require a continuous radio path from sender to recipient. It does not turn phones into general internet routers and does not implement a Bluetooth Mesh provisioning network.

```text
Time 1: Alice meets Bob          Alice --bundle--> Bob
Time 2: Bob walks elsewhere      Bob stores the bundle locally
Time 3: Bob meets Carol          Bob --bundle--> Carol

Alice and Carol never need to be near each other.
```

The transport only moves bytes between devices currently in contact. TrailMesh itself supplies persistence, expiry, forwarding decisions, duplicate suppression, and eventual delivery semantics. The application protocol takes inspiration from DTN literature but is not an implementation of Bundle Protocol Version 7 and must not claim BPv7 interoperability. [RFC 9171](https://www.rfc-editor.org/rfc/rfc9171)

### 2.3 Routing research

When two hikers pass each other, their phones may have time to exchange only a few reports. The [simulator](../simulator/README.md) compares which reports each policy sends first and how far they travel. The [evaluation](../simulator/M6.md) measures the effect on delivery time and traffic.

Research question:

> Under equal radio, storage, and contact budgets, can a routing policy that considers coarse route relevance, report freshness, and carrier usefulness deliver more useful outdoor reports before expiry than simple flooding or limited-copy forwarding?

Supporting questions:

1. How much time is lost to discovery and setup compared with actual transfer?
2. Which reports should be transmitted first when contact may last only a few seconds?
3. How does withholding route information affect routing performance?
4. When does improved simulation performance survive measured phone limitations?
5. What is the tradeoff between delivery, resource consumption, and uncertainty?

The [forwarding guide](forwarding.md) distinguishes the rules used on phones from the policies evaluated in simulation.

## 3. Scope and non-goals

### 3.1 Required scope

- Offline maps, route planning and report creation on iPhone and Android.
- A shared format for storing, exchanging and forwarding reports on both platforms.
- Cross-platform offline transfer with both applications foregrounded.
- Persistent store-carry-forward across disconnection and process restarts.
- Signed public reports, expiry, duplicate suppression, and explainable evidence display.
- One-to-one encrypted text messages between contacts established in advance.
- A reproducible simulator comparing routing policies.
- A physical multi-hop demonstration and device feasibility report.
- Optional internet gateway designed so that removing it does not break core use.

### 3.2 Non-goals

- Guaranteed rescue, SOS delivery, emergency dispatch, or replacement for emergency equipment.
- Silent, unlimited background communication on iOS.
- Real-time tracking of strangers or live worldwide chat.
- Voice, video, large attachments, or sharing entire map packs through encounters.
- A new cryptographic primitive or an unsupported radio/background workaround.
- Per-encounter approval for public-report relaying is not part of the intended user flow. The user opts into one trail session; any transport-required peer confirmation remains an unresolved feasibility constraint until proven avoidable.
- Building a full navigation engine, social network, commercial moderation service, or global reputation authority.
- Full feature parity between the first iPhone and Android interfaces.
- Claims that offline use means Bluetooth and Wi-Fi are switched off.

An account, payment, or cloud login MUST NOT be required to use a downloaded map, create a local report, or exchange bundles with another prepared device.

## 4. Personas and user journeys

| Persona | Need | Relevant constraint |
|---|---|---|
| Day hiker | Recent water and trail information | Limited battery and intermittent signal. |
| Small hiking group | Exchange short private messages | Group members may separate and never get a timely relay path. |
| Frequent local hiker | Contribute fresh observations | Fast report entry and transparent evidence handling. |
| Hut operator or trail volunteer | Publish a time-limited status | Identity verification must be separate from self-description. |
| Research evaluator | Compare algorithms fairly | Repeatable traces, source code, metrics, and limitations. |

### 4.1 Prepare for a hike

The user downloads one permitted map region, optionally selects a route, reviews what public reports can be shared, checks the required permissions, and starts a trail session before setting off. TrailMesh verifies that the map pack is complete and explains that public reports may be exchanged during the active session while private messages remain addressed to chosen contacts.

### 4.2 Create an observation offline

The user places a pin or uses their current location, chooses a category, selects the observation time, adds a short note, and saves. The app commits a signed bundle locally before showing “Saved on this phone.” It displays the report immediately even if no transfer has happened.

### 4.3 Exchange with another hiker

The user starts a clearly visible trail session once before the hike. While it is active, TrailMesh is intended to discover nearby compatible devices and exchange eligible public reports without asking either hiker to approve each encounter. Selection uses freshness and configured proximity or route relevance; it does not require sharing a precise route with peers. The app reports receipt and durable storage only after verification and commit. If the chosen transport requires per-encounter approval, that is a documented product limitation and an open transport decision, not behavior to disguise with UI wording.

### 4.4 Carry information onward

The first sender leaves. The receiving phone can restart, later meet a third device, and forward the original signed object unchanged. The next recipient sees the original observation time, not a fresh timestamp derived from the latest transfer.

### 4.5 Send a private message

The sender chooses a pre-established contact. The message is encrypted before entering the relay queue. Intermediate devices store opaque ciphertext. The recipient decrypts and verifies it locally. A separate encrypted receipt may eventually return to the sender.

### 4.6 Conflicting observations

One person reports a dry spring and another later reports flowing water. The application shows the observations, ages, and uncertainty. It does not silently rewrite history or turn majority votes into guaranteed truth.

### 4.7 Return to connectivity

If gateway sync is enabled, the phone uploads eligible public bundles and fetches relevant public updates. It deduplicates these against peer transfers. Private message upload requires a separate setting and is deferred beyond MVP.

## 5. Product requirements and interface

### 5.1 Main screens

1. **Explore map (home):** a real, permitted topographic map; downloaded coverage; optional route and current location; restrained report markers; and a compact report preview. The map remains the app's home screen.
2. **Reports:** a readable list and detail view showing category, observation and receipt times, location accuracy, supporting or conflicting reports, expiry, and provenance.
3. **New report:** a short, offline-safe form with a clear public-visibility explanation and a local saved confirmation.
4. **Nearby session:** one start/stop control for public-report exchange, a plain-language active state, current capability, and recovery for Bluetooth, location, or lifecycle limits. The target UX does not ask for approval on each public-report encounter.
5. **Private messages:** verified contacts, inbox, conversation, compose, and exact delivery states. This flow is separate from automatic public-report relaying.
6. **Offline maps:** available regions, download progress, verification, storage use, and removal.
7. **Settings:** sharing and route-privacy choices, permissions, storage and battery limits, gateway sync, and data deletion.
8. **Research diagnostics:** separate from ordinary hiking screens; available through a deliberate developer entry and exports redacted encounter statistics.

During a hike, opening Reports, Nearby or Settings should leave the active route intact. Returning to the map should restore access to the hike controls on either platform.

Use actual licensed cartographic data in the product and preserve its required attribution. A design prototype or generated map image is not proof of a permitted or operational map source.

#### Visual and accessibility direction


- Use the platform system font and system text scaling. Keep sentence case for normal labels and use familiar words before technical terms.
- Favor a restrained, daylight-readable palette with strong text/background contrast and one clear primary action per screen. Do not rely on color alone to communicate freshness, hazard, selection, or delivery.
- Avoid decorative map-like backgrounds, made-up contour patterns, oversized cards, ornamental badges, neon effects, and unnecessary gradients. The real map should provide the visual detail.
- Use a real basemap from a selected provider or permitted dataset. Show the provider's required attribution and verify download and redistribution rights before implementation. Never present a generated or illustrative image as operational cartography.
- Keep controls large and plainly labeled; target at least 44 pt on iOS and 48 dp on Android where practical. Support VoiceOver, TalkBack, large text, and strong contrast.
- Keep radio, protocol, routing, and raw diagnostic details off ordinary hiker screens. Put them in the separate research diagnostics area.


#### Interface acceptance checks

- A first-time or infrequent smartphone user can locate the offline map, read a report's age, submit a report, start/stop a trail session, and open a private message without a tutorial.
- Explore map is the home destination after launch and remains legible with the report preview open.
- Public reports can exchange during the intended active session without per-encounter approval in the product target; any transport limitation is shown accurately.
- Private messaging is visibly separate and remains recipient-specific.
- Denied permission, disabled radio, empty offline maps, failed downloads, expired reports, and uncertain message delivery have plain recovery guidance.
- Screen-reader names, text scaling, contrast, and target sizes are checked on both platforms.
- Production maps use a verified permitted data source with required attribution; the design prototype is not cited as map-source evidence.

### 5.2 Requirement identifiers

| ID | Requirement | Acceptance evidence |
|---|---|---|
| FR-01 | Prepared map works without internet after restart | Device walkthrough with all required resources cached. |
| FR-02 | Report creation persists without a peer | Restart and verify original signed bytes. |
| FR-03 | iPhone and Android exchange both directions | Physical transfer log and matching bundle hashes. |
| FR-04 | Relay survives disconnection | A -> B, restart B, B -> C, with A absent. |
| FR-05 | Duplicate transfers create one logical object | Repeated and concurrent ingest test. |
| FR-06 | Expired data is not forwarded as current | Controlled-clock expiry test. |
| FR-07 | Private relays cannot decrypt message content | Three-device test and cryptographic negative tests. |
| FR-08 | Recipient receipts are distinguishable from relay ACKs | Outbox state-machine test. |
| FR-09 | Users can stop exchange and revoke relay consent | Radio activity stops and UI state updates. |
| FR-10 | Interrupted transfers recover safely | Disconnect/crash tests at protocol boundaries. |
| FR-11 | Route privacy is configurable | Captured application frames contain only allowed fields. |
| FR-12 | Simulator results are reproducible | Same configuration and seed produce the same event digest. |
| FR-13 | A user-started trail session exchanges relevant public reports without per-encounter approval in the intended flow | Three-device encounter test demonstrates exchange without either hiker handling the phone; report selection matches the configured relevance rule. |
| FR-14 | UI states reflect measured transport and lifecycle capability | Permission denial, disabled radio, foreground-only, background-limited, interrupted, and active states are distinguishable; unvalidated background behavior is never promised. |

### 5.3 User-facing state language

Use plain states such as "Trail session active", "Exchange paused", "Open TrailMesh to continue", and "Bluetooth is off" based on measured capability. Explain that public reports can exchange during the active session and that no per-encounter approval is expected in the target flow. Until background behavior is verified for the exact adapter and device state, state clearly when the app must remain open. Do not display "Connected" when no active peer is known.

Use "Saved on this phone", "Shared with a relay", "Delivered to recipient", "Expired without delivery confirmation", and "Delivery unknown." Never infer recipient delivery from an SDK send callback or gateway upload.

Report information should say "Observed 47 minutes ago; received 3 minutes ago", "One unverified source", or "Conflicting observations." Do not use a green check mark that implies safety merely because a signature verified.

### 5.4 Initial nonfunctional targets

These are hypotheses to measure, not guarantees:

- Save a local text report within 500 ms at the 95th percentile on the primary phone.
- Open a downloaded region and local report list within 3 seconds in a cold-start test.
- Handle 10,000 small stored bundles without loading every object into memory.
- Keep accepted incomplete transfers inside a 2 MiB staging budget.
- Bound relay storage to 25 MiB initially; map storage has a separate user-selected budget.
- No loss of a locally acknowledged report after an ordinary process crash.
- Accessible text sizes, VoiceOver/TalkBack labels, and status indicators that do not depend only on color.
