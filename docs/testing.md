# Acceptance and field testing

[TrailMesh documentation](../TrailMesh.md)

These are test criteria. Record physical observations separately using the [field procedure](../simulator/M6-field.md).

## 25. Acceptance criteria

The [milestones](https://github.com/DarianGanev/TrailMesh/milestones) track progress. These checks describe what each area requires. Recorded results are separate from acceptance criteria.

| Area | Deliverables | Evidence | Scope |
|---|---|---|---|
| Transport | Device/tooling inventory, protocol fixture, field UI/UX baseline, foreground transport spike, initial lifecycle matrix | Install/update/log-export cycle; documented map-first screen and session behavior; actual iPhone/Android foreground bytes with hashes | No background guarantee; no polished secondary flows before feasibility evidence. |
| Storage and maps | Transport decision, durable signed report storage, report/map vertical slice, session controls, permitted offline map spike | Stored and deduplicated report survives restart; prepared map works offline; active public-report session behavior and limitations recorded | Freeze the first adapter only after physical evidence; no per-encounter prompt in the target public-report UX. |
| Relay | Signed reports, expiry and recovery on iPhone and Android | A sends to B. Restart B, take A out of range and verify that C receives the same report from B. | Use the [three-device procedure](#29-three-device-test) and record the platform of each phone. |
| Private messages | Verified contacts, private message screens and encrypted envelope, delivery receipts, quotas | Relay cannot decrypt; false receipt rejected; public-report sharing remains separate | One-to-one text only. |
| Simulation | Deterministic simulator, bounded epidemic and limited-copy baselines, measured contact profiles | Repeatable traces and token-conservation tests | Simulator supports research before visual animation. |
| Routing | PRoPHET-style comparison, GeoRoute, privacy controls, initial ablations | Shared-policy fixtures and preliminary held-out results | Freeze tuning procedure. |
| Field tests | Field/lifecycle measurements, accessibility walkthrough, integration hardening, optional public gateway | Failure injection passes; field tasks are understandable; gateway-off core still works | Gateway is optional. |
| Evaluation | Final experiments, statistical analysis, usability evaluation | Reproducible result package with failures, limitations, and usability findings | Feature freeze. |
| Release | Defect fixes and release verification | Tagged build, finished report, repeatable demo and backup recording | No major new transport or crypto scheme. |

## 29. Three-device test

Use an iPhone (A), an Android relay (B), and a compatible recipient phone (C). Prepare the region and contacts in advance. Use fictional identities and clearly label synthetic reports.

1. Keep A and C out of direct radio range. Disable internet access and the gateway while keeping the required local radios enabled. Verify the downloaded map opens and record the setup.
2. On **each phone (A, B and C)**, open Nearby, choose the same map area around the test report, enable public reports and tap **Start sharing**. Check that sharing is active on each phone and locate the stop control. Keep the apps in the foreground.
3. On A, create the report "Demo: spring reported dry" and a separate private message addressed to C. Record the original observation time.
4. Keep C out of range of both phones while bringing A and B together. Check whether B receives the eligible report without per-encounter approval and stores the private bundle as opaque ciphertext.
5. Move A out of range of both phones. Restart B, reopen TrailMesh and check that the report survived. If sharing stopped, start it again for the same area and record that step. If you skip the restart, mark persistence untested.
6. Confirm sharing is active on B and C, then bring them within range. Check whether C receives the original report and decrypts the message. Verify that B never displays the private text.
7. Check the relay's saved status and report age. Compare bundle IDs where available. Confirm that forwarding did not change the observation time. Record any foreground or manual steps required.

For the routing comparison, plot useful coverage against bytes transferred under identical conditions. Include a scenario where GeoRoute loses or offers no benefit.

### 29.1 Interpretation

A successful run with a relay restart demonstrates offline local exchange, persistent multi-hop carriage, and recipient-only decryption on the demonstrated configuration. It does not prove unlimited range, guaranteed delivery, unrestricted background discovery, or real emergency reliability.

Two phones can prove cross-platform exchange and a relay's persistence, but cannot prove a physical three-node A→B→C chain. If only two phones are available, explicitly separate that demonstration from a simulated third node.

### 29.2 Evidence and reset

Preserve a screen recording of the exact physical scenario, plus redacted transfer logs and a deterministic simulator replay. Label the recording and simulation clearly. A local-LAN fallback can demonstrate application protocol behavior, but must be described as a different transport setup.

Record the phones, OS versions, build, permissions, map data, and radio conditions. Keep a reset procedure that clears only test data, reinstalls test contact cards, and does not delete personal keys.
