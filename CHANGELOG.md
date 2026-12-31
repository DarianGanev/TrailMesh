# Changelog

## Unreleased

### Hiking

- Download Rila, Pirin and Vitosha independently and plan routes across connected regions.
- Save multiple named hikes and add, reorder or remove stops.
- Estimate travel time from the slope of each trail segment and adjust the remaining time to the hiker’s pace.
- Show offline place guides, photos and nearby landmarks where available. Request an hourly forecast and read the last saved forecast offline.

### Reports and messaging

- Use reports across downloaded maps. Nearby simplifies long routes for matching while navigation keeps the full route. A 5 km area is available when the route is too detailed.
- Let one warning about a storm, ice or a blocked trail move ahead in the exchange queue during its first 15 minutes.
- Download public reports or publish individual observations through an optional [gateway](gateway/README.md).

### Simulation and development

- Add [routing experiments](simulator/README.md) for trail layouts, interrupted transfers, storage limits and recovery. Publish the evaluation of [reports](simulator/M6.md) and [private messages](simulator/M6-private.md).
- Include the required Python tools in a fresh checkout. Run the M5 and M6 experiments with `--summary` to analyze saved runs without repeating the simulation.
- Resolve the Android API 28 test runtime through Gradle before running Robolectric tests.

## Application tags

These entries describe Git tags. Some builds are still drafts. Offline map packs and the iPhone routing framework have separate release histories.

| Tag | Change |
| --- | --- |
| [v0.10.0-beta.4](https://github.com/DarianGanev/TrailMesh/tree/v0.10.0-beta.4) | Handle lost confirmations and recover delivery receipts for private messages. |
| [v0.10.0-beta.3](https://github.com/DarianGanev/TrailMesh/tree/v0.10.0-beta.3) | Start exchanges automatically when another phone appears during a private session. |
| [v0.10.0-beta.2](https://github.com/DarianGanev/TrailMesh/tree/v0.10.0-beta.2) | Relay encrypted messages between phones without internet access. |
| [v0.10.0-beta.1](https://github.com/DarianGanev/TrailMesh/tree/v0.10.0-beta.1) | Pair contacts by QR code and keep encrypted conversation history on each phone. |
| [v0.9.0-beta.2](https://github.com/DarianGanev/TrailMesh/tree/v0.9.0-beta.2) | Adjust screen layouts and controls to fit different phone sizes. |
| [v0.9.0-beta.1](https://github.com/DarianGanev/TrailMesh/tree/v0.9.0-beta.1) | Introduce the sample hike during onboarding and update map navigation. |
| [v0.8.0](https://github.com/DarianGanev/TrailMesh/tree/v0.8.0) | Show hut and summit details, nearby reports and route previews. |
| [v0.7.0](https://github.com/DarianGanev/TrailMesh/tree/v0.7.0) | Include elevation changes in hiking time estimates. |
| [v0.6.2](https://github.com/DarianGanev/TrailMesh/tree/v0.6.2) | Update hike, report and Nearby controls on Android. |
| [v0.6.1](https://github.com/DarianGanev/TrailMesh/tree/v0.6.1) | Fix map and panel layouts on iPhone. |
| [v0.6.0](https://github.com/DarianGanev/TrailMesh/tree/v0.6.0) | Redesign the map and active hike controls. |
| [v0.5.0](https://github.com/DarianGanev/TrailMesh/tree/v0.5.0) | Start Nearby trail sessions on iPhone and Android. |
| [v0.4.0](https://github.com/DarianGanev/TrailMesh/tree/v0.4.0) | Download maps and plan hiking routes offline. |
| [v0.3.0](https://github.com/DarianGanev/TrailMesh/tree/v0.3.0) | Store, validate and exchange signed trail reports. |
| [v0.2.1](https://github.com/DarianGanev/TrailMesh/tree/v0.2.1) | Explain missing Nearby permissions during connection setup. |

## [0.2.0] - 2026-10-14

M1 transport foundation: native test probes, shared protocol validation, and recorded physical exchange evidence.

### Protocol fixture

- Frozen protocol v1 RFC 8785 canonicalization, SHA-256 bundle ID, and Ed25519 verification vector.
- Reference Python tooling and tests for strict Base64URL, duplicate-key rejection, and signature verification.

### Transport foundation

- Native iPhone and Android probes with one-start, bidirectional generated-byte exchange over Nearby Connections.
- Probe-v2 wire vectors, duplicate-safe progress, bounded retries, session checkpoints, and redacted log validation.
- Android foreground-service ownership and iPhone Live Activity integration with saved pause/resume behavior.
- Recorded M1 physical evidence: 20/20 exchanges in each direction for 256-byte, 2-KiB, and 8-KiB payloads with Wi-Fi and mobile data disabled; a separate 2-KiB background run also completed in both directions.

### Development workflow

- CI for shared protocol contracts, Android tests/builds, iPhone simulator tests, and unsigned device IPA packaging.
- Change-scoped native CI jobs and grouped dependency updates targeting `develop`.
- Updated README and specification for the completed M1 foundation and M2 implementation backlog.
- Removed unused Android callback/error helpers and their obsolete tests; aligned editor line endings with Git's LF policy and excluded local Kotlin compiler caches.

### Release hardening

- Sync the Android checkpoint's parent directory after atomic replacement and reject accepted progress if syncing fails.
- Reject overflowing JSON numbers in the signed-bundle reference parser.
- Correct acceptance-threshold regression coverage and publish probe version 0.2.0 build 3 on both platforms.

## [0.1.0] - 2026-09-18

### Added

- Comprehensive TrailMesh diploma specification.
- GitFlow solo-project workflow and public repository foundation.
- CodeRabbit configuration prepared for repository review.
- Initial project plan and quality workflow.

### Not yet implemented

- Mobile applications and transport adapter.
- Bundle protocol fixtures and cryptographic implementation.
- Offline map pack and routing simulator.

This is a documentation/foundation release, not a usable outdoor or messaging application.
