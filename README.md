# CHARC

**Chat without internet.**  
CHARC (Charcoal) is an offline Android messenger for campuses and low-signal areas. It lets nearby phones message each other directly using **Bluetooth**, **Wi-Fi Direct**, and **multi-hop mesh relay** — with zero internet, zero servers, and zero accounts.

---

## What It Does

- **Direct Offline Chat** — Message nearby phones over **Bluetooth Classic (RFCOMM)** or **Wi-Fi Direct (TCP)**. No cellular data, Wi-Fi router, or cloud backend needed.
- **Mesh Relay (Store-and-Forward)** — If someone isn't directly in range, messages can hop through intermediate CHARC phones and wait locally until the recipient reconnects.
- **Private & Group Chats** — Start 1-to-1 chats or create offline groups with member management and renaming.
- **Photos & Voice Messages** — Send compressed photos (gallery or camera) and hold-to-record voice notes (`.m4a`) with SHA-256 verification.
- **Reliable Delivery** — Persistent Room database, delivery states (`Pending`, `Sending`, `Sent`, `Delivered`, `Failed`), end-to-end acknowledgments, duplicate suppression, and automatic retry on reconnect.
- **Everyday Messaging UX** — Replies, emoji reactions (over both Bluetooth and Wi-Fi Direct), pinned chats, search, unread badges, notifications with deep links, and dark/light theme.

## How It Works

1. Open **CHARC** on two or more Android phones and complete the quick local profile setup (no phone number or email required).
2. Go to **Nearby** and scan/connect using **Bluetooth** or **Wi-Fi Direct**.
3. Once connected, start chatting — if you have both connected, CHARC prefers **Wi-Fi Direct** for faster transfers and falls back to **Bluetooth** automatically.
4. Keep **Relay Messages** enabled in **Settings** to help pass messages between nearby peers who aren't directly connected.

## Current Limitations

- **Direct link required for media:** Photos and voice messages require a direct Bluetooth or Wi-Fi Direct connection to the recipient (multi-hop relay currently carries text, reactions, and group sync).
- **Real devices required:** Android emulators don't support Bluetooth Classic RFCOMM or Wi-Fi Direct, so live peer-to-peer messaging must be tested on physical Android 8.0+ (API 26+) devices.
- **Background listening:** CHARC runs a lightweight foreground service to stay reachable, though aggressive OEM battery-saving modes can still pause it.

## Tech Stack

- **Language & UI:** Kotlin `2.2.20`, Jetpack Compose, Material 3, Navigation Compose
- **Local Storage:** Room (SQLite, schema v8) with non-destructive migrations
- **Transports:** Bluetooth Classic RFCOMM + Wi-Fi Direct TCP + multi-hop `MeshRelayEngine`
- **Concurrency:** Kotlin Coroutines & `StateFlow` / `SharedFlow`
- **SDK:** `minSdk 26` (Android 8.0) · `targetSdk 36` · `compileSdk 36`

## Project Structure

```text
app/src/main/java/com/campus/charcoal/
├── CharcoalApplication.kt   # App wiring (transports, mesh relay, notifications)
├── MainActivity.kt          # Entry point & notification deep links
├── data/
│   ├── group/               # Offline group models & sync protocol
│   ├── local/               # Room database (v8), DAOs, and entities
│   ├── mesh/                # Multi-hop relay engine, topology, and envelope codec
│   ├── notifications/       # Message notifications & deduplication gate
│   ├── repository/          # Hybrid messaging repository & local preferences
│   ├── storage/             # Image, avatar, and voice-note helpers
│   └── transport/           # Bluetooth RFCOMM, foreground service, and Wi-Fi Direct
├── model/                   # Domain models
└── ui/                      # Compose screens, components, theme, navigation, ViewModels
```

## Build & Test

### Requirements
- Android Studio (JDK 17)
- Android SDK 36
- Two or more physical Android devices (API 26+) for live messaging

### Commands
```bash
git clone https://github.com/gurvindersrepo/charc.git
cd charc

# Build debug APK
gradle assembleDebug

# Run unit tests
gradle testDebugUnitTest
```

## License

No license file is currently included in this repository. Add a `LICENSE` file if you plan to distribute or accept external contributions.
