# TrailMesh

TrailMesh is a hiking app for iPhone and Android. Download a map before leaving, plan a hike without signal, and share trail reports with nearby hikers running the app.

![TrailMesh Explore showing the downloaded Rila map and hiking controls in an Android emulator](docs/explore-android.png)

## Try the app

1. Open **Offline maps** and download Rila, Pirin or Vitosha. You can keep all three on the phone. Search and route across downloaded maps. For Pirin to Vitosha, download Rila too. The planner tries up to three connections at shared trail points and keeps the fastest continuous route it finds at your chosen grade. End your hike before switching maps.
2. Return to **Explore** and tap **Plan a hike**, or tap a hut or summit to plan a route. Use **Add stop** to visit places in order. Tap a stop on Android or its options button on iPhone to move or remove it. Bookmark a preview to keep multiple plans in **Saved**. Reopening a plan recalculates it offline, using a fresh GPS fix if you chose **Current location**.
3. Open **Reports** to leave an observation. Open **Nearby** to choose a route or area and start sharing public reports. Reports cover all downloaded maps. For long hikes, Nearby uses a simplified route on your phone and keeps the full path for navigation. If the route is too detailed, choose a 5 km area instead. Keep the app open on iPhone. On Android, you can stop the session from its notification when notifications are allowed.

For optional online sharing, see the [public report gateway setup](gateway/README.md). You need a configured HTTPS server. Reports stay offline by default.

These are development builds. Android APKs and unsigned iPhone IPAs are available from [successful Quality runs](https://github.com/DarianGanev/TrailMesh/actions/workflows/quality.yml). The [install guide](TrailMesh.md#64-build-install-and-test-cycle) covers signing and installing the iPhone build.

The [M1 phone tests](probes/transport/evidence-physical-v1.json) record transfers of test data between an iPhone and an Android phone. The signed-report relay test across three phones, including a restart of the middle phone, is tracked separately in [#4](https://github.com/DarianGanev/TrailMesh/issues/4) and [#54](https://github.com/DarianGanev/TrailMesh/issues/54). Both apps support QR pairing and encrypted private messages. Physical relay testing is still pending.

## Build and test

### Android

Use JDK 17 and the Android SDK.

```powershell
cd apps/android
.\gradlew.bat testDebugUnitTest assembleDebug assembleDebugAndroidTest
# With an API 26+ emulator or device connected
.\gradlew.bat connectedDebugAndroidTest
```

The app APK is at `apps/android/app/build/outputs/apk/debug/app-debug.apk` from the repository root. See the [Android notes](apps/android/README.md) for storage and exchange tests.

### iPhone

Open `apps/ios/Product/TrailMesh.xcodeproj` on a Mac. The product requires iOS 17 or later. Run the package tests with `swift test` from `apps/ios`. See the [routing framework notes](apps/ios/NativeRouting/README.md) for the local Valhalla build.

### Shared checks

Use Python 3.11 or newer in a virtual environment. The CI helper tests use Bash (Git for Windows on Windows). Install Lua 5.4 and a C++20 compiler to run the map and native bridge checks without skips. On Windows, put the compiler's runtime libraries first on PATH.

Run these commands from the repository root.

```sh
python -m pip install -r tools/protocol/requirements.txt -r tools/maps/requirements.txt
python -m unittest discover -s tools/protocol -p 'test_*.py'
python -m unittest discover -s tools/transport -p 'test_*.py'
python -m unittest discover -s tools/maps -p 'test_*.py'
python -m unittest discover -s tools/ci -p 'test_*.py'
```

## Repository guide

- `apps/` contains the iPhone and Android apps.
- `protocol/` contains shared wire formats and test vectors.
- `probes/transport/` contains separate radio test apps and the physical test records.
- [Routing simulator](simulator/README.md) includes reproducible experiments and the [M6 evaluation](simulator/M6.md).
- [Map tools](tools/maps/README.md) explains how to build and verify an offline pack.
- [TrailMesh.md](TrailMesh.md) describes the design. The [milestones](https://github.com/DarianGanev/TrailMesh/milestones) track what remains.

## License

The project's code and documentation are under the [MIT License](LICENSE). Map data, icons, and third-party dependencies have their own licenses.
