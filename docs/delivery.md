# Release process and design decisions

[TrailMesh documentation](../TrailMesh.md)

The [changelog](../CHANGELOG.md) tracks releases. The [acceptance criteria](testing.md) describe what still needs evidence on phones.

## 24. CI/CD and release process

The current `Quality` workflow runs on pull requests, pushes to `main` and `develop`, version tags matching `v[0-9]*.[0-9]*.[0-9]*`, and manual dispatch. It uses read-only repository permissions and pinned action revisions; checkout credentials are not persisted. Superseded runs for the same pull request are cancelled.

Current checks:

- **Change detection:** selects platform jobs from changed paths. Workflow edits or an unavailable base commit run both platforms; manual dispatch also runs both.
- **Protocol and transport contracts:** validates the frozen fixture, canonicalization/signature vectors, bounded exchange behavior, and redacted-log tooling.
- **Android transport probe:** runs unit tests, builds the APK, and publishes the test artifact when relevant files change.
- **iOS transport probe:** runs the frame and session tests on an iPhone simulator when relevant files change.
- **Unsigned iPhone probe package:** builds and validates the device app and Live Activity extension, then publishes the IPA and checksum when relevant files change.
- **Dependency review:** examines dependency changes on pull requests.

Documentation-only changes do not run native builds. Markdown formatting and document-heading checks are not CI gates. GitHub secret scanning and push protection complement the repository's secret exclusions. Dependabot targets `develop` for scheduled Actions, Python, and Android dependency updates, grouping routine updates to reduce noise.

The [Quality workflow](../.github/workflows/quality.yml) also builds both product apps, checks native reports and exchange frames against the Python reference, and runs emulator and simulator tests. The [routing simulator workflow](../.github/workflows/simulator.yml) runs separately and compares repeated outputs. Protocol or crypto changes require shared cross-platform vectors and an explicit compatibility decision. CI results do not substitute for physical radio tests.

Use the current unsigned IPA/AltStore installation cycle for device iteration. Introduce a signed beta distribution pipeline when needed, with credentials held in protected secret storage. Each tagged demonstration release records the commit, protocol version, supported device matrix, known failures, reset instructions, and matching experiment manifest. Preserve a known-good build for rollback.

## 26. Scope and acceptance

Both apps support offline maps for Rila, Pirin and Vitosha. They can [plan a route across connected regions](maps.md). The [public gateway](../gateway/README.md) is optional. Private messages use a separate [encrypted envelope](../protocol/private-letter-v1.md).

The original requirements below provide a baseline for evaluation. GPX display was an early target. The current [route planner](maps.md) uses places and waypoints. The [two-phone probe](transport.md) used generated data. Testing [public report relays](testing.md#29-three-device-test) and private message delivery still requires physical phones.

### 26.1 Original prototype requirements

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

See the simulator results for [public reports](../simulator/M6.md) and [private messages](../simulator/M6-private.md). Use the [field procedure](../simulator/M6-field.md) to record device measurements separately.

### 26.3 Original stretch goals

1. Best-effort user-started active sessions on measured supported states.
2. Optional public gateway and richer regional sync.
3. Better inventory compression and partial transfer resumption.
4. Route-aware private-message forwarding with explicit metadata consent.
5. Additional Android/iPhone models and OS versions.
6. Wi-Fi Aware experiment.
7. Contact-tag rotation and stronger messaging key evolution using an established library.
8. Carefully bounded photos, organization enrollment, or smarter report clustering.

## 27. Risks and decision register

| Risk | Likelihood/impact | Response and trigger |
|---|---|---|
| iOS screen-off discovery unreliable | High / high | Foreground baseline; Gate B evidence; no silent-background promise. |
| An iPhone build passes CI but fails to install or update | High impact | Repeat the [build and device checks](transport.md#66-build-and-device-regression-gate) after signing or provisioning changes. |
| Remote iteration delays or hosting/account costs | Medium / medium | Measure turnaround, add early log export, automate builds, and avoid a long rental commitment before the gate passes. |
| Target Android SDK/hardware incompatibility | Medium / high | Gate A on actual device; test alternative device/adapter. |
| Sparse adoption creates no paths | High / high | Controlled groups, simulation, truthful delivery states. |
| Scope exceeds available resources | High / high | Keep the [offline workflow](../README.md#try-it-on-the-trail) usable on both platforms with the gateway disabled. |
| Custom crypto mistake | Medium / critical | Established primitives/library, fixed profile, review and vectors. |
| Battery cost too high | Medium / high | Explicit sessions, measured duty cycles, pause controls. |
| Bad reports create misplaced confidence | High / high | Age/evidence display, no safety guarantee, conflicts visible. |
| Map rights or package incompatibility | Medium / medium | Licensed provider and full offline spike before UI investment. |
| Simulation is unrealistically optimistic | High / high | Measured setup/failure costs and sensitivity tests. |
| Copy tokens multiply after failures | Medium / high | Durable grant protocol and crash-boundary testing. |
| Protocol diverges across languages | Medium / high | Shared vectors in CI and frozen schema. |
| SDK or OS changes mid-project | Medium / high | Pin demo versions, record changes, rerun device matrix. |
| Radio interference | Medium / high | Test with smaller payloads in the foreground and preserve transfer logs. |

Required architecture decisions: transport selection; minimum OS versions; key/encryption profile; canonical encoding; route-sharing representation; map provider; routing parameters; gateway inclusion; background feature wording.

Each decision record contains context, alternatives, measured evidence, choice, limitations, and conditions for revisiting. Unknowns remain named experiments, never invisible assumptions.

## 30. Contributor guidance

Use the [GitHub milestones](https://github.com/DarianGanev/TrailMesh/milestones) and [issues](https://github.com/DarianGanev/TrailMesh/issues) for the current plan and acceptance criteria. The [build guide](build.md) lists the tools and test commands.

Keep related changes and regression tests together. Run the shared fixtures when the protocol changes. When a change affects permissions, recovery, storage limits, or diagnostics, test the affected behavior and keep sensitive data out of logs. Record which checks ran in CI, in a simulator, and on physical phones.

Bring changes that affect offline exchange between iPhone and Android, app signing and installation, cryptography, or map redistribution to the issue before committing to a different design.
