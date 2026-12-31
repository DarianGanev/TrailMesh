# References and evidence

[TrailMesh documentation](../TrailMesh.md)

These sources informed the design. The [physical record](../probes/transport/evidence-physical-v1.json) covers the original probe runs.

## 31. References and evidence boundaries

These are primary documentation or research sources checked during preparation. Links support platform facts and prior algorithms; the proposed TrailMesh design, numerical budgets, and scheduling formula are this document's engineering proposals. Recheck evolving APIs before implementation.

| Source | Why it matters |
|---|---|
| [Xcode host requirements](https://developer.apple.com/support/xcode/) | Apple build toolchain compatibility. |
| [Apple TestFlight](https://developer.apple.com/testflight/) | Installing remotely produced builds for local phone tests. |
| [TestFlight internal testers](https://developer.apple.com/help/app-store-connect/test-a-beta-version/add-internal-testers) | Internal testing account/group setup. |
| [Google Nearby Connections overview](https://developers.google.com/nearby/connections/overview) | Offline nearby communication and SDK scope. |
| [Nearby Swift setup](https://developers.google.com/nearby/connections/swift/get-started) | iOS integration starting point; validate selected version. |
| [Nearby Swift connection management](https://developers.google.com/nearby/connections/swift/manage-connections) | Acceptance and authentication flow. |
| [Nearby radio-management changes](https://developer.android.com/blog/posts/upcoming-changes-to-the-nearby-connections-api) | Announced late-2026 behavior change. |
| [Apple Core Bluetooth](https://developer.apple.com/documentation/corebluetooth/) | Current framework and Live Activity guidance. |
| [Apple background processing guide](https://developer.apple.com/library/archive/documentation/NetworkingInternetWeb/Conceptual/CoreBluetooth_concepts/CoreBluetoothBackgroundProcessingForIOSApps/PerformingTasksWhileYourAppIsInTheBackground.html) | Background scanning/advertising differences; older guide, check against current SDK. |
| [Apple engineer response on screen-off scanning](https://developer.apple.com/forums/thread/815189) | Crucial qualification to broad Live Activity interpretations; not a universal device measurement. |
| [Apple Wi-Fi Aware](https://developer.apple.com/documentation/WiFiAware) | Supported direct-connect framework and pairing/capability considerations. |
| [Android Wi-Fi Aware](https://developer.android.com/develop/connectivity/wifi/wifi-aware) | Android-side capability and availability checks. |
| [Apple Multipeer Connectivity](https://developer.apple.com/documentation/MultipeerConnectivity) | Apple-specific scope and current API status. |
| [Android BLE background guidance](https://developer.android.com/develop/connectivity/bluetooth/ble/background) | Process and background connection constraints. |
| [Android foreground services](https://developer.android.com/develop/background-work/services/fgs) | User-visible long-running work requirements. |
| [RFC 9171, Bundle Protocol Version 7](https://www.rfc-editor.org/rfc/rfc9171) | DTN conceptual reference; TrailMesh does not claim conformance. |
| [RFC 8785, JSON Canonicalization Scheme](https://www.rfc-editor.org/rfc/rfc8785) | Deterministic bytes for signatures and IDs. |
| [RFC 6693, PRoPHET](https://www.rfc-editor.org/rfc/rfc6693) | Encounter-based routing reference. |
| [Efficient Routing in Intermittently Connected Mobile Networks: The Multiple-Copy Case](https://ee.usc.edu/netpd/assets/001/51985.pdf) | Spray-and-Wait family from its authors. |
| [libsodium sealed boxes](https://libsodium.gitbook.io/doc/public-key_cryptography/sealed_boxes) | Recipient encryption and lack of sender authentication by itself. |
| [MapLibre Native iOS](https://maplibre.org/maplibre-native/ios/latest/documentation/maplibre/) | Renderer and offline-region capabilities. |
| [MapLibre Native Android OfflineManager](https://maplibre.org/maplibre-native/android/api/-map-libre%20-native%20-android/org.maplibre.android.offline/-offline-manager/index.html) | Android offline-region API. |
| [OSM tile usage policy](https://operations.osmfoundation.org/policies/tiles/) | Restrictions on the standard raster tile service. |

**Final design boundary:** the intended result is a credible cross-platform offline prototype and a rigorous routing study. Any background capability must be described at the granularity actually tested. The project remains worthwhile even when iOS requires users to open the app for reliable encounters.
