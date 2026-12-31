# TrailMesh

TrailMesh is an offline hiking app for iPhone and Android. Download a mountain map, plan a route and follow it without cell service. If a hiker reports a blocked path, nearby phones can pass the report along as their owners meet on the trail.

[Install or build](docs/build.md) · [Technical documentation](TrailMesh.md) · [Changelog](CHANGELOG.md)

<p>
  <img src="docs/images/map.png" width="31%" alt="Rila trail map with the Plan a hike and Search controls">
  <img src="docs/images/hut.png" width="31%" alt="Malyovitsa Hut photos, elevation and reports near the hut">
  <img src="docs/images/hike.png" width="31%" alt="Active hike with remaining distance, elevation profile and report controls">
</p>

*iPhone simulator captures from [the map interface build](https://github.com/DarianGanev/TrailMesh/actions/runs/52326088698).*

## Try a hike

1. **Download a map.** Open **Offline maps** and choose Rila, Pirin or Vitosha. For a route from Pirin to Vitosha, download Rila too.
2. **Plan the route.** Tap a hut or summit, or choose **Plan a hike**. Add stops in order and check the distance, estimated time and elevation profile. Bookmark the route to keep it in **Saved**.
3. **Start hiking.** Follow the route on the map. The remaining time adjusts to your pace. Open **Reports** to share an observation or check what other hikers have seen.

A saved plan recalculates when you reopen it. If you chose **Current location**, the app uses a fresh GPS fix. The planner tries up to three connections between downloaded regions and keeps the fastest continuous route it finds at your chosen grade.

## Share information

- **Nearby** exchanges signed public reports along your route or within a 5 km area. Keep the app open on iPhone. On Android you can stop sharing from the session notification when notifications are enabled.
- **Private contacts** lets you pair by QR code and exchange encrypted messages. A relay can carry a message without reading its contents.
- **Online reports** are optional. Both apps start offline. To publish or download public reports over the internet, configure the [pilot gateway](gateway/README.md).

## What has been tested

The [two-phone experiment](probes/transport/evidence-physical-v1.json) used generated data on an iPhone and an Android phone. Physical verification of signed report relays and encrypted messages is still pending. See the [three-phone procedure](docs/testing.md#29-three-device-test) and [field checklist](simulator/M6-field.md).

The [simulator](simulator/README.md) compares delivery, delay and traffic under different trail and network conditions. The [evaluation](simulator/M6.md) explains what those results tell us about forwarding.

## Development

[Android](apps/android/) · [iPhone](apps/ios/) · [Protocol and test vectors](protocol/) · [Offline map tools](tools/maps/README.md) · [Build and test commands](docs/build.md#build-from-source)

## License

The project's code and documentation are under the [MIT License](LICENSE). Map data, icons, and third-party dependencies have their own licenses.
