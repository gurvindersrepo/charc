# Charcoal

**Offline campus messenger** for Android — direct 1-to-1 messaging over Bluetooth Classic (RFCOMM) with zero internet, zero servers, and full local persistence.

## Features

- **Offline Bluetooth Classic RFCOMM Transport**
  - Direct peer-to-peer messaging with no Wi-Fi, cellular data, or backend server required.
  - Custom length-prefixed binary framing (`[1 byte frameType][4 bytes payloadLength][payload bytes]`).
  - `CHARC` hello/ack handshake to verify peers on connection.
  - Foreground connection service (`CharcoalConnectionService`) for reliable background listening and auto-reconnect.
- **Nearby Discovery**
  - Dedicated Nearby screen for scanning, discovering, and connecting to bonded or nearby Bluetooth devices.
  - Live connection status tracking (`Disconnected`, `Searching`, `Available`, `Connecting`, `Connected`, `Error`).
- **Reliable Messaging & Durable Outbox**
  - 5-state delivery tracking: `PENDING`, `SENDING`, `SENT`, `DELIVERED`, and `FAILED` (plus legacy `READ` for sample chats).
  - Explicit receiver ACK packets confirmed only after Room persistence succeeds.
  - Durable SQLite outbox (`outbox_events`) with retry handling for offline/interrupted messages and reactions.
- **Rich Media & Interactions**
  - Chunked binary image transfer (16 KB chunks) with SHA-256 integrity verification and live progress tracking.
  - In-app camera capture and gallery sharing via `FileProvider`.
  - Message replies with quoted previews.
  - Live emoji reactions with ACKed synchronization.
  - Cached profile picture sync using SHA-256 metadata checks to transfer only when changed.
- **Local Persistence & Conversation Management**
  - Room (SQLite) database (`charcoal_campus.db`, schema v5) with explicit non-destructive migrations (`1 -> 5`).
  - Monotonic message ordering, conversation search, Pin/Unpin chats, and local Delete Chat.
  - Local user profile setup and settings persistence.
- **Modern Android UI**
  - Built with Jetpack Compose, Material 3, Navigation Compose, and adaptive edge-to-edge theming.
  - Onboarding, Splash, Profile setup/view/edit, Conversations, Chat, Nearby, New Conversation, Search, Connection Status, and Settings screens.

## Tech Stack

| Layer | Technology |
| --- | --- |
| Language | Kotlin `2.2.20` (JVM 17) |
| UI | Jetpack Compose (`2025.05.01` BOM), Material 3, Navigation Compose `2.9.0` |
| Persistence | Room `2.7.2` with KSP `2.2.20-2.0.4` |
| Async | Kotlin Coroutines `1.10.2`, StateFlow / SharedFlow |
| Transport | Android Bluetooth Classic RFCOMM |
| Testing | JUnit `4.13.2`, `kotlinx-coroutines-test` |
| Build | Android Gradle Plugin `9.2.0`, `compileSdk 36`, `targetSdk 36`, `minSdk 26` |

## Project Structure

```text
app/src/main/java/com/campus/charcoal/
├── CharcoalApplication.kt
├── MainActivity.kt
├── data/
│   ├── demo/          # Sample data provider
│   ├── local/         # Room database, DAOs, and entities
│   ├── repository/    # Hybrid, Demo, NetworkStatus, and Preferences repositories
│   ├── storage/       # Local image storage and SHA-256 helpers
│   └── transport/     # Bluetooth RFCOMM transport, permissions, and foreground service
├── model/             # Domain models (Contact, Conversation, Message, Status, Profile, etc.)
└── ui/
    ├── components/    # Reusable Compose UI components
    ├── navigation/    # NavHost and route definitions
    ├── screens/       # App screens
    ├── theme/         # Colors, typography, spacing, and Material 3 theme
    └── viewmodel/     # Screen-level ViewModels
```

## Permissions

Charcoal requests only the device permissions needed for offline messaging and optional photo sharing:

- **Bluetooth (Android 12+ / API 31+):** `BLUETOOTH_SCAN` (`neverForLocation`), `BLUETOOTH_CONNECT`, `BLUETOOTH_ADVERTISE`
- **Bluetooth (Android 8–11 / API 26–30):** `BLUETOOTH`, `BLUETOOTH_ADMIN`, `ACCESS_FINE_LOCATION`, `ACCESS_COARSE_LOCATION`
- **Foreground Service & Notifications:** `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_CONNECTED_DEVICE`, `POST_NOTIFICATIONS`
- **Camera:** `CAMERA` (for optional in-app photo messages and profile avatars)

## Getting Started

### Prerequisites

- **Android Studio** (supporting AGP `9.2.0` / JDK `17`)
- **Android SDK 36** installed
- Two physical Android devices (Android 8.0 / API 26+) with Bluetooth enabled to test live peer-to-peer messaging (emulators do not support Bluetooth Classic RFCOMM)

### Build & Run

1. Clone the repository:
   ```bash
   git clone https://github.com/gurvindersrepo/charc.git
   cd charc
   ```
2. Open the project in Android Studio and let Gradle sync.
3. Run the app on your connected device(s).

From a terminal with Gradle installed:

```bash
gradle assembleDebug
gradle testDebugUnitTest
```

### Unit Tests

Unit tests live in `app/src/test/java/com/campus/charcoal/`:
- `NearbyDiscoveryUnitTest.kt`
- `ReliabilityUnitTest.kt`

## License

This project currently has no license file. Add a `LICENSE` file if you intend to distribute or accept contributions.
