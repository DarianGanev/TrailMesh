# Simulation and evaluation methods

[TrailMesh documentation](../TrailMesh.md)

For commands, results and limitations, see [the simulator](../simulator/README.md), [public reports](../simulator/M6.md) and [private messages](../simulator/M6-private.md).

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

## 28. Reproducibility

- Tagged source revision and dependency lockfiles.
- Protocol schema and valid/invalid vectors.
- Scenario configuration and random seeds.
- Raw or appropriately redacted event logs and checksums.
- Scripts/commands for producing each table and figure.
- Device/OS/SDK matrix and test setup photographs without private content.
- List of failed experiments and deviations from the original plan.
- Demonstration recording and written procedure.
