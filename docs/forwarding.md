# Message forwarding

[TrailMesh documentation](../TrailMesh.md)

These algorithms decide which messages to carry between phones. The [simulator](../simulator/README.md) compares them. For hiking directions, see [offline maps](../docs/maps.md).

## What runs on the phones

When two phones have little time to exchange reports, the order matters. Both apps give priority to a storm, an icy or blocked trail, or a blocking obstruction observed less than 15 minutes ago. One fresh warning can move ahead in the queue. The report can still be relevant after the priority window closes.

When proximity ranking is enabled, the phone checks a narrower area around its selected route or map location. It uses a quarter of the selected radius or corridor width, with a minimum of 100 metres.

[Android priority rules](../apps/android/app/src/main/java/org/trailmesh/app/persistence/ReportPriority.kt) · [iPhone priority rules](../apps/ios/Sources/TrailMeshReports/ReportPriority.swift) · [Measured trade-offs in simulation](../simulator/M6.md)

## 12. Routing algorithms

The sections below describe the design alternatives and experimental policies. The simulator compares strategies that are not all available in the mobile apps.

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
