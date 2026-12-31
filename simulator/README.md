# Offline message routing

Run the simulator from the repository root with Git and Python 3.11 or later.
The baseline scenarios use the standard library. Install NumPy for the statistical tests and Matplotlib for charts.

For the final evaluation in Bulgarian, see [public reports](M6.md), [private messages](M6-private.md) and [phone tests](M6-field.md).

```sh
python -m unittest discover -s simulator
python -m simulator.run --scenario all --runs 30 --out simulator/results/matrix
```

The first run uses the seed in the configuration. Each subsequent run increments it by one. Use a separate `--out` directory for each experiment to avoid replacing results. The default is `simulator/results`. Compare `metrics.csv` across policies for the same seed. Each seed folder contains a manifest, the message and contact trace and one transfer log per policy.

## Public reports and link failures

```sh
python -m simulator.run --scenario all --runs 30 --workload reports --out simulator/results/public
python -m simulator.run --scenario all --runs 30 --workload reports --failures --out simulator/results/public-loss
python -m simulator.run --scenario all --runs 30 --failures --out simulator/results/private-loss
```

A report describes the author's position when created. Each hiker subscribes to an area within three trail segments of their starting point. Distance follows the trail through junctions and never crosses disconnected paths. This fixed area models a selected region, not a future route. The trace records eligible readers before any policy runs, excluding the author. A carrier can only check the current peer's interest.

Coverage counts unique first saves per eligible (report, reader) pair. Mean fan-out counts readers per generated report, including reports with no readers. Yield assigns one unit per first relevant save per decimal MB of modeled radio traffic. Direct sharing serves interested peers only. Flooding lets every reader forward. Limited-copy sharing splits tokens for uninterested carriers and gives interested readers a terminal copy without spending tokens. PRoPHET needs a single destination, so it only runs for private messages.

Both profiles include discovery misses and setup delays. The optional failure profile uses a separate seeded random stream to fail 10% of discovered setups and cut 25% of remaining links at a uniform byte offset. These are synthetic stress settings. A cut after the last offered frame costs no extra bytes. The trace records setup failures and cutoffs, while policy logs record partial transfers and lost confirmations.

## Synthetic trails

Without an override, the simulator runs the scenario in `linear.json`. Use `--scenario` with one name below or `all` to compare them. Each seed generates the same messages across scenarios. The manifest hashes the effective configuration after applying the override.

| Scenario | Layout with 30 segments |
| --- | --- |
| synthetic-linear | One trail with two endpoints. |
| synthetic-branching | Three arms of ten segments meet at one junction. Walkers leaving the junction choose either other arm at random. |
| synthetic-isolated | Two separate 15-segment paths. Even and odd node IDs stay on opposite paths. The CSV counts impossible cross-group messages in both `cross_group_messages` and the overall denominator. Same-group delivery can still fail. |
| synthetic-hut | The same three arms with a hut at the junction. Walkers stay at least ten steps there. A fresh shuffle allocates at most three simultaneous links per step at the hut. |

These layouts share a total segment budget. Use a multiple of six segments when comparing all four.

## Contact model

At each step walkers either pause (20%) or advance one segment, turning around at the ends. Walkers in the same segment pair randomly for one step. Each phone can use one link at a time. Every policy sees the same pairs, discovery outcomes, setup times and messages. The configuration contains illustrative assumptions pending phone measurements.

Direct delivery only sends to the destination. Bounded epidemic sends every missing message that fits. Binary Spray-and-Wait splits tokens between carriers and reserves the last one for direct delivery. PRoPHET-style forwarding adds the encounter estimates from TrailMesh section 12.3 to that same copy budget. It assumes stable synthetic identities and pays for history exchange.

Both directions share the capacity left after setup. Inventory and control traffic go first, then destination transfers, then relay transfers. Older messages go first with ties broken by ID. Senders skip frames that cannot fit the planned contact or reach the receiver before expiry. Unexpected cuts charge the bytes sent. Partial payloads are discarded and retried from the start on a later encounter. The last 16 of 64 overhead bytes model confirmation. If they are lost, the receiver still keeps the complete payload. Limited-copy relays hold the reserved grant inactive until the same pair completes a later inventory exchange. The model includes reconciliation in inventory cost. Buffers reject new arrivals when full and retain accepted messages until expiry. Other carriers cannot see a delivery unless they meet the destination and check its inventory.

Delivery ratio counts first destination acceptance by the end of the run over all generated messages, including disconnected pairs, storage rejections and messages generated near the end. Mean latency covers delivered messages only. Relay bytes are a subset of payload bytes. Radio bytes include payload and modeled control costs.

These experiments exclude process crashes, real cryptographic operations and background behavior. Acceptance measures receiver storage, not proof of delivery at the sender. Use the phone tests for those observations.

## Temporal reachability

Each `simulator.run` seed folder includes `reachable.json` with the earliest arrival in seconds for each feasible target. The offline calculation replays time-ordered contacts independently of policy decisions. A carrier must already hold the item when a contact begins. A link needs discovery, setup, minimum inventory, framing and enough time to receive the payload before expiry. A missing confirmation does not undo receipt.

The bound assumes each item can use a link alone, with unlimited storage and replication. It does not imply all feasible deliveries can happen together. In `metrics.csv`, `unreachable` counts targets outside that bound and `reachable_missed` counts the rest of the misses. Divide total deliveries by total reachable targets for pooled reachable coverage. A run with no paths leaves that rate blank.

## Crash and recovery

Run `python -m simulator.recovery` to write `simulator/results/recovery.csv`. A disposable Python process models a single transfer using separate sender and receiver SQLite files. It exits without cleanup immediately before or after a transaction commits or a control frame is handed off. The parent opens the same stores, checks durable state, retries with the original ID and repeats the exchange to test idempotence.

The first 60 rows cover six relay stages at five token budgets. The final six cover destination storage, receipt transfer and sender confirmation. Empty fields do not apply. This fault model assumes the peers meet again before expiry and the retry completes. Native app restarts, actual radio behavior and power loss require separate tests.

## Sensitivity experiments

Run the sweep with the standard library. The optional analysis step uses NumPy and Matplotlib (tested with 2.3.5 and 3.10.7).

```sh
python -m simulator.sensitivity --workers 4
python -m pip install numpy matplotlib
python -m simulator.analysis
```

Look in `simulator/results/sensitivity` for the experiment manifest, per-run metrics, summary and paired CSV tables, charts and PDF. For an individual event log, take the profile from the manifest, set its scenario, workload and seed from the CSV, then pass that JSON to `simulator.run --config` with a separate output directory.

Each seed uses identical traffic and meeting schedules across profiles. Buffer sizes range from 4 to 64 KiB with and without added failures. Network profiles change one parameter at 16 KiB. Setup multipliers scale every duration sample. All experiments use the synthetic configuration in `linear.json`.

Each rate pools deliveries and eligible targets across the four layouts. The seed percentiles summarize the distribution of those pooled rates across seeds. Latency weights each completed delivery equally. MB per run averages total modeled radio traffic over individual layout and seed runs. Counts include repeated storage rejections of the same item.

The analysis checks completeness and target counts, then resamples whole seeds with replacement 10,000 times (random seed 1042). Each draw keeps every layout and policy together. The central 95% of bootstrap rates or paired differences gives a pointwise interval. In `paired.csv`, positive differences favor the first policy/profile. Comparisons use the same buffer without added failures, the 16 KiB baseline, or limited copies under the same conditions. These exploratory intervals describe synthetic seed variation only and have no multiple-comparison adjustment.

## GeoRoute v1

Run `python -m simulator.geo_experiment` then `python -m simulator.geo_experiment --summary` (NumPy). The default output is `simulator/results/georoute`. Each of 30 seeds (4100-4129) runs on four layouts with baseline links and a constrained profile (8 KiB, 64 bytes/s). Every policy in a comparison sees identical reports, contacts and eligible readers. The summary subtracts each policy's coverage from full GeoRoute coverage using paired seed intervals.

GeoRoute ranks public offers within the existing terminal and relay classes. It uses the same eight-token budget as limited copies. Section 12.4 supplies the weights. Half-life is half the report lifetime. Severity and evidence are synthetic draws, independent of recipient interest. Diversity uses the inverse count of reports in the same local cell. Carrier gain measures positive improvement in area proximity when both hikers share an area.

Sharing is off by default. The opt-in experiment samples each hiker with probability 0.5 and charges eight bytes per shared cell on each successful setup. Each cell represents four 500 m segments on a synthetic trail arm. This models selected areas, not real hiking routes. No future encounters, private messages or reader lists enter the ranking function. Without a peer cell, relevance is 0.5 and gain is zero.

The comparison includes no sharing and six single-input removals. Each omission drops only the named term, retaining the same shared cells and costs. Removing freshness sets its multiplier to one. The results are exploratory. Use new seeds for evaluation after changing any weights.

## GeoRoute on mapped trails

Use the [Rila map release](https://github.com/DarianGanev/TrailMesh/releases/tag/maps-rila-osm-2026-11-16-v1). Data &copy; [OpenStreetMap contributors](https://www.openstreetmap.org/copyright), ODbL 1.0, via Geofabrik.

```sh
python -m pip install osmium==4.4.0 networkx==3.6 numpy
gh release download maps-rila-osm-2026-11-16-v1 -p rila-source.osm.pbf -D simulator/results
python -m simulator.trails simulator/results/rila-source.osm.pbf
python -m simulator.corridor_experiment --workers 4
python -m simulator.corridor_experiment --summary
```

The extractor checks the source hash and selects ten shortest network paths from near Malyovitsa Hut to trails within 100 m of distinct named peaks. Distances use a local flat projection. The paths (4.4-14.4 km one way) are simulation inputs only.

Each seed (5200-5229) places 50 walkers at random phases of out-and-back hikes at 0.8-1.5 m/s. Every minute, randomly ordered walkers pair once within 60 m. Contacts last the slot regardless of terrain. Both profiles reuse the same encounters and 100 reports with discovery misses and setup delays.

Readers qualify if their planned walk comes within 1 km during report validity, clipped to six hours. All policies assume perfect local interest checks. Disclosure changes offer ranking and traffic while the walks and eligible readers stay fixed. This cannot measure missed reports from incorrect local plans.

Participation grows from zero through 20%, 50%, 80% and 100% in a fixed random order. Volunteers advertise up to eight unordered precision-five geohash cells sampled every 100 m plus the endpoint, costing eight bytes per cell per setup. Stale plans cover the first third. Wrong plans substitute the next itinerary for every other volunteer or all volunteers. The summary counts whose cells changed. Differences include the cost of varying set sizes.

In `simulator/results/corridors`, the manifest records provenance and `runs.csv` contains 4,320 replays. The 2, 4, 8 and 16 token budgets limit forwarding carriers. Terminal saves cost no tokens. In `summary.csv`, coverage differences use the paired bootstrap above in percentage points. References are limited copies, GeoRoute without sharing, the same policy with accurate information and its two-token run.

At eight tokens, limited copies reached 35.18% of eligible pairs on baseline links and 33.21% on constrained links. GeoRoute with 50% accurate sharing reached 35.18% and 33.03%. Full sharing on constrained links produced 32.88% with either accurate or wrong paths. These results describe one overlapping network with synthetic movement and radio settings.

## Can readers carry reports?

After building `trails.json` above, run `python -m simulator.reader_experiment` and
`python -m simulator.reader_experiment --summary`. Results go to `simulator/results/readers`.
The original experiments still give interested readers terminal copies.

GeoRoute v1 sorts offers within a contact. If all offers fit, that order rarely
matters. A reader who receives a terminal copy cannot pass it on, even if they
are the only path to another reader. The new experiment separates this decision
from offer ranking.

- `split` lets readers share the same eight forwarding tokens as other carriers.
  A sender with two or more tokens grants half, rounded down. With one token it
  can still deliver a terminal copy. Missing confirmations suspend grants until
  the same peers reconcile. A reader's first save still counts once.
- `protected` adds a storage rule. Decline a relay-only offer if accepting it
  would push total occupancy past half the buffer. Locally useful reports and
  new observations can fill the rest. Oldest offers go first within each class.
- `ranked` adds v1 scoring without sharing. `padded` also charges the exact
  disclosure bytes while ignoring cells. `shared` uses those cells for ranking
  at the same cost. The v1 comparison uses the same participating hikers.
  Direct, epidemic and original limited copies (`spray`) run on every trace.

Tuning used seeds 6000-6004 on mapped and branching trails. Binary splitting
beat giving readers one token or all but one. Half-buffer admission balanced
coverage on ordinary and constrained links. Evaluation used new seeds 6100-6129
on five layouts, with baseline, constrained and interrupted links. Interrupted
runs add the setup failures and cutoffs described above to constrained links.
The 4,050 runs use the same eligibility assumption as each original layout.
Summary intervals resample paired seeds within each layout and link profile.

Mapped trails, pooled over eligible reader-report pairs:

| Links | v1 | Split | Protected | Shared | Epidemic | Protected minus v1, 95% interval (pp) |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| Baseline | 35.55% | 62.84% | 62.77% | 62.78% | 68.55% | +26.04 to +28.46 |
| Constrained | 33.11% | 53.80% | 53.87% | 52.62% | 56.30% | +19.91 to +21.62 |
| Interrupted | 27.68% | 48.50% | 48.54% | 47.80% | 51.22% | +20.05 to +21.71 |

Protected forwarding used 1.38 MB per baseline mapped run versus 1.00 MB for
v1 and 1.87 MB for epidemic. It reached 91.1% of temporally reachable pairs.
On the synthetic linear layout it lost 0.10 percentage point to v1 on baseline
links. On constrained linear links it gained 10.96 points. The gains come
mainly from granting readers forwarding rights and keeping space for useful
reports. Coarse route disclosure showed no consistent coverage advantage.
These runs measure first saves, without extra credit for urgent reports.

## Warning delivery speed

Run `python -m simulator.urgent_experiment` after extracting the trails, then
`python -m simulator.urgent_experiment --summary` with NumPy. See `simulator/results/urgent`.
The pilot used seeds 7000-7002. The comparison used 7200-7229, five layouts,
three link profiles and ten policies. All use protected reader forwarding and
eight tokens. The highest synthetic severity marks a warning (about one third
of reports). These are simulator labels, not trusted claims from phones.

- `protected` is the oldest-first control. `v1_score` adds the original shared score.
- `urgent` moves one warning under 15 minutes old to the front of each class per
  encounter if it would pass a head offer at most 15 minutes older. Local
  deliveries still precede relays. `reserve` also keeps the last 1 KiB free
  from incoming ordinary reports. Local creation can use that space.
- `fast` extends the age gap to 45 minutes with the same reserve. `fast_off`
  and `fast_v1` apply the promotion to v1 scoring without and with sharing.
- `local` uses the fast promotion and adds 60 seconds divided by the sender's
  count of reports in that cell to queue age. `padded` charges disclosure
  bytes without using them. `cells` adds 60 seconds times peer relevance minus
  its neutral prior, plus 60 seconds times positive relevance gain when both
  share. The adjustment is zero for an unknown peer. This limits how much a
  coarse route can displace an older report.

Each eligible reader counts once. The 15-minute rate excludes reports without
15 minutes of follow-up. Misses count against that rate and contribute 900 s
to capped wait. Mean delivered warning time uses all first saves, including
late ones. Read it alongside coverage because policies can reach different
readers. Intervals in the summary compare on-time rates in percentage points
using 10,000 paired seed draws per layout and link profile.

Equal-weight means of the 15 layout/profile rates, in percent:

| Policy | Warning within 15 min | Warning by expiry or run end | Ordinary | Overall |
| --- | ---: | ---: | ---: | ---: |
| protected | 27.62 | 80.46 | 80.15 | 80.25 |
| fast | 29.63 | 82.97 | 79.59 | 80.69 |
| fast_off | 30.18 | 83.10 | 78.78 | 80.18 |
| fast_v1 | 30.16 | 83.01 | 78.76 | 80.14 |
| cells | 29.61 | 82.96 | 79.52 | 80.63 |

The on-time difference between cells and padded averaged -0.003 percentage
points. All 15 pointwise intervals included zero. On mapped trails with
interrupted links, fast_off improved on-time coverage from 7.38% to 10.81%
(+2.91 to +3.95 points, 95% interval). Baseline mapped links stayed at 13.52%.
A warning cannot reach someone before a usable encounter. The 15-minute window
is an evaluation choice, not a delivery guarantee.

## M5 final comparison

After extracting trails, run `python -m simulator.m5_evaluation` followed by
`python -m simulator.m5_evaluation --summary`. Outputs are in `simulator/results/m5`.
The manifest records the source commit, geometry hash and parameters.
Use Python 3.11+ and NumPy for analysis.

Seeds 8300-8329 cover branching trails (50 walkers, 100 reports) and a denser
mapped scenario (80 walkers, 120 reports). The geometry is reused. Each of
the 3,720 replays uses 8 KiB buffers and 64 bytes/s. The reference profile
assigns warnings to 33% of reports in seeded order. Other profiles vary one
factor at a time: 10% or 60% warnings, 512 or 2,048 bytes instead of 1,024,
shorter or longer setup times, or interrupted links. The six reference
ablations each drop one score term from fast_v1 while keeping the warning
queue, disclosure costs and forwarding rules fixed.

| Reference | Coverage | Within 15 min (warnings) | MB per run | Useful saves/MB |
| --- | ---: | ---: | ---: | ---: |
| Branching, epidemic | 43.68% | 19.50% | 4.02 | 125 |
| Branching, protected | 84.84% | 24.43% | 2.73 | 356 |
| Branching, fast | 85.64% | 28.01% | 2.74 | 358 |
| Mapped, epidemic | 58.15% | 8.56% | 2.96 | 544 |
| Mapped, protected | 54.39% | 9.42% | 2.37 | 636 |
| Mapped, fast | 54.37% | 11.75% | 2.37 | 636 |

Keep fast as the balanced simulation candidate with route disclosure off.
Compared with protected, its pointwise paired 95% intervals for timely
warning gains were positive in all 16 cases. The reference intervals were
+2.94 to +4.21 percentage points on branching trails and +2.05 to +2.63 on
mapped trails. The reserve costs a quarter of the buffer at 2,048 bytes.
Overall coverage there fell 4.33 and 1.85 points respectively.

Using at least equal coverage as a strict comparison, fast beat epidemic
by at least 15% in useful saves per MB on all eight branching profiles.
It lost coverage on all eight mapped profiles. Flooding can exploit more
carriers there. The yield hypothesis does not generalize across layouts.
Removing route relevance from fast_v1 changed reference coverage by less
than 0.2 points in each layout. These data do not justify default disclosure.

Summary percentiles describe seed coverage and per-run mean delay among
deliveries. Undelivered pairs count against coverage. Failure counters are
totals across seeds. Queue reservations are separate from physical capacity
rejections. Intervals use the paired bootstrap above without adjustment for
multiple comparisons. No private traffic or physical phone measurements
enter this comparison.
