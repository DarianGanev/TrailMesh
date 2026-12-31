# TrailMesh technical documentation

[Try the apps](README.md) · [Build and install](docs/build.md) · [Changes by version](CHANGELOG.md)

TrailMesh stores maps, routes and reports on the phone. When two hikers meet, their phones can exchange reports and carry them to other hikers. Private messages use a separate exchange between paired contacts and relays.

## How the apps work

| Topic | What it covers |
| --- | --- |
| [Product design](docs/product.md) | Hiking tasks, interface decisions and scope |
| [Architecture](docs/architecture.md) | Components, local storage, diagnostics and source directories |
| [Maps and routes](docs/maps.md) | Downloaded regions, route planning and place information |
| [Public reports](docs/protocol.md) | Encounter flow, signed reports, expiry and trust |
| [Message forwarding](docs/forwarding.md) | How phones choose which reports and messages to carry |
| [Private messages and security](docs/security.md) | Pairing, receipts, privacy and abuse prevention |
| [Optional gateway](docs/gateway.md) | Synchronization design and [pilot setup](gateway/README.md) |

## Tests and results

- [Transport probes](docs/transport.md) includes the device setup and recorded two-phone results. The probes exchanged generated data.
- [Acceptance criteria and three-device test](docs/testing.md) explain how to verify that a report survives a relay restart and reaches a third phone.
- [Evaluation methods](docs/evaluation.md) define delivery, delay and resource use. [Run the simulator](simulator/README.md) to reproduce the comparisons.
- Материали на български — [публични сигнали](simulator/M6.md), [лични съобщения](simulator/M6-private.md) и [полеви тестове](simulator/M6-field.md).

## Design history

The numbered sections retain the original specification’s numbering for cross-references. Some sections describe proposals or acceptance targets. Use the [protocol files](protocol/) for wire formats and the [changelog](CHANGELOG.md) for implementation history.

[Release process and design decisions](docs/delivery.md) · [References](docs/references.md) · [Original combined document](https://github.com/DarianGanev/TrailMesh/blob/ff5eb494af1afc20054f413a411353e07fe27329/TrailMesh.md)
