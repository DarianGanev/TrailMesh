# TrailMesh — Comprehensive Diploma Project Specification

**Version:** 1.4 — M1 complete; M2 implementation baseline\
**Prepared:** 17 September 2026\
**Updated:** 14 October 2026\
**Planning horizon:** nine months from project start\
**Primary platform:** iPhone\
**Secondary platform:** Android, with a smaller but interoperable application\
**Document purpose:** product specification, technical design, research plan, and handoff to an AI coding agent.

> TrailMesh lets useful information travel with people. A hiker records a dry spring, a blocked trail, or a message for a friend. Their phone stores it. When compatible phones meet, they can exchange selected information without internet. Other hikers carry those copies onward.

## Contents

1. [How to use this specification](#1-how-to-use-this-specification)
2. [Vision and research contribution](#2-vision-and-research-contribution)
3. [Scope and non-goals](#3-scope-and-non-goals)
4. [Personas and user journeys](#4-personas-and-user-journeys)
5. [Product requirements and interface](#5-product-requirements-and-interface)
6. [Platform strategy and development prerequisites](#6-platform-strategy-and-development-prerequisites)
7. [Transport options and verified caveats](#7-transport-options-and-verified-caveats)
8. [Mandatory feasibility experiments](#8-mandatory-feasibility-experiments)
9. [System architecture](#9-system-architecture)
10. [Protocol and encounter lifecycle](#10-protocol-and-encounter-lifecycle)
11. [Bundle format and validation](#11-bundle-format-and-validation)
12. [Routing algorithms](#12-routing-algorithms)
13. [Freshness, evidence, and trust](#13-freshness-evidence-and-trust)
14. [Encrypted private messaging](#14-encrypted-private-messaging)
15. [Offline maps and routes](#15-offline-maps-and-routes)
16. [Data model and persistence](#16-data-model-and-persistence)
17. [Synchronization and optional gateway](#17-synchronization-and-optional-gateway)
18. [Internal interfaces and HTTP APIs](#18-internal-interfaces-and-http-apis)
19. [Security, privacy, and abuse resistance](#19-security-privacy-and-abuse-resistance)
20. [Simulator and testing strategy](#20-simulator-and-testing-strategy)
21. [Metrics and evaluation](#21-metrics-and-evaluation)
22. [Observability and diagnostics](#22-observability-and-diagnostics)
23. [Stack and repository structure](#23-stack-and-repository-structure)
24. [CI/CD and release process](#24-cicd-and-release-process)
25. [Nine-month milestones](#25-nine-month-milestones)
26. [MVP, diploma completion, and stretch scope](#26-mvp-diploma-completion-and-stretch-scope)
27. [Risks and decision register](#27-risks-and-decision-register)
28. [Diploma structure and evaluation plan](#28-diploma-structure-and-evaluation-plan)
29. [Presentation and demonstration](#29-presentation-and-demonstration)
30. [Instructions for the AI coding agent](#30-instructions-for-the-ai-coding-agent)
31. [References and evidence boundaries](#31-references-and-evidence-boundaries)

## 1. How to use this specification

This specification combines the implemented M1 foundation with the design for subsequent milestones. The implementation status below identifies what exists today. Numerical limits, scores, performance thresholds, schedules, and interface contracts elsewhere are **initial engineering choices** unless explicitly recorded as implemented or measured. Measure and revise them through documented decisions.

### Current implementation status

M1 transport feasibility is complete. The repository contains native SwiftUI and Kotlin generated-byte probes, an immutable signed-bundle v1 fixture with Python reference validation, probe-v2 wire vectors, session checkpointing and recovery, Android foreground-service ownership, and an iPhone Live Activity.

The [M1 physical evidence](probes/transport/evidence-physical-v1.json), recorded on 6 October 2026, documents an iPhone 17 and Redmi Note 11 Pro 5G running Android 13. Each direction achieved 20/20 matching exchanges for 256-byte, 2-KiB, and 8-KiB payloads with Wi-Fi and mobile data disabled and Bluetooth enabled. A separate 2-KiB run achieved 20/20 in both directions after backgrounding; the owner reported both screens were off. The record distinguishes these observed results from lifecycle states and device combinations still to test.

Both probes start a bidirectional session with one control. Current builds advertise and discover with Nearby's cluster strategy and keep up to four connecting or active neighboring links per phone. iPhone initiates mixed-platform links; same-platform peers elect an initiator using temporary session IDs. Each endpoint owns independent exchange state, callbacks and deadlines. Discovery continues while links are active, and waiting candidates fill released slots. The probe automatically accepts connections for synthetic test bytes; production public-report validation and private-message authentication remain separate work. Physical cluster behavior is pending measurement with the matching new builds.

**Current milestone: M2 Durable exchange.** Native products implement persistent signed-report ingest, deduplication, expiry and transport-independent durable-acknowledgement engines. Remaining work includes physical A → B → C relaying, the map/report interface, relevance selection and integration with the one-start public-report session. The generated-byte probes provide radio testing independently of the product repositories. This specification and GitHub issues provide the implementation context.

Use these terms consistently:

| Term | Meaning |
|---|---|
| MUST | Required for the specified milestone or security invariant. |
| SHOULD | Recommended default; deviations need a recorded reason. |
| MAY | Optional implementation or experiment. |
| Feasibility gate | A question that requires device evidence before dependent work. |
| MVP | Small usable cross-platform foreground prototype. |
| Diploma completion | MVP plus routing research, evaluation, documentation, and a repeatable demonstration. |
| Stretch | Work attempted only after the diploma completion criteria are secure. |

The coding agent must inspect the current repository, device evidence, and open milestone issues before making changes. Preserve the completed M1 baseline and extend it with bounded vertical slices; repeat device gates when transport, platform support, or lifecycle behavior changes.

The user has committed to the TrailMesh concept and to an iPhone-primary presentation. Preserve these priorities. The exact SDK, persistence wrapper, and optional gateway framework are replaceable implementation choices.

Working assumptions: one student, nine months, periodic mentor support, one iPhone, access to an Android device, and a third compatible device for a genuine physical two-hop demonstration. A simulator can supplement device tests, but must never be described as a third physical phone. All platform behavior is treated as a hypothesis until measured on the selected devices and OS versions.

### 1.1 Plain-language glossary

| Term | Plain meaning |
|---|---|
| Bundle | A small signed package containing a report or encrypted message. |
| Encounter | A period when two devices have an opportunity to communicate. |
| Relay | A phone carrying someone else's bundle onward. |
| Store-carry-forward | Save information now, physically move, and transfer it later. |
| TTL/lifetime | How long a bundle is allowed to remain useful for forwarding. |
| Geocast | Deliver information to interested people in an area, rather than one named recipient. |
| ACK | An acknowledgement; its exact meaning depends on whether it comes from a link, relay, or recipient. |
| GATT | A Bluetooth Low Energy mechanism for exposing and exchanging small pieces of data. |
| End-to-end encryption | Only intended endpoints can read the message; carriers handle ciphertext. |
| Sybil attack | One attacker creates many identities to appear to be many independent people. |
| Ablation | Remove one part of an algorithm to measure what that part contributes. |
| Goodput | Useful application bytes transferred per second after overhead and failures. |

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

### 2.3 Proposed original contribution

The diploma should investigate **geography- and route-aware scheduling and forwarding under short contacts and mobile operating-system constraints**.

Research question:

> Under equal radio, storage, and contact budgets, can a routing policy that considers coarse route relevance, report freshness, and carrier usefulness deliver more useful outdoor reports before expiry than simple flooding or limited-copy forwarding?

Supporting questions:

1. How much time is lost to discovery and setup compared with actual transfer?
2. Which reports should be transmitted first when contact may last only a few seconds?
3. How does withholding route information affect routing performance?
4. When does improved simulation performance survive measured phone limitations?
5. What is the tradeoff between delivery, resource consumption, and uncertainty?

Novelty is not “inventing mesh networking,” “inventing encryption,” or proving a universally superior routing protocol. It is a carefully defined adaptation, implementation, comparison, and honest analysis of its limits. Negative results are legitimate diploma findings.

## 3. Scope and non-goals

### 3.1 Required scope

- iPhone application with offline map preparation and report creation.
- Android companion that creates, receives, stores, and forwards the same bundles.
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
| Student demonstrator | Show actual cross-platform relaying | Predictable foreground interaction and visible provenance. |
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

The iPhone interface is the presentation priority. Android initially needs a simpler map/list, report form, nearby session, message inbox/outbox, and diagnostics.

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

## 6. Platform strategy and development prerequisites

### 6.1 Recommended approach

Use **native Swift/SwiftUI for iOS** and **Kotlin/Jetpack Compose for the Android product UI**. The current Android probe uses platform views; Compose is planned for the product screens. Share written protocols, test vectors, fixtures, simulator scenarios, and behavioral contracts. Keep routing logic small enough to implement in both languages and compare against a reference simulator.

Native adapters provide direct access to radio and lifecycle APIs. Android remains a full protocol participant with a smaller initial interface. Reconsider a shared domain core only if duplicated logic becomes a measured maintenance problem.

### 6.2 Device and tooling inventory

Maintain the following alongside physical test evidence:

- Phone model, OS version, app version/build, and required permissions.
- Android SDK, JDK, Google Play services, and Nearby SDK versions.
- Xcode/runner version used by the iPhone CI build.
- Signing and installation method, plus the matching artifact and source commit.
- Third device used for multi-hop tests.
- Permitted map source and demonstration region.

The established workflow uses Windows for local development, GitHub Actions for iPhone builds and simulator tests, and AltStore/AltServer for signing and installing the unsigned device package. Android builds run locally or in CI. Radio tests run on physical phones.

### 6.3 iPhone build and device validation

The Quality workflow builds the iPhone app and Live Activity extension for the physical-device SDK, validates the package, and publishes the unsigned IPA with a SHA-256 checksum. The install/update/log-export cycle was exercised during M1. Keep the artifact, commit, and installed build identifiable when repeating it.

### 6.4 Build, install, and test cycle

1. Edit and commit source, then push the change for automated checks.
2. Download the matching successful CI artifacts: `TrailMeshTransportProbe-unsigned-iphoneos` and, when needed, `TrailMeshTransportProbe-android-debug`.
3. Extract the iPhone artifact and verify its IPA against the included `SHA256SUMS.txt`.
4. Install the IPA through AltStore Classic or AltServer. Complete account sign-in, trust, and device prompts locally; keep credentials and signing material outside Git.
5. Install the compatible Android APK. Both phones must use the same supported probe protocol version.
6. Disable internet for the experiment, retain the required local radio and permission settings, and record those settings with the test.
7. Export both redacted logs, validate them, record the outcome, and repeat after relevant fixes.

#### Windows installation details

The Quality workflow builds an **unsigned iPhone-device IPA** including the session Live Activity extension and uploads it as the `TrailMeshTransportProbe-unsigned-iphoneos` artifact. Its `SHA256SUMS.txt` identifies the package to test. A simulator `.app` cannot be substituted for it. Android's debug APK is uploaded as `TrailMeshTransportProbe-android-debug`; local output remains `app/build/outputs/apk/debug/app-debug.apk`.

1. Install [iTunes and iCloud directly from Apple](https://faq.altstore.io/altstore-classic/how-to-install-altstore-windows), then install [AltServer for Windows](https://altstore.io/). Use **AltStore Classic** for IPA files; AltStore PAL does not import arbitrary IPA files.
2. Connect and unlock the iPhone, trust the computer when prompted, and use AltServer to install AltStore Classic. Complete Apple ID sign-in on your own device and PC. Enable Wi-Fi sync if using wireless refresh. Complete the iPhone's trust and Developer Mode steps in the [AltStore Windows guide](https://faq.altstore.io/altstore-classic/how-to-install-altstore-windows).
3. Download and extract the artifact from the successful GitHub Actions run. Verify the IPA's SHA-256 against `SHA256SUMS.txt`. Import the IPA into AltStore Classic on the iPhone, or use AltServer's **Shift-click → Sideload .ipa** option on Windows. AltStore/AltServer signs it for the test phone; never commit Apple credentials or signing material to this repository.
4. Open the probe and allow the Bluetooth and Local Network prompts. If the install or first launch fails, record the exact error and iOS version. Installation and each payload direction must be documented in Issue #2's physical evidence record.

Refresh the sideloaded app before its displayed expiry. Keep AltServer reachable from the iPhone; a USB connection also works. AltStore attempts background refresh, but it is not guaranteed. [AltStore refresh instructions](https://faq.altstore.io/altstore-classic/your-altstore), [AltServer connection instructions](https://faq.altstore.io/altstore-classic/altserver).

TestFlight can be introduced for later beta distribution; it is not the current probe installation path.

### 6.5 Diagnostics and device tests

The probes already provide bounded, redacted log export. Preserve this during product integration and include build/commit ID where available, protocol version, phone OS, permission state, transport stages, errors, timestamps, and byte counts. Exclude private content and keys. Preserve useful diagnostics across ordinary app restarts and retain a practical export route after offline tests.

Simulator tests verify supported UI and domain behavior. Bluetooth interoperability, lifecycle behavior, and energy use require physical-device measurements. Record the exact configuration and distinguish transfer on an existing connection from discovery of a new peer.

#### Physical probe procedure

1. Update every test phone to the same probe version. Keep both apps open and unlocked for the initial gate.
2. Disable mobile data, disconnect from internet-connected Wi-Fi, disable hotspots, and keep Bluetooth on. Record Wi-Fi radio enabled/disabled and network association independently. Repeat with Wi-Fi disabled in Settings to characterize the BLE-oriented path.
3. Choose the same size on both phones, then start a session on each. The apps automatically connect and exchange 20 attempts in each direction. Repeat at 256 bytes, 2 KiB and 8 KiB, stopping both sessions before changing size. Save both logs after each run.
4. Record exact models, OS/MIUI/Google Play Services versions, app version/build, SDK revision, permissions, radios, network association, consent/authentication behavior and every attempt in `evidence-template-v1.json`. Internet-disabled is a manually recorded condition; the apps cannot infer it from a radio toggle. Do not include payload bytes or authentication tokens.
5. Issue #2 passes only if the 2-KiB batch has at least 18 matching results out of 20 in each direction and receiver records corroborate unique deliveries. Retries and duplicates are not extra successes. Foreground results do not establish background behavior.

Check the two v2 device exports from the repository root:

```text
python -m tools.transport.validate_probe_logs path/to/first-log.json path/to/second-log.json
```

The validator checks both complete 20-attempt batches, unique logical indices, current peer/session correlation, generated-byte digests and corresponding receiver evidence. Use `--payload-size 256` or `--payload-size 8192` for the optional sizes. Logs cannot establish radio settings, lack of internet or screen/background conditions; record those observations separately. Keep raw device exports in an ignored `device-logs/` folder.

#### Multi-phone cluster probe procedure

The cluster probes use service ID `org.trailmesh.clusterprobe`, distinct from older point-to-point builds. Install matching new artifacts on every test phone. Both platforms advertise and discover. iPhone-to-iPhone and Android-to-Android peers elect the lower temporary session ID as initiator; iPhone initiates a mixed-platform link. Cluster provides an M-to-N topology with lower bandwidth than point-to-point. Hardware, SDK and lifecycle constraints determine the usable physical connection count. [Nearby strategies](https://developers.google.com/nearby/connections/strategies)

Each phone admits up to four connecting or active links, including completion reconciliation. It retains at most 32 discovery candidates. Its checkpoint records at most eight distinct peers in one controlled synthetic test run. These bounds limit resource use and retained evidence. Start a new test session after the eight-peer journal fills. Production session integration in #27 must define its own retention policy for long-running encounters.

1. Start with three physical phones, including the target iPhone and Android. Record their models, OS and SDK versions, build artifacts, radios, permissions and lifecycle states. Select 2 KiB and start a test session on each.
2. Observe a phone exchanging with at least two neighbors concurrently. Record overlapping connection times and the observed active-link count. Export every phone's redacted log after the run.
3. Repeat with a departing or stalled peer. Verify the other links continue and a waiting compatible phone receives a free slot. With more phones, check the four-link bound and queue refill.
4. Interrupt a phone's process while acknowledgements are pending, then reopen and Resume explicitly. Verify committed progress, isolated retries and absence of stale acknowledgements. Separately use Stop and verify every link closes, then Start a new test session. Late callbacks for a retired endpoint remain excluded from the current radio generation. Reconnection of that endpoint waits for healthy links to drain before the radio generation rotates.
5. Repeat same-platform pairs and each selected lifecycle condition. Preserve failed and inconclusive runs. The existing M1 evidence remains evidence of the earlier two-phone point-to-point configuration.

Corroborate a connected group using three through nine exports. Every observed peer needs its own export, and every observed pair needs both complete 20-attempt batches. Passing exactly two exports preserves selected-pair validation and ignores encounters with other peers.

```text
python -m tools.transport.validate_probe_logs path/to/phone-a.json path/to/phone-b.json path/to/phone-c.json
```

Group validation checks logical deliveries independently for each peer pair. Physical notes and overlapping link observations establish concurrency, radio settings and lifecycle conditions. The probe's automatic code acceptance is confined to generated-byte testing. Production trust and metadata privacy require explicit review during #27 integration. [Nearby verification](https://developers.google.com/nearby/connections/swift/manage-connections)

#### Interruption and lifecycle matrix

Run each condition separately on each selected Android model and the exact target iPhone/iOS build. Use a separate evidence record for each Android device, identifying its model, OS version, and app build. Preserve failures and inconclusive results.

| Condition | Required observation |
|---|---|
| Both launch orders; different sizes; old version | Deterministic compatible pairing or explicit refusal, no false success. |
| Android Home/app switch/share chooser/rotation | Same session ID and progress; service notification stays available; no Activity-owned cancellation. |
| Android notification denied; Stop; Task Manager Stop; force stop | Correct stopped/interrupted state and no unrequested restart. |
| Saved Wi-Fi auto-association/roaming; Wi-Fi toggle; Bluetooth toggle | Healthy links not destroyed by mere default-network changes; disconnect recovery bounded; same attempt identity retained. |
| Range loss before ACK, then return | Duplicate-safe re-ACK and one unique result; no skipped attempt or inflated count. |
| Permission revoked; compatibility prompt denied or answered after Stop | Clear paused state, stale callback ignored, no background permission dialog or automatic restart. |
| iPhone background behind another app, then foreground | Intent and counters preserved; actual data completion distinguished from saved progress. |
| iOS26 Live Activity enabled, denied, dismissed, ended | Supported BLE integration or saved fallback; ending activity never erases progress. |
| iPhone locked/display on versus fully off for 1/5/15/30 minutes | Fresh discovery and transfers measured separately from existing connection retention. |
| Advertiser starts after iPhone backgrounds; both phones background | New discovery proven by correlated transfer logs, not an active-session label. |
| Cold launch; checkpoint corruption/storage failure | Explicit Resume/interrupted/error state; no invented durable acceptance. |
| Three or more phones; concurrent encounters and extra incoming endpoints | Independent exchanges within the four-link bound; fair waiting-peer refill and isolated failure. Record simultaneous links separately from physical multi-hop relay evidence. |

The final product requires signed report validation, transactional report storage, verified-contact encryption, relevance filtering and store-carry-forward routing. Probe session IDs/checksums and automatic Nearby verification do not implement those protections. Issue #36 delivers this hardened probe; #27 and the durable-exchange issues retain the production gates.

If the phones cannot discover or connect, preserve the failed logs and reasons. Do not substitute loopback, simulator, or LAN results for this physical test.

### 6.6 Build-and-device regression gate

M1 established the following workflow; repeat affected checks after build, signing, or transport changes:

- Source edit → CI device build → local signing/install → updated app on the iPhone.
- Checksummed exchange with Android, without internet carrying the payload.
- Log export from both phones and validation in the development workspace.

The recorded M1 pass supports proceeding to M2. New adapters and additional device combinations require their own evidence. Gate iOS 26-specific behavior at runtime; keep minimum supported OS versions explicit in the app targets.

## 7. Transport options and verified caveats

The installed-device workflow and Gate A baseline have been demonstrated in M1. Use the recorded configuration as the starting point; evaluate alternatives when a concrete requirement or measured failure justifies the work.

### 7.1 Transport decision table

| Option | Role in TrailMesh | Main limitation | Decision |
|---|---|---|---|
| Google Nearby Connections | Implemented M1 iPhone↔Android adapter | Extend device evidence; define production trust and report exchange | Integrate in M2. |
| Custom BLE GATT | Alternative for compact cross-platform bundles | More fragmentation, reliability, and security work; iOS advertising asymmetry | Time-boxed fallback spike. |
| Local Wi-Fi with authenticated application protocol | Controlled no-internet exchange on a shared LAN | Requires a LAN/hotspot; does not prove spontaneous trail discovery | Diagnostic/fallback transport, clearly labeled. |
| Apple Wi-Fi Aware and Android Wi-Fi Aware | Potential higher-throughput direct transport | Hardware, pairing, entitlement, and cross-platform interoperability gates | Stretch experiment. |
| Apple Multipeer Connectivity | Apple-only reference or throwaway experiment | Does not provide the required Android API path; current deprecation status | Do not choose as core. |
| QR/file transfer | Contact exchange and debug bundle inspection | Manual; not opportunistic radio networking | Supporting tool only. |

### 7.2 Nearby Connections

**Implemented adapter:** the M1 probes use Nearby point-to-point encounters, Android advertising, and BLE-requested iPhone discovery. Both directions exchange generated bytes in one session. Automatic SDK acceptance is restricted to this synthetic-data probe. M2 must define signed public-report acceptance and metadata exposure before carrying real reports; private messages use the separate verified-contact encryption profile.


Google documents offline nearby discovery, connection, and encrypted data exchange, including Android/iOS support. Its connection flow includes acceptance and authentication; keep SDK link acceptance separate from application-level trust. Do not treat link encryption as end-to-end message encryption. [Nearby overview](https://developers.google.com/nearby/connections/overview), [Swift connection management](https://developers.google.com/nearby/connections/swift/manage-connections)

Select a strategy supported by both selected SDK versions. Begin with one active peer and a point-to-point exchange. Measure discovery time, payload completion, permissions, and restart behavior. Record SDK analytics/privacy behavior in the dependency review. Never assume an underlying radio or connection mode solely from the API name.

Google announced that automatic enabling of Bluetooth/Wi-Fi by Nearby will be removed, with changes scheduled for late 2026. TrailMesh must handle disabled radios and ask the user to enable them. [Official change announcement](https://developer.android.com/blog/posts/upcoming-changes-to-the-nearby-connections-api)

Do not depend on tiny connectionless advertisements carrying application reports. Any such SDK feature requires separate documentation and interoperability evidence.

### 7.3 Core Bluetooth and the iPhone background boundary

Implementation note (Issue #36): the generated-byte probe uses automatic iPhone discovery of Android advertisers, BLE-only requests, an app-owned saved session and a local Live Activity with `bluetooth-central`. On iOS 26 this is a supported integration to evaluate; a finite finishing-and-pause fallback preserves progress when the activity is unavailable. Apple explicitly qualifies the Live Activity privilege when the locked screen turns fully off: scanning restrictions change again and there is no supported workaround for that broader privilege. Keep screen-off discovery as a separate measured gate; never equate a displayed activity, saved session or foreground success with continuous mesh operation. [Apple engineer qualification](https://developer.apple.com/forums/thread/815189)

Apple documents changed scan and advertisement behavior in the background, including service UUID overflow behavior and omitted local names. This is a particular concern for Android discovering a backgrounded iPhone. Test iPhone-as-central and iPhone-as-peripheral separately. [Apple background guide](https://developer.apple.com/library/archive/documentation/NetworkingInternetWeb/Conceptual/CoreBluetooth_concepts/CoreBluetoothBackgroundProcessingForIOSApps/PerformingTasksWhileYourAppIsInTheBackground.html)

The current Core Bluetooth overview describes expanded privileges with an instantiated `CBManager` and a Live Activity started before backgrounding. However, an Apple engineer clarifies that a locked screen which is off changes scanning behavior even with a Live Activity. Treat foreground, background with screen on, lock screen visible, and screen off as different test states. [Core Bluetooth](https://developer.apple.com/documentation/corebluetooth/), [Apple engineer clarification](https://developer.apple.com/forums/thread/815189)

**Project policy:** no background claim without measured evidence for the exact phone/OS/adapter/state. A successful Core Bluetooth experiment does not establish equivalent behavior for the Nearby SDK. A running session also does not prove fresh discovery after suspension.

### 7.4 Wi-Fi Aware and Apple-specific frameworks

Apple describes Wi-Fi Aware as secure direct communication without an access point, with pairing, supported-device requirements, and app capabilities. Its mention of use while an app is running in the background must not be read as an unlimited execution entitlement. Android also exposes Wi-Fi Aware, but a common technology name does not prove that two particular application implementations interoperate. [Apple Wi-Fi Aware](https://developer.apple.com/documentation/WiFiAware), [Android Wi-Fi Aware](https://developer.android.com/develop/connectivity/wifi/wifi-aware)

Current Apple Multipeer documentation marks relevant APIs deprecated. In any case, selecting an Apple-only framework would not satisfy the required Android path. [Multipeer Connectivity](https://developer.apple.com/documentation/MultipeerConnectivity)

### 7.5 Android background operation

Android background work and foreground services also have restrictions. A user-started visible session may support longer operation, but process death, permissions, OS version, and vendor power management remain relevant. Choose the appropriate service type and permissions only after checking the target API level. [Android BLE background guidance](https://developer.android.com/develop/connectivity/bluetooth/ble/background), [Foreground services](https://developer.android.com/develop/background-work/services/fgs)

Do not use location, audio, accessibility, or other unrelated capabilities as a pretext to evade background rules on either platform.

## 8. Mandatory feasibility experiments

First complete the remote-workflow gate in section 6.6. Gate A requires a build installed on the actual local iPhone, not merely a successful remote simulator run.

### 8.1 Gate A — physical foreground interoperability

Build minimal apps before building the product UI. Exchange known bytes both directions with internet unavailable and required local radios enabled.

Test 256-byte, 2-KiB, and 8-KiB application objects; validate hashes. Run at least 20 deliberate 30-second contacts in each direction on the target device pair. Initial gate: at least 18/20 complete the 2-KiB exchange, with no silent corruption. Report the entire distribution and failures; passing this small sample is not a production reliability claim.

Evidence: hardware/OS/SDK versions, permission setup, strategy, per-attempt discovery/setup/transfer times, success counts, and packet/object hashes.

If Nearby fails, allow at most two additional weeks for a BLE GATT foreground spike. If neither works, document the blocking issue and agree a scope change with the project owner/mentor. A LAN demonstration is an explicitly reduced transport scope, not evidence that spontaneous cross-platform trail exchange works.

### 8.2 Gate B — lifecycle matrix

For each promising adapter, measure both directions with each phone in these states:

| State | What must be distinguished |
|---|---|
| Foreground, screen on | Baseline discovery and transfer. |
| Background behind another app | Existing connection versus fresh discovery. |
| Lock screen visible | With and without any supported active-session mechanism. |
| Screen off for 1, 5, 15, and 30 minutes | Discoverability and actual bundle completion after delay. |
| Low power/battery saver | Scan, transfer, and session behavior. |
| OS-terminated process | Documented restoration versus no restart. |
| User force-quit/stopped | Never assume automatic recovery. |
| Reboot before first unlock | Key and protected-file availability. |
| Permission revoked or radio toggled | Recovery without crash or misleading state. |

For iOS, compare Live Activity off/on only where the adapter genuinely supports the relevant path. Do not leave a debugger attached for the final measurements: debugging can change lifecycle behavior.

Initial sample: ten trials per selected state/direction, expanding the uncertain cells. Save failures and inconclusive results. The resulting capability table belongs in both the diploma and release notes.

### 8.3 Gate C — brief encounters and energy

Test 5-, 10-, and 30-second physical contact windows at measured distances, stationary and walking. Discovery can consume the entire window. Model failed discovery as failure, not as a zero-byte successful contact.

Measure an idle baseline and a 60-minute exchange session under controlled screen, map, location, and battery settings. Record thermal state and power-tool measurements where available. Battery percentage alone is coarse evidence. Establish a practical budget only after these measurements.

### 8.4 Gate D — persistence, keys, and mapping

- Save a report, kill/restart the app, and verify it can relay unchanged.
- Complete encryption/decryption and signature vectors on both platforms.
- Verify a relay cannot decrypt a contact's message.
- Restart with networking disabled and render the prepared region, labels, and route.
- Check keys and data access while locked; security defaults must not be weakened simply to improve experimental background behavior.

### 8.5 Gate E — architecture freeze

By the end of month two, produce a short architecture decision record selecting the foreground adapter, device support set, cryptographic library/profile, map source, and measured background capabilities. The default if background results are poor is **foreground exchange plus optional best-effort active session**, preserving the diploma's routing contribution.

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

The transport-independent product engines implement [exchange-v1](protocol/exchange-v1-profile.json), separate from synthetic probe-v2. Its [literal valid/invalid frames](protocol/exchange-v1-vectors.json) are shared by Python, Kotlin and Swift. The binary payload begins with `TMXR`, major/minor version and message type, then source and destination encounter nonces. A four-byte unsigned big-endian length precedes each payload. Negotiation accepts only supported versions and public-report capabilities; later frames bind both nonces. Local link generations prevent stale callbacks and actions from affecting a replacement encounter. These nonces do not authenticate a peer or encrypt the link.

The profile specializes the message families above into `HELLO`, `SUMMARY`, `REQUEST`, `OFFER`, `CHUNK`, `RECEIVED`, `CLOSE` and `DONE`. HELLO carries capabilities without identity keys, routes or a peer clock. Each direction advances one report at a time, allowing one incoming and one outgoing transfer. Inventory pages inspect at most eight stored candidates plus one lookahead and retain a continuation cursor even when all candidates are ineligible. The store persists a local scan cursor across encounters and restarts, resetting it at the end of the database for the next encounter. It never wraps within an active encounter. At most eight pages and 32 offered reports per direction are allowed. A later encounter can examine further inventory. Encoded traffic has a 256 KiB application processing/transmission budget per encounter, with one additional 44-byte terminal CLOSE allowed for bounded shutdown. Oversized SDK callbacks are discarded; this budget does not constrain malicious radio traffic before the SDK delivers it. Local hard bounds still apply after negotiating smaller frames and chunks.

The sender rechecks eligibility after a request. The receiver reserves at most one 8 KiB incoming object, accepts identical overlapping bytes, and rejects inconsistent overlaps. Durable validation, report insertion and remaining-hop persistence precede a positive `RECEIVED`. A storage or clock failure closes the encounter without a positive result. A cancelled generation suppresses its pending ACK even if its repository commit already completed; saved bytes remain intact. A received ACK is a peer's claim of local acceptance, not proof of recipient delivery.

For an offered hop budget `H`, the receiving store saves `H - 1` in additive schema v4 forwarding metadata. Duplicate input can reduce but never increase that budget. Zero-hop reports remain readable but cannot be advertised or forwarded. The immutable author hop cap, signed bytes, ID and observation time remain unchanged. Existing pre-exchange rows without forwarding metadata retain their author cap. These cooperative hop counters do not constrain hostile relays.

The caller supplies monotonic elapsed time for five-second negotiation, ten-second idle and thirty-second encounter limits and must drive timeout ticks when the link is quiet. Interrupted partial objects are discarded and retried from byte zero after reconnect. Completed objects are reconciled against the repository. Native fake-link tests exercise this contract. Product radio adapters connect these engines to Nearby cluster; physical session and relay acceptance remain #27 and #4.

The [API 26 storage measurement](apps/android/benchmark-results/report-store-api26-v1.json) uses 5,154 signed synthetic reports near the 25 MiB logical budget. Full verified map/history/forwarding queries held the repository lock for about 12 seconds and delayed concurrent ingestion; a bounded eight-candidate inventory page took about 26 ms. This emulator result requires a map/history pagination or reviewed snapshot strategy before UI/radio integration in #26/#27. Preserve integrity and clock checks while addressing contention. The measurement does not establish physical-device performance or radio behavior.

#### Local relevance and bounded repository reads

Admission and replication permission are enforced before local transmission selection. Both repositories retain the 20 new remote reports per author per hour limit, the 25 MiB total store with a 5 MiB local-authoring reserve, and the 10,000 replay-marker bound. The selected exchange adapters delegate incoming admission to those repositories independently of local relevance. The encounter engines retain their 32-offer, eight-summary-page, 262,144-byte and 30-second limits. A report's local priority cannot increase these budgets. Relevance filters outgoing inventory and reloads, while observation time and ID determine local display ordering. No coarse interest hints or route geometry are transmitted.

`RelevancePolicy.diagnostics` provides aggregate candidate and selected counts with counts for each typed decision reason. These local diagnostic values contain neither report IDs nor route geometry. Selected-adapter regressions exercise the existing admission and resource limits alongside relevance filtering. The enforcement lives in native `ReportRepository`, `ExchangeSession` and the selected `ReportExchangeStore` adapters.

The [local relevance profile](protocol/relevance-v1-profile.json) defines equivalent Python, Kotlin and Swift decisions over verified report projections. An explicit manual area, a usable GPS area, and an optional route corridor combine by union. Routes stay local. The area radius accepts 100 m through 50 km. Route corridors accept 100 m through 10 km, defaulting to 1 km, with at most 2,048 points. Spherical distance handles longitude wrap and polar coordinates. Report accuracy never widens the selected region. GPS fixes older than five minutes, dated in the future, or less accurate than 1 km require an explicit manual area or usable route. Missing usable configuration produces a configuration-required result.

Selection does not replace signature, expiry, quarantine, quota or forwarding checks. The encounter freezes its local context and rechecks outgoing eligibility when loading bytes. Changing interests requires replacing the affected encounter. Local candidate selection sorts newest observations first, then ID. Exchange inventories retain the existing ascending-ID wire contract and advance through empty filtered pages using the last inspected raw candidate.

Native map/history page APIs verify at most 64 raw candidates plus one unverified lookahead. They return a continuation cursor even when expiry or bounds remove every result. Observation-descending and ID-ascending index seeks release database access after each page. Additive schema v5 introduces the matching index while preserving signed bytes and v4 forwarding state. Existing full-result APIs remain available for compatibility; production consumers use bounded operations. The hiking interface and offline-map work remain separate milestone tasks.

#### Product session development test

The native product targets include a development panel for creating explicitly marked synthetic signed reports, consenting to public sharing, starting and stopping sessions, inspecting saved reports and exporting redacted evidence. The fixed synthetic area is centered on Sofia. Reports created by this control use a one-hour lifetime and a three-step forwarding cap. The [session profile](protocol/session-v1-profile.json) fixes the separate product service, temporary advertisement format, resource bounds and diagnostic fields.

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
python -m tools.transport.validate_report_logs phone-a.json phone-b-after-restart.json phone-c.json --bundle-id ORIGINAL_REPORT_ID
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

The [pinned Python report reference](https://github.com/DarianGanev/TrailMesh/blob/705dfe65a947c7bc4a5039dd75152ca58eeeadd0/tools/protocol/report.py) implements the initial public-report contract alongside a language-neutral [admission profile](protocol/report-v1-profile.json) and [literal test vectors](protocol/report-v1-vectors.json). Run `bash tools/restore-python-tools.sh` before using the Python reference or log validators. `validate_report(raw: bytes, *, now_ms: int)` returns immutable verified canonical bytes and a report projection, or a typed `invalid`, `expired`, or `unsupported` rejection with a fixed redacted reason. The caller supplies a nonnegative safe-integer clock estimate; an invalid caller clock raises `ValueError`. This reference slice does not perform persistence, duplicate/quota decisions, ACKs, or peer trust checks. Native stores must pass these vectors before integration.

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

## 12. Routing algorithms

Implement routing behind one interface. Separate **admission**, **replication permission**, **transfer priority**, and **eviction**. A high priority score does not authorize unlimited replication.

### 12.1 Baseline A — bounded epidemic flooding

Offer every valid unexpired missing bundle allowed by local resource limits. Use deterministic ordering by local class and age, with ID as tie-breaker. Track accepted transfers to avoid immediate repeated sends.

“Bounded epidemic” is the correct name because storage, expiry, and contact bandwidth prevent ideal unlimited flooding. It is simple and useful as a baseline, but can waste bandwidth on irrelevant information.

### 12.2 Baseline B — Binary Spray-and-Wait

For unicast messages, start with `L = 8` forwarding tokens. With `n > 1`, give `floor(n/2)` to a previously unserved relay and retain the rest. A holder with one token waits for the destination. Sweep L over 2, 4, 8, and 16 in experiments. This limited-copy idea follows Spray-and-Wait research. [Spyropoulos, Psounis, and Raghavendra](https://ee.usc.edu/netpd/assets/001/51985.pdf)

Token ownership is local mutable state, not a field that every relay can independently reset from the signed envelope. To avoid inventing tokens when ACKs are lost:

1. Sender durably reserves tokens under a unique transfer ID.
2. Receiver stores data and the pending grant idempotently, without forwarding rights for those tokens.
3. Sender receives durable acceptance, records the grant committed, and sends `TOKEN_COMMIT`.
4. Receiver activates that grant once. Repeated messages replay the same state.
5. After an uncertain crash/disconnect, sender does not reclaim possibly committed tokens merely because a timer expired. Reconcile with that peer or abandon the reservation.

This favors token conservation over perfect utilization. Crash and message-loss tests must demonstrate no token multiplication among cooperating implementations. Malicious devices can copy data or cheat; there is no global offline enforcement authority.

For public reports, there is no unique destination. Define a separate **limited-copy geocast adaptation**: forwarding-token splits control carrier replication, while a node whose local interest intersects the report region may consume a non-forwardable terminal copy. Report its recipient fan-out separately. Do not present it as the original unicast algorithm without qualification.

### 12.3 Baseline C — PRoPHET-style forwarding

Use an encounter-predictability baseline: strengthen a peer estimate after contact, age old estimates, and use transitive information to prefer a carrier with a better estimate for the destination. The reference protocol is RFC 6693. TrailMesh's simplified baseline must be labeled PRoPHET-style, not fully RFC-conformant. [RFC 6693](https://www.rfc-editor.org/rfc/rfc6693)

Proposed simplified simulator equations:

```text
encounter: P(a,b) ← P(a,b) + (1 − P(a,b)) × p_init
aging:     P(a,b) ← P(a,b) × gamma^k
transitive:P(a,c) ← max(P(a,c), P(a,b) × P(b,c) × beta)
```

Declare `k` as the number of elapsed 30-minute aging units; initialize `p_init=0.75`, `gamma=0.98`, and `beta=0.25`. These are chosen experiment parameters. Forward only when improvement exceeds epsilon 0.05, and use the same replication/resource caps as the compared policy.

Stable destination encounter histories conflict with privacy-preserving rotating identifiers. Therefore use stable simulated identities in the research baseline, disclose this advantage, and disable destination-history forwarding in the public app unless a consented identity mechanism exists. Regional encounter estimates are a different geography-oriented variant, not equivalent PRoPHET behavior.

### 12.4 Proposed TrailMesh GeoRoute policy

The custom policy asks two questions:

1. Is this report useful to the peer itself?
2. Is the peer a better carrier toward interested users or the report's region?

Inputs available without exact route disclosure:

- Report location, category, observation age, and local evidence score.
- Optional coarse interest/route cells shared during this encounter.
- Optional coarse travel direction and destination region, separately consented.
- Local contact history aggregated by region, where enabled.
- Remaining contact byte budget, buffer allowance, and local battery policy.
- Missing-bundle inventory and already acknowledged transfers.

Default route sharing is off. With consent, share an unordered capped set of cells along a route; do not send the full polyline, timestamps, home location, or contact list. For an initial implementation, use geohash precision 5 as a coarse bucket, while calculating actual local distance in meters for scoring. Geohash cells are not equal-area squares; the corridor width remains a separate explicit parameter.

Proposed normalized report score:

```text
F = exp(−ln(2) × age_seconds / category_half_life_seconds)
R = 1 if within peer's chosen corridor; otherwise exp(−distance_m / 3000)
C = local evidence score in [0,1]
S = locally capped category/severity weight in [0,1]
G = estimated carrier improvement in [0,1], or 0 if unknown
D = diversity bonus in [0,1] for underrepresented relevant cells

utility = F × (0.40R + 0.25S + 0.15C + 0.15G + 0.05D)
priority = utility / sqrt(max(encoded_size_bytes, 256))
```

These weights are an initial hypothesis. Tune on training scenarios only, freeze before evaluation, and include ablations. Never present the score as a probability that a report is true.

Use nonnegative age after clock validation. Initially set each category's half-life to half its default relevance lifetime. When the peer shares no area/route preference, set R to a neutral 0.5 and G to zero rather than inferring a hidden route. Use local interest for local display independently of this transfer score. Missing evidence starts from the declared evidence prior; missing inputs must not produce NaN or an accidental maximum priority.

Private messages cannot be scored from their plaintext. Prioritize direct recipient matches, then local-origin/fairness policy and limited-copy budget. Only use an optional coarse destination region if the sender explicitly authorizes that metadata disclosure. Do not infer a friend's current location from address tags.

### 12.5 Scheduler

Suggested service classes: control/valid receipts, direct-recipient messages, locally relevant reports, other private relays, other public relays. Reserve at most 10% of estimated bytes for control, then weighted round-robin across eligible data classes. Unused shares are borrowed. Give age-based service opportunities so low-scoring objects are not permanently starved.

```text
on_encounter(peer, budget):
    context = bounded_peer_context(peer)
    candidates = indexed_candidates(context)
    eligible = validate_local_policy_and_missing_ids(candidates)
    eligible = enforce_forwarding_tokens(eligible)
    while budget.has_room and contact.active:
        item = fair_queue.next_by_policy(eligible)
        result = transfer(item)
        persist_result_and_token_transition(result)
        budget.charge(actual_control_and_data_bytes)
```

Do not compute priority over an unbounded full-database scan for every received packet. Cache scores for the encounter and invalidate on relevant evidence changes.

### 12.6 Eviction

Delete expired relay payloads first, then invalid/quarantined overflow, then low-utility relays according to per-class budgets. Never silently delete the user's only undelivered outgoing message to make room for strangers' traffic. If the outbox is full, show a recoverable storage error.

A terminal copy received without forwarding rights remains readable but is not offered onward. Token state is reconstructed from durable transfer records, never from an inferred copy count.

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

## 14. Encrypted private messaging

### 14.1 Trust establishment

MVP messaging is one-to-one text between contacts added before separation. Exchange a QR contact card in person and compare a short fingerprint. The card contains version, Ed25519 identity public key, X25519 encryption public key, random inbox capability tag, and a signature binding those fields. It contains no private keys.

A fingerprint checked in person authenticates the intended contact key. A signature on an unverified QR card alone does not prove who presented it. Key changes require a clear warning and re-verification. No server-dependent key lookup is necessary during a hike.

### 14.2 Recommended cryptographic profile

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

## 15. Offline maps and routes

Prepare downloadable mountain regions rather than requiring a detailed map of the entire Earth. The first region is Rila, including the Malyovitsa hut-to-peak example. After preparation, the app must render the region, search named places, and calculate a new hiking route with the internet completely disabled. Region preparation requires connectivity. Offline use must require no paid routing API, card, or billing account.

The selected renderer candidates are MapLibre Native Android 13.5.4 and iOS 7.0.0, which explicitly support local PMTiles files. Valhalla Mobile 0.6.6 supplies the on-device route engine, paired with graph data built by Valhalla 3.9.2. The iPhone product requires iOS 17.0 or later for the C++ runtime used by the route engine. These are implementation selections. Successful native rendering, routing, and physical-device acceptance require recorded tests. [Android PMTiles support](https://github.com/maplibre/maplibre-native/blob/android-v13.5.4/platform/android/docs/data/PMTiles.md), [iPhone PMTiles support](https://github.com/maplibre/maplibre-native/blob/ios-v7.0.0/platform/ios/MapLibre.docc/PMTiles.md), [Valhalla Mobile](https://github.com/Rallista/valhalla-mobile/tree/0.6.6)

A renderer is not a map-data license. Select a provider/package that explicitly permits the intended offline downloads and redistribution, preserve attribution, and record terms and limits. Do not bulk-download standard OpenStreetMap raster tiles for offline packs; that endpoint's policy prohibits such use. [OSM tile policy](https://operations.osmfoundation.org/policies/tiles/)

### 15.1 Region preparation

- Start with the permitted Rila hiking region. Derive map tiles, the routing graph, and named-place search from the same dated OpenStreetMap extract.
- Download tiles, local style, required icons and fonts, a compatible routing graph, a place index, and licenses. Every file has a declared length and SHA-256 hash.
- Show estimated size, zoom range, coverage, provider, and data date.
- Verify the trusted manifest hash before parsing and verify every file before publishing a complete immutable revision as “Ready offline.”
- Support pause/resume, failed download recovery, and explicit deletion.
- Test outside the downloaded extent and show a clear coverage boundary.
- Keep staging, installed map data, and renderer caches separate from signed-report storage. Recover partial downloads after interruption. Cancellation must prevent late publication.
- Keep active renderer and route-engine resources leased. Removal must wait or report busy while a graph is mapped or a renderer uses the pack.
- Resolve all style, tile, font, icon, and graph references to local files. A prepared map must not silently fetch missing resources from the internet.

The mountain map must be daylight-readable and visually coherent. Use clear trail strokes and label contrast, restrained vegetation and water colors, real shaded relief, named peaks and huts, and legible Cyrillic and Latin names. Include mapped minor footpaths, steps, and tracks as well as main hiking trails. Zoom-dependent drawing may reduce clutter, but must preserve minor paths at hiking zooms. OpenStreetMap can omit trails or contain outdated features, so complete real-world coverage cannot be promised. A displayed path does not establish accessibility, safety, markings, or suitability for a particular hiker.

Do not assume any MBTiles or PMTiles file can be opened by every renderer/version. If using packaged archives, prove compatibility in the mapping spike before committing to that format.

### 15.2 Routes

The user selects a start and destination by local place search or map coordinates. Compute the hiking route on the phone using the installed region graph. Return graph-derived geometry, distance, and estimated walking time. Distinguish missing data, outside coverage, a distant path snap, and no connected route. Never replace routing failure with a straight line presented as a walking route.

Use pedestrian routing with access, restriction, and construction checks enabled. Valhalla defaults to difficulty level 2, with an explicit selection from 0 through 6. The mapped Malyovitsa summit approach requires level 3 for the demonstration route. Missing difficulty tags do not establish easy or safe terrain. Routing uses dated map data and cannot establish current trail conditions.

Keep full route geometry locally for map display. The existing relevance contract permits at most 2048 E7 points. A longer route requires tested bounded-error simplification or an explicit route-too-complex result. Do not truncate or sparsely sample it, which would silently change report selection. Exact route geometry must not be transmitted during report encounters or diagnostic export.

A future GPX import can use the same route-selection boundary. Parse defensively with bounded file and point counts, external entities disabled, and validated coordinates. GPX import does not replace the required fully offline route calculation.

Local route relevance can use minimum distance to a simplified polyline, a selectable corridor width initially 1 km, and a spatial index. Direction-of-travel estimates are optional and uncertain. Do not automatically reroute users around hazards without a validated route engine and appropriate context.

Location is optional for manual report placement. GPS position can be available without internet, but acquisition and accuracy vary. Display accuracy and allow correction. Background location recording is not required for MVP.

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

The current native public-report repositories use a stricter clock-safety policy: expired report bytes and elapsed seen IDs are reclaimed only after explicit confirmation of clock accuracy and deletion. Admission reports quota instead of automatically deleting data under an unverified clock. This replaces automatic seven-day public-history deletion for this implementation. After a confirmed backward clock correction, existing reports are quarantined as identifiable history, never forwarded or presented as current, and remote author allowance is conservatively retained for one hour. The product interface must expose recovery and cleanup clearly; the current development screens do not yet implement those flows.

On expiry, remove forwarding eligibility immediately even if history is retained. On user deletion, remove local data and keys as requested; explain that already distributed public observations and ciphertext copies cannot be remotely recalled. A retraction can propagate, but it is not guaranteed erasure.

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

## 20. Simulator and testing strategy

### 20.1 Simulator responsibilities

Create a deterministic discrete-event simulator in Python. It models nodes moving along trails, opportunities to meet, discovery/setup loss, finite throughput, storage, replication, report relevance, expiry, private destinations, and optional gateways.

Inputs are versioned configuration files. Outputs are raw events, per-run metrics, aggregate tables, and charts. Every run records seed, code commit, configuration hash, policy version, and trace provenance.

```yaml
scenario: branching_trail
seed: 1042
duration_seconds: 21600
nodes: 50
mobility: trail_graph
contact_model: measured_foreground_profile_v1
buffer_bytes_per_node: 26214400
routing: georoute_v1
initial_forwarding_tokens: 8
route_sharing_fraction: 0.5
gateway_enabled: false
```

This is an intended configuration shape, not an already available command or calibrated profile.

### 20.2 Contact realism

Contact does not begin transferring application data at the instant two simulated nodes become geographically close. Apply a discovery success probability, measured setup-time distribution, and application goodput after setup. Debit inventory, framing, retransmission, and authentication costs.

Calibrate foreground and any supported background profiles separately. If only one phone pair has been measured, say so. Use sensitivity ranges rather than inventing a universal range or throughput value. Bluetooth range is not a fixed outdoor circle in reality.

Keep an optimistic ideal-contact model only as a clearly labeled upper-bound comparison. The real routing policy cannot access future encounters or other nodes' hidden routes. An offline oracle may be used as a separate bound, not as an ordinary competitor.

### 20.3 Scenario families

1. Sparse linear trail with walkers in both directions.
2. Branching trail network with destination-specific relevance.
3. Popular hut/hub producing repeated contacts and congestion.
4. Isolated groups with no temporal path between them.
5. Sparse gateway near the trailhead.
6. Unreliable discovery and predominantly short contacts.
7. Inaccurate or stale route intent.
8. No users sharing route intent.
9. Malicious flood and coordinated contradictory reports.
10. Dense population where blind replication overwhelms buffers.

Use synthetic routes first, then one permitted real trail graph. Any volunteer traces require consent, minimization, and de-identification. A real map underneath synthetic movement does not make it a real human movement dataset.

### 20.4 Test layers

| Layer | Necessary tests |
|---|---|
| Domain unit tests | Expiry, age calculations, route distance, evidence caps, ranking ties, fair scheduling. |
| Protocol conformance | Canonical serialization, IDs, signatures, malformed input, version negotiation. |
| Crypto interoperability | Swift↔Kotlin vectors, wrong key, tampered metadata, forged sender, replayed receipt. |
| Persistence integration | Duplicate concurrent ingest, migration, disk full, transactional ACK, token transitions. |
| Transport integration | Disconnect, reconnect, duplicate chunks, out-of-order delivery, timeout, cancellation. |
| Property/fuzz tests | Bounded allocation, parser robustness, token conservation, no expired forwarding. |
| Physical device tests | Real radios, no internet, lifecycle matrix, power observations. |
| Product acceptance | Map preparation, report creation, multi-hop relay, private delivery, understandable states. |

### 20.5 Failure injection

Crash sender/receiver immediately before and after durable commit, before/after ACK, and before/after token commit. Simulate low disk, wrong clock, lost response, duplicate batch, invalid signature, missing map glyphs, and revoked permissions.

Do not rely on emulators or iOS simulators to prove peer radio feasibility. They are valuable for domain/UI tests only within their supported capabilities.

## 21. Metrics and evaluation

### 21.1 Metric definitions

| Metric | Definition |
|---|---|
| Unicast delivery ratio | Unique messages decrypted by intended destination before expiry / eligible generated messages. |
| Delivery latency | Time from creation to first valid recipient acceptance, reported for delivered messages with delivery ratio alongside it. |
| Relevant report coverage | Delivered relevant `(report, user)` pairs before expiry / all predefined relevant pairs. |
| Reachable-pair coverage | Same calculation restricted to pairs with a feasible temporal path, reported separately. |
| Useful-information yield | Sum of fixed evaluation utility for first relevant deliveries / total radio bytes. |
| Transfer overhead | Control bytes + duplicate data bytes + relay bytes, with categories shown separately. |
| Duplicate ratio | Bytes for already possessed bundles / total application data bytes. |
| Expiry waste | Bytes spent on copies never consumed usefully before expiry / transmitted bytes. |
| Encounter success | Contacts delivering at least one valid new requested object / attempted contacts. |
| Setup cost | Discovery and connection time distributions, including failures/timeouts. |
| Buffer pressure | Peak bytes, eviction counts, and outbox admission failures. |
| Energy | Measured device energy or battery delta per controlled interval, plus bytes/useful deliveries. |
| Fairness | Delivery coverage by route, node cohort, and data class; include lower percentiles. |

“Eligible” and “relevant” must be defined before experiments. For public reports, one initial definition is that the user's route corridor intersects the report's area during its validity window. Compute this independently from each algorithm's ranking output. Do not define utility as “whatever GeoRoute scores highly,” which would bias the result.

The all-pairs denominator measures practical usefulness; the reachable-pairs denominator separates structural disconnection from policy failure. Report both rather than quietly excluding impossible cases.

### 21.2 Fair comparison

- Run direct-only, bounded epidemic, limited-copy, PRoPHET-style where applicable, and GeoRoute.
- Evaluate unicast and public geocast as separate workloads with explicit adaptations.
- Use identical mobility traces, generated traffic, buffer budgets, and contact capacities.
- Apply equal copy limits when isolating the priority policy's effect; also report native-policy comparisons.
- Charge metadata and history exchange to the contact budget.
- Use at least 30 seeds for key synthetic scenarios if practical.
- Tune weights on training scenarios; evaluate on held-out scenarios and seeds.
- Report median, percentiles, uncertainty intervals, and failure counts.
- Account for undelivered messages as censored/failed observations rather than giving them zero latency.
- Use paired comparisons on matched seeds and bootstrap confidence intervals where suitable.

### 21.3 Ablations and hypotheses

Compare GeoRoute without route relevance, without freshness, without carrier improvement, and without evidence scoring. Vary route-sharing participation, inaccurate routes, contact setup cost, bundle size, and replication budget.

Exploratory target: achieve 15% higher useful-information yield than bounded epidemic at a comparable relevant coverage, or materially lower bytes at comparable coverage. This is a **research hypothesis**, not an acceptance condition that justifies selective reporting. If it fails, explain where and why.

A successful diploma requires a functioning system and credible evaluation, not a predetermined win.

## 22. Observability and diagnostics

Structured local events should capture session ID, adapter/version, lifecycle state, stage durations, byte counts, bundle kind counts, rejection codes, and storage usage. Do not log message text, secret keys, complete contact cards, exact routes, or raw inbox tags.

For controlled tests, bundle IDs can be included in an explicit debug export with test identities. Normal logs should use short per-export pseudonyms so unrelated sessions cannot trivially be correlated. Exports are user-initiated, bounded, and redact sensitive data by default.

A diagnostic screen should answer: Is the radio available? Which permissions are missing? Is discovery active? What was the last failure? How many bundles were durably received? What capability is known for this lifecycle state?

Simulator telemetry is richer but must be labeled synthetic. Avoid a live map of real strangers or a global social-contact graph as a debugging convenience.

## 23. Stack and repository structure

### 23.1 Suggested stack

| Component | Starting choice | Gate |
|---|---|---|
| iOS UI/application | Swift + SwiftUI + structured concurrency | Supported Xcode and actual phone deployment. |
| Android UI/application | Kotlin + Jetpack Compose + coroutines | Actual Android permissions and SDK compatibility. |
| Transport | Nearby Connections; M1 point-to-point probe implemented | Signed-report integration and production trust policy in M2. |
| Alternative transport | Native BLE GATT | Only if needed; independently tested. |
| Local database | SQLite with GRDB on iPhone / Room on Android | Transaction and migration tests. |
| Maps | MapLibre Native with licensed offline data | Full offline render after restart. |
| Cryptography | Maintained libsodium-compatible bindings | Cross-platform vector and packaging spike. |
| Protocol | Versioned canonical JSON + exact fixtures | Canonicalization and signature tests. |
| Simulator/analysis | Python, NumPy, pandas, plotting library | Deterministic events and reproducible environment. |
| Optional gateway | Python/FastAPI + PostgreSQL/PostGIS | Deferred until peer vertical slice works. |
| Automation | GitHub Actions or equivalent | macOS iOS build runner plus Linux/Android jobs. |

SwiftUI, Kotlin, Nearby, GRDB/Room report repositories, protected native signing identities, the Python fixture tooling, and GitHub Actions are implemented in the current foundation. Compose, MapLibre, private-message bindings, simulator dependencies, and the gateway are planned choices; verify versions, licenses, and integration before adding them.

### 23.2 Repository

The current tracked layout is:

```text
trailmesh/
  README.md
  TrailMesh.md
  CHANGELOG.md
  LICENSE
  apps/
    ios/                      # iPhone product and GRDB report repository
    android/                  # Android product and Room report repository
  protocol/
    fixture-v1.json
    probe-v2-vectors.json
    report-v1-profile.json
    report-v1-vectors.json
  tools/
    protocol/                 # Signed-bundle reference and tests
    transport/                # Exchange contracts and log validation
  probes/transport/
    android/                  # Native probe, Gradle wrapper, and tests
    ios/                      # Native probe, Xcode project, widget, and tests
    evidence-physical-v1.json
    evidence-template-v1.json
  .github/
    workflows/quality.yml
    dependabot.yml
  .coderabbit.yaml
  .editorconfig
  .gitattributes
  .gitignore
```

Extend the product targets as the vertical slice develops. Add `simulator/` during the research milestone and `gateway/` only when that optional service is implemented. Create additional documentation where a concrete decision or experiment needs it; do not add empty scaffolding or duplicate this specification across folders.

Inside each app, separate domain, persistence, transport, cryptography, features, and diagnostics. Keep the probes available as an independent transport baseline while product integration develops.

Build outputs, local SDK settings, map packs, personal traces, and signing material belong outside tracked Git content. Keep small redacted evidence summaries and reproducible fixtures in the repository.

## 24. CI/CD and release process

The current `Quality` workflow runs on pull requests, pushes to `main`/`develop`, and manual dispatch. It uses read-only repository permissions and pinned action revisions; checkout credentials are not persisted. Superseded runs for the same pull request are cancelled.

Current checks:

- **Change detection:** selects platform jobs from changed paths. Workflow edits or an unavailable base commit run both platforms; manual dispatch also runs both.
- **Protocol and transport contracts:** validates the frozen fixture, canonicalization/signature vectors, bounded exchange behavior, and redacted-log tooling.
- **Android transport probe:** runs unit tests, builds the APK, and publishes the test artifact when relevant files change.
- **iOS transport probe:** runs the frame and session tests on an iPhone simulator when relevant files change.
- **Unsigned iPhone probe package:** builds and validates the device app and Live Activity extension, then publishes the IPA and checksum when relevant files change.
- **Dependency review:** examines dependency changes on pull requests.

Documentation-only changes do not run native builds. Markdown formatting and document-heading checks are not CI gates. GitHub secret scanning and push protection complement the repository's secret exclusions. Dependabot targets `develop` for scheduled Actions, Python, and Android dependency updates, grouping routine updates to reduce noise.

Normal feature work uses short-lived branches from `develop`, focused commits, and pull requests linked to an issue, milestone, and project card. Assign the pull request only to the repository owner and apply relevant labels. Request CodeRabbit review, wait for CI and the actual review decision, address valid findings, then merge with a merge commit and delete the feature branch. Preserve logical commits rather than squash merging.

Add database migration tests, simulator checks, and product-app builds as those components are introduced. Protocol or crypto changes require shared cross-platform vectors and an explicit compatibility decision. CI results do not substitute for physical radio tests.

Use the current unsigned IPA/AltStore installation cycle for device iteration. Introduce a signed beta distribution pipeline when needed, with credentials held in protected secret storage. Each tagged demonstration release records the commit, protocol version, supported device matrix, known failures, reset instructions, and matching experiment manifest. Preserve a known-good build before rehearsals.

## 25. Nine-month milestones

**Current position:** M1 Foundation is complete; M2 Durable exchange is the next implementation milestone. GitHub milestones and issues are the live work tracker. The nine-month table below describes the overall schedule, not nine separate GitHub milestones. The GitHub sequence is M1 Foundation, M2 Durable exchange, M3 Private messaging, M4 Research simulator, M5 GeoRoute, M6 Evaluation, and M7 Demo and release.

Plan for roughly 36 weeks with variable school workload. This assumes consistent part-time effort and mentor access; it is not a guaranteed estimate. Keep 15–20% of the schedule for integration, writing, and unexpected failures.

| Month | Deliverables | Exit evidence | Scope control |
|---|---|---|---|
| 1 | Device/tooling inventory, protocol fixture, field UI/UX baseline, foreground transport spike, initial lifecycle matrix | Install/update/log-export cycle; documented map-first screen and session behavior; actual iPhone/Android foreground bytes with hashes | No background guarantee; no polished secondary flows before feasibility evidence. |
| 2 | Transport decision, durable signed report storage, report/map vertical slice, session controls, permitted offline map spike | Stored and deduplicated report survives restart; prepared map works offline; active public-report session behavior and limitations recorded | Freeze the first adapter only after physical evidence; no per-encounter prompt in the target public-report UX. |
| 3 | iPhone map/report experience, Android companion, expiry and three-device relay | A -> B -> C public report with A absent; restart B; usable field workflow on both platforms | Keep Android interface smaller; no photos or social feed. |
| 4 | Verified contacts, private message screens and encrypted envelope, delivery receipts, quotas | Relay cannot decrypt; false receipt rejected; public-report sharing remains separate | One-to-one text only. |
| 5 | Deterministic simulator, bounded epidemic and limited-copy baselines, measured contact profiles | Repeatable traces and token-conservation tests | Simulator supports research before visual animation. |
| 6 | PRoPHET-style comparison, GeoRoute, privacy controls, initial ablations | Shared-policy fixtures and preliminary held-out results | Freeze tuning procedure. |
| 7 | Field/lifecycle measurements, accessibility walkthrough, integration hardening, optional public gateway | Failure injection passes; field tasks are understandable; gateway-off core still works | Drop gateway if critical work slips. |
| 8 | Final experiments, statistical analysis, thesis draft, usability evaluation | Reproducible result package with failures, limitations, and usability findings | Feature freeze. |
| 9 | Defect fixes, thesis revision, mentor review, presentation rehearsals | Tagged build, finished report, repeatable demo and backup recording | No major new transport or crypto scheme. |

Monthly mentor review: demonstrate one working capability, inspect evidence, review risks, and decide the next bounded milestone. Begin writing background/methodology chapters early; do not leave the whole diploma document for month nine.

## 26. MVP, diploma completion, and stretch scope

### 26.1 MVP — minimum usable prototype

- One prepared offline region and GPX display on iPhone.
- Compact public reports with immutable signed envelopes.
- Android creates/receives/relays compatible bundles.
- Foreground exchange over a proven cross-platform adapter.
- Persistent deduplication, expiry, bounded storage, and recovery.
- Encrypted one-to-one text between preverified contacts, with explicit uncertain delivery.
- A three-phone two-hop test.

### 26.2 Diploma completion requirements

All MVP items plus:

- A deterministic simulator with realistic contact setup costs.
- Bounded epidemic, limited-copy, PRoPHET-style where meaningful, and GeoRoute evaluation.
- At least one substantive ablation and sensitivity analysis.
- Measured foreground/background capability matrix.
- Security/threat model and adversarial/failure tests.
- Reproducible research artifacts and a documented limitations section.
- A clear live demonstration and a labeled recorded fallback.

An optional gateway adds value but may be omitted with explanation if device networking and research require the time.

### 26.3 Stretch goals, in priority order

1. Best-effort user-started active sessions on measured supported states.
2. Optional public gateway and richer regional sync.
3. Better inventory compression and partial transfer resumption.
4. Route-aware private-message forwarding with explicit metadata consent.
5. Additional Android/iPhone models and OS versions.
6. Wi-Fi Aware experiment.
7. Contact-tag rotation and stronger messaging key evolution using an established library.
8. Carefully bounded photos, organization enrollment, or smarter report clustering.

Cut animations, large media, global identity/reputation, live tracking, sophisticated cloud services, and full navigation before cutting protocol correctness or evaluation quality.

## 27. Risks and decision register

| Risk | Likelihood/impact | Response and trigger |
|---|---|---|
| iOS screen-off discovery unreliable | High / high | Foreground baseline; Gate B evidence; no silent-background promise. |
| Apple build/sign/install pipeline not yet validated | Unresolved / high | Prove section 6.6 in month one. |
| Remote iteration delays or hosting/account costs | Medium / medium | Measure turnaround, add early log export, automate builds, and avoid a long rental commitment before the gate passes. |
| Target Android SDK/hardware incompatibility | Medium / high | Gate A on actual device; test alternative device/adapter. |
| Sparse adoption creates no paths | High / high | Controlled groups, simulation, truthful delivery states. |
| Scope exceeds one student | High / high | Android companion scope, one region, optional gateway, feature freeze. |
| Custom crypto mistake | Medium / critical | Established primitives/library, fixed profile, review and vectors. |
| Battery cost too high | Medium / high | Explicit sessions, measured duty cycles, pause controls. |
| Bad reports create misplaced confidence | High / high | Age/evidence display, no safety guarantee, conflicts visible. |
| Map rights or package incompatibility | Medium / medium | Licensed provider and full offline spike before UI investment. |
| Simulation is unrealistically optimistic | High / high | Measured setup/failure costs and sensitivity tests. |
| Copy tokens multiply after failures | Medium / high | Durable grant protocol and crash-boundary testing. |
| Protocol diverges across languages | Medium / high | Shared vectors in CI and frozen schema. |
| SDK or OS changes mid-project | Medium / high | Pin demo versions, record changes, rerun device matrix. |
| Demo venue radio interference | Medium / high | Rehearse, reduce data, use foreground, preserve recorded evidence. |

Required architecture decisions: transport selection; minimum OS versions; key/encryption profile; canonical encoding; route-sharing representation; map provider; routing parameters; gateway inclusion; background feature wording.

Each decision record contains context, alternatives, measured evidence, choice, limitations, and conditions for revisiting. Unknowns remain named experiments, never invisible assumptions.

## 28. Diploma structure and evaluation plan

Suggested title:

**TrailMesh: Geography-Aware Opportunistic Dissemination of Outdoor Reports and Encrypted Messages Across Mobile Devices**

Suggested chapters:

1. Problem and motivation: fresh information without reliable infrastructure.
2. Related work: offline maps, opportunistic networks, flooding, limited-copy routing, PRoPHET, mobile lifecycle restrictions, and encrypted relaying.
3. Requirements and scope: user needs, privacy, resources, and platform boundaries.
4. Architecture and protocol: immutable bundles, transfer state machine, persistence, and messaging.
5. Proposed GeoRoute policy: mathematical definition, privacy inputs, and complexity.
6. Implementation: iPhone-primary application and Android interoperability.
7. Methodology: simulator, contact calibration, scenarios, metrics, seeds, and fairness.
8. Results: numerical comparisons, ablations, physical measurements, and failures.
9. Threats to validity: device sample, synthetic mobility, route assumptions, key identities, clocks, and user density.
10. Conclusions and future work: supported claims and remaining questions.

Explain how this differs from a quick map-and-Bluetooth prototype: it specifies and validates a distributed persistence protocol, distinguishes link transfer from end-to-end delivery, evaluates routing choices under measured constraints, and manages security and uncertain evidence.

### 28.1 Reproducibility package

- Tagged source revision and dependency lockfiles.
- Protocol schema and valid/invalid vectors.
- Scenario configuration and random seeds.
- Raw or appropriately redacted event logs and checksums.
- Scripts/commands for producing each table and figure.
- Device/OS/SDK matrix and test setup photographs without private content.
- List of failed experiments and deviations from the original plan.
- Demonstration recording and written procedure.

Do not claim academic novelty without reviewing related work. Cite inspirations honestly. The earlier idea discussion referenced other projects; independently verify those before using their descriptions or performance in the thesis.

### 28.2 Completion rubric

The diploma should be judged on functioning cross-platform offline exchange, correctness under interruptions, protection of private content, sound experimental method, clarity of the proposed routing contribution, and candid limitations. High visual polish helps the presentation but cannot substitute for those criteria.

## 29. Presentation and demonstration

### 29.1 Main seven-minute scenario

Use three physical devices: A is the primary iPhone, B an Android relay, and C a compatible recipient phone. Prepare the region and contacts before the demonstration. Use fictional test identities and a clearly labeled synthetic report.

1. **Explain the problem:** the map shows a spring, but the map cannot say whether water is flowing today.
2. **Prove preparation:** disable internet while keeping the transport's required local radios enabled. Show the downloaded map and gateway-disabled state. Document the actual setup.
3. **Start once:** A's hiker starts the clearly labeled trail session before putting the phone away. Explain what public data can be exchanged and how to stop the session.
4. **Create:** A records "Demo: spring reported dry" and a separate private message addressed to C.
5. **First encounter:** A and B pass within range while the session is active. The intended public-report flow transfers the eligible report without per-encounter approval. B stores the separate private bundle as opaque ciphertext.
6. **Separate:** A leaves radio range. If practical, restart B to demonstrate persistence.
7. **Second encounter:** B later meets C; C receives the original report and decrypts the private message. B never displays private text.
8. **Explain delivery and evidence:** show durable relay status and report age. If the tested transport still requires a foreground screen or peer action, state that limitation and demonstrate the strongest verified behavior instead of presenting the target UX as already achieved.
9. **Show research:** display a chart comparing useful coverage and bytes under the same scenario and explain one case where GeoRoute loses or offers no benefit.

Keep the report's original observation timestamp visible to demonstrate that forwarding does not make it fresh again. Show identical bundle IDs in a researcher view if useful, without overwhelming the audience with implementation details.

### 29.2 What the demo proves

It proves offline local exchange, persistent multi-hop carriage, and recipient-only decryption on the demonstrated configuration. It does not prove unlimited range, guaranteed delivery, unrestricted background discovery, or real emergency reliability.

Two phones can prove cross-platform exchange and a relay's persistence, but cannot prove a physical three-node A→B→C chain. If only two phones are available, explicitly separate that demonstration from a simulated third node.

### 29.3 Backup plan

Preserve a screen recording of the exact physical scenario, plus redacted transfer logs and a deterministic simulator replay. Label the recording and simulation clearly. A local-LAN fallback can demonstrate application protocol behavior, but must be described as a different transport setup.

Rehearse with the same phones, OS versions, build, permissions, map data, and expected venue conditions. Keep a reset procedure that clears only test data, reinstalls test contact cards, and does not delete personal keys.

## 30. Instructions for the AI coding agent

### 30.1 Operating rules

Treat this document as the intended scope and initial design. Do not implement all sections at once. Start with evidence-producing vertical slices. Distinguish source-verified platform facts, proposed engineering choices, and measured behavior in every decision.

Do not invent successful device tests, benchmark numbers, background guarantees, working library integrations, or cryptographic vectors. If devices, the Apple build environment, credentials, or third-party access are unavailable, complete independent simulator/domain work and identify the exact blocked gate.

Keep the iPhone as the primary product. Android compatibility is required, even if its initial UI is smaller. Never quietly substitute an Apple-only transport, web prototype, or cloud chat for the core offline exchange.

### 30.2 Current execution sequence

1. Inspect the working tree, applicable instructions, current milestone issues, and M1 evidence. Preserve existing work.
2. Review the interface requirements in section 5 and keep Explore as the home screen.
3. Implement transactional signed-report ingest, canonical validation, deduplication, expiry, and restart recovery.
4. Integrate a durable acknowledgement with the encounter state machine; distinguish received bytes from a verified, committed report.
5. Demonstrate physical A → B → C delivery with A absent and the original signed bytes preserved, including a restart of B.
6. Build the offline-map/report vertical slice and minimal Android equivalent.
7. Integrate relevant public-report exchange into the one-start trail session, with bounded recovery and explicit production trust rules.
8. Recheck physical behavior when transport/lifecycle code changes; extend the measured device/state matrix.
9. Continue with verified contacts and encrypted text in M3, then the simulator, routing policies, evaluation, and demonstration milestones.

Do not repeat completed M1 work as a new foundation task or treat synthetic-byte transfer as a completed report feature. Keep optional gateway work behind the core delivery milestones.

### 30.3 Current implementation backlog

Use GitHub issue numbers as the task identifiers; avoid maintaining a second ticket list with invented IDs.

| Issue | Deliverable | Done when |
|---|---|---|
| [#3](https://github.com/DarianGanev/TrailMesh/issues/3) | Durable signed report storage | Verified ingest, duplicate handling, expiry, and restart tests pass. |
| [#4](https://github.com/DarianGanev/TrailMesh/issues/4) | Three-device store-carry-forward | Physical A → B → C with A absent, relay restart, and unchanged signed content. |
| [#26](https://github.com/DarianGanev/TrailMesh/issues/26) | Map-first hiking interface and reports | Prepared region renders offline and users can create, browse, and inspect locally stored reports. |
| [#27](https://github.com/DarianGanev/TrailMesh/issues/27) | One-start public-report session | Eligible reports send and receive without role selection or per-encounter public-report approval. |
| [#38](https://github.com/DarianGanev/TrailMesh/issues/38) | Android discovery recovery | Retry behavior after peer completion is diagnosed and bounded recovery verified. |

Check the issue's current acceptance criteria before implementation. For each task, include relevant tests, observed outcomes, limitations, and a focused reviewable change. Keep regression tests with the behavior they verify.

### 30.4 Definition of done for a feature

- User behavior and scope are clear.
- Necessary domain/integration tests pass.
- Cross-platform fixtures pass if protocol behavior changed.
- Failure and permission-denial behavior is implemented.
- Storage and processing remain bounded.
- No sensitive content appears in diagnostics.
- Documentation describes actual behavior and measured platform limits.
- Physical checks are completed or explicitly listed as outstanding; simulated evidence is labeled.

### 30.5 Decisions that require revisiting scope

Escalate architectural consequences rather than quietly changing the project if: no iPhone↔Android foreground adapter works; no workable Apple build/sign/install pipeline can be established; the crypto binding cannot safely meet the profile; map redistribution is not permitted; or the nine-month schedule cannot support both app correctness and evaluation.

Routine code organization, test scaffolding, and reversible implementation choices do not require repeatedly asking the user to approve work already within this specification.



## 31. References and evidence boundaries

These are primary documentation or research sources checked during preparation. Links support platform facts and prior algorithms; the proposed TrailMesh design, numerical budgets, and scheduling formula are this document's engineering proposals. Recheck evolving APIs before implementation.

| Source | Why it matters |
|---|---|
| [Xcode host requirements](https://developer.apple.com/support/xcode/) | Apple build toolchain compatibility. |
| [Apple TestFlight](https://developer.apple.com/testflight/) | Installing remotely produced builds for local phone tests. |
| [TestFlight internal testers](https://developer.apple.com/help/app-store-connect/test-a-beta-version/add-internal-testers) | Internal testing account/group setup. |
| [Google Nearby Connections overview](https://developers.google.com/nearby/connections/overview) | Offline nearby communication and SDK scope. |
| [Nearby Swift setup](https://developers.google.com/nearby/connections/swift/get-started) | iOS integration starting point; validate selected version. |
| [Nearby Swift connection management](https://developers.google.com/nearby/connections/swift/manage-connections) | Acceptance and authentication flow. |
| [Nearby radio-management changes](https://developer.android.com/blog/posts/upcoming-changes-to-the-nearby-connections-api) | Announced late-2026 behavior change. |
| [Apple Core Bluetooth](https://developer.apple.com/documentation/corebluetooth/) | Current framework and Live Activity guidance. |
| [Apple background processing guide](https://developer.apple.com/library/archive/documentation/NetworkingInternetWeb/Conceptual/CoreBluetooth_concepts/CoreBluetoothBackgroundProcessingForIOSApps/PerformingTasksWhileYourAppIsInTheBackground.html) | Background scanning/advertising differences; older guide, check against current SDK. |
| [Apple engineer response on screen-off scanning](https://developer.apple.com/forums/thread/815189) | Crucial qualification to broad Live Activity interpretations; not a universal device measurement. |
| [Apple Wi-Fi Aware](https://developer.apple.com/documentation/WiFiAware) | Supported direct-connect framework and pairing/capability considerations. |
| [Android Wi-Fi Aware](https://developer.android.com/develop/connectivity/wifi/wifi-aware) | Android-side capability and availability checks. |
| [Apple Multipeer Connectivity](https://developer.apple.com/documentation/MultipeerConnectivity) | Apple-specific scope and current API status. |
| [Android BLE background guidance](https://developer.android.com/develop/connectivity/bluetooth/ble/background) | Process and background connection constraints. |
| [Android foreground services](https://developer.android.com/develop/background-work/services/fgs) | User-visible long-running work requirements. |
| [RFC 9171, Bundle Protocol Version 7](https://www.rfc-editor.org/rfc/rfc9171) | DTN conceptual reference; TrailMesh does not claim conformance. |
| [RFC 8785, JSON Canonicalization Scheme](https://www.rfc-editor.org/rfc/rfc8785) | Deterministic bytes for signatures and IDs. |
| [RFC 6693, PRoPHET](https://www.rfc-editor.org/rfc/rfc6693) | Encounter-based routing reference. |
| [Efficient Routing in Intermittently Connected Mobile Networks: The Multiple-Copy Case](https://ee.usc.edu/netpd/assets/001/51985.pdf) | Spray-and-Wait family from its authors. |
| [libsodium sealed boxes](https://libsodium.gitbook.io/doc/public-key_cryptography/sealed_boxes) | Recipient encryption and lack of sender authentication by itself. |
| [MapLibre Native iOS](https://maplibre.org/maplibre-native/ios/latest/documentation/maplibre/) | Renderer and offline-region capabilities. |
| [MapLibre Native Android OfflineManager](https://maplibre.org/maplibre-native/android/api/-map-libre%20-native%20-android/org.maplibre.android.offline/-offline-manager/index.html) | Android offline-region API. |
| [OSM tile usage policy](https://operations.osmfoundation.org/policies/tiles/) | Restrictions on the standard raster tile service. |

**Final design boundary:** the intended result is a credible cross-platform offline prototype and a rigorous routing study. Any background capability must be described at the granularity actually tested. The project remains worthwhile even when iOS requires users to open the app for reliable encounters.
