# Offline message routing

Run from the repository root with Git and Python 3.11 or later. No extra packages are required.

```sh
python -m unittest discover -s simulator
python -m simulator.run --scenario all --runs 30 --out simulator/results/matrix
```

The first run uses the seed in the configuration. Each subsequent run increments it by one. Use a separate `--out` directory for each experiment to avoid replacing results. The default is `simulator/results`. Compare `metrics.csv` across policies for the same seed. Each seed folder contains a manifest, the message and contact trace and one transfer log per policy.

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

Both directions share the capacity left after setup. Inventory and control traffic go first, then destination transfers, then relay transfers. Older messages go first with ties broken by ID. The model admits whole frames with atomic token grants. A frame that cannot finish before expiry or fit in the contact is skipped. Buffers reject new arrivals when full and retain accepted messages until expiry. Other carriers cannot see a delivery unless they meet the destination and check its inventory.

Delivery ratio counts first destination acceptance by the end of the run over all generated messages, including disconnected pairs, storage rejections and messages generated near the end. Mean latency covers delivered messages only. Relay bytes are a subset of payload bytes. Radio bytes include payload and modeled control costs.

These experiments exclude public reports, lost acknowledgements, partial frames, real cryptographic operations and background behavior. Use the phone tests for those observations.
