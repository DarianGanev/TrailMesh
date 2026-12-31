<p align="center">
  <img src="apps/ios/Product/Assets.xcassets/AppIcon.appiconset/AppIcon.png" width="82" alt="">
</p>

<h1 align="center">TrailMesh</h1>

<p align="center">
  <strong>Offline hiking maps and trail reports that travel from phone to phone.</strong><br>
  iPhone · Android · Rila, Pirin and Vitosha
</p>

<p align="center">
  <a href="#get-a-development-build">Install</a> ·
  <a href="#run-the-simulator">Simulator</a> ·
  <a href="TrailMesh.md">Documentation</a> ·
  <a href="CHANGELOG.md">Changelog</a>
</p>

<p align="center"><strong>English</strong> | <a href="README.bg.md">Български</a></p>

https://github.com/user-attachments/assets/b7675567-c82b-4bc7-83c2-38a4193836d0

<details>
<summary>App screenshots and demo credits</summary>

<p align="center">
  <img src="docs/images/map.png" width="31%" alt="Offline map of the trail between Malyovitsa Hut and Malyovitsa Peak">
  <img src="docs/images/hut.png" width="31%" alt="Malyovitsa Hut with photos, elevation and a link to nearby reports">
  <img src="docs/images/hike.png" width="31%" alt="Active hike showing distance remaining, elevation and a shortcut to report trail conditions">
</p>

<p align="center"><sub>Rila on the <a href="https://github.com/DarianGanev/TrailMesh/actions/runs/52326088698">iPhone simulator</a> · Map data © <a href="https://www.openstreetmap.org/copyright">OpenStreetMap contributors</a></sub></p>

[Download the video](docs/media/trailmesh.mp4?raw=true) (16 seconds, 9 MB)

The demo uses the sample hike to Malyovitsa Peak. The loose rocks warning is an example. The animation shows how a passing hiker could carry it from the lake to the hut. Sound effects by [Kenney](https://kenney.nl/assets/interface-sounds) (CC0).

</details>

## How a report travels without signal

Imagine you spot loose rocks on the path above the lake. You mark it on the map. A hiker heading downhill picks up your report through **Nearby**. At the hut, their phone can pass it to someone about to start the climb. You and that third hiker never have to meet.

Each phone stores a copy between encounters. A report can travel only if participating phones meet before it expires. A signature lets the receiving phone check that the report hasn't changed. The observation itself comes from a hiker.

## Try it on the trail

1. **Before you leave**, download a region under **Offline maps**. The map and walking routes work without cell service. You can also save an hourly forecast while connected.
2. **Plan a hike** by tapping a hut or summit. Add stops, check the elevation profile and save the route. During the hike, the remaining time adjusts to your pace.
3. **Open Reports** to see observations or add your own. In **Nearby**, choose your route or a 5 km area and turn on sharing. Keep TrailMesh open on iPhone.

For a private conversation, pair with a friend by QR code. Other phones can relay [encrypted messages](protocol/private-letter-v1.md) without reading them. The optional [online gateway](gateway/README.md) handles public reports only.

### Get a development build

Choose a [successful Quality run](https://github.com/DarianGanev/TrailMesh/actions/workflows/quality.yml) and download the product artifact for your phone.

| Platform | Artifact | Install |
| --- | --- | --- |
| Android 8+ | `TrailMeshProduct-android-debug` | Open `app-debug.apk` on the phone. |
| iOS 17+ | `TrailMeshProduct-unsigned-iphoneos` | [Sign and install the IPA](docs/build.md#install-a-development-build) with AltStore Classic or AltServer. |

**Field testing is in progress.** The [two-phone tests](probes/transport/evidence-physical-v1.json) used generated data. The [three-phone report relay](docs/testing.md#29-three-device-test) and encrypted message delivery still need physical verification.

## Run the simulator

What happens if two hikers pass each other before their phones finish exchanging reports? Run the same four trail scenarios with connection failures and interrupted transfers. From the root of this checkout, run the command below with Git and Python 3.11 or newer. The baseline uses only the standard library.

```sh
python -m simulator.run --scenario all --workload reports --failures
```

Open `simulator/results/metrics.csv` to compare deliveries and radio traffic. Each scenario also saves a trace of who met whom and when.

One finding from the [full evaluation](simulator/M6.md) illustrates the trade-off. In a simulated crowded hut under heavy traffic, reserving space for one warning and moving it up the queue improved delivery within 15 minutes by **3.08 percentage points** for warnings. Delivery of ordinary reports fell by **7.07 points**.

[Reproduce the experiments](simulator/README.md) · [Public report results](simulator/M6.md) · [Private message results](simulator/M6-private.md) · [Field procedure](simulator/M6-field.md)

## Build and contribute

Start with the [build and test guide](docs/build.md#build-from-source). Both apps use Git tags for versioning, so keep the full history when cloning.

| Area | Source and documentation |
| --- | --- |
| Mobile apps | [Android · Kotlin](apps/android/) · [iPhone · SwiftUI](apps/ios/) |
| Maps and routing | [Build a region](tools/maps/README.md) · [Valhalla on iPhone](apps/ios/NativeRouting/README.md) · [Place guides](tools/maps/guides.md) |
| Phone-to-phone exchange | [Protocol and test vectors](protocol/) · [Transport probes](probes/transport/) · [Security](docs/security.md) |

[Report a bug](https://github.com/DarianGanev/TrailMesh/issues/new) with your phone model, OS version, app build and steps to reproduce it. Keep private messages, contact codes and personal routes out of public issues.

## License

TrailMesh code and documentation use the [MIT License](LICENSE). See the [map credits](tools/maps/README.md) and [place and photo sources](docs/place-detail-sources.md) for third-party data.
