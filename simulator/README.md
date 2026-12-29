# Offline message routing

Run from the repository root with Git and Python 3.11 or later. No extra packages are required.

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
