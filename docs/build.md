# Build, install and test TrailMesh

[Documentation](../TrailMesh.md) · [Phone tests](testing.md)

## Install a development build

Open a [successful Quality run](https://github.com/DarianGanev/TrailMesh/actions/workflows/quality.yml) for the commit you want to test. Download the product artifacts and extract the ZIP files. For comparisons between phones, use builds from the same commit.

| Device | Artifact | Installation |
| --- | --- | --- |
| Android 8 or later | `TrailMeshProduct-android-debug` | Install `app-debug.apk`. The separate `app-debug-androidTest.apk` runs instrumentation tests. |
| iOS 17 or later | `TrailMeshProduct-unsigned-iphoneos` | Verify `TrailMeshProduct-unsigned.ipa` against `SHA256SUMS.txt`. Sign it for your device with AltStore Classic or AltServer. |

The [Windows signing instructions](transport.md#windows-installation-details) also apply to the product IPA. Use the product filename above. Artifacts named `TrailMeshTransportProbe` are separate test apps for generated data.

## Build from source

Clone with the full Git history and tags. Both apps use [the version script](../apps/version.sh) to derive their version and build number. If you have a shallow checkout, run `git fetch --unshallow --tags`.

Run each command block from the repository root.

### Android

Use JDK 17 and Android SDK 36. To include the region installation test, download the Pirin and Vitosha fixtures before running Gradle. Without them, the test skips. In Bash with `jq`, `curl` and `sha256sum`, run the following from the repository root.

```bash
bash tools/maps/test_regions.sh ../trailmesh-regions
```

In PowerShell, set the path before changing directories.

```powershell
if (Test-Path ../trailmesh-regions) { $env:TRAILMESH_TEST_REGIONS = (Resolve-Path ../trailmesh-regions).Path }
cd apps/android
.\gradlew.bat testDebugUnitTest assembleDebug assembleDebugAndroidTest
# With an API 26+ emulator or device connected
.\gradlew.bat connectedDebugAndroidTest
```

The app APK is at `apps/android/app/build/outputs/apk/debug/app-debug.apk` from the repository root. See the [Android notes](../apps/android/README.md) for storage and exchange tests.

### iPhone

Open `apps/ios/Product/TrailMesh.xcodeproj` on a Mac. The product requires iOS 17 or later. Run the package tests with `swift test` from `apps/ios`. See the [routing framework notes](../apps/ios/NativeRouting/README.md) for the local Valhalla build.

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

## Simulator and map checks

Run `python -m pip install numpy==2.3.5` and `python -m unittest discover -s simulator` for the [routing simulator](../simulator/README.md), including the statistics test. The [map guide](../tools/maps/README.md) lists the separate dependencies for rebuilding a region.
