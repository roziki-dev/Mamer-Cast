# Mamer Cast

Low-latency local network (LAN) screen casting from **Android** (and upcoming **iOS**) to **Android TV**.

Built with **Clean Architecture** (`presentation → domain ← data`), hardware-accelerated `MediaCodec` H.264 streaming, zero cloud dependency, and a cohesive **Spatial Dark** UI across phone and TV.

---

## Apps & Modules

| Module | App Name | Package ID | Role |
| :--- | :--- | :--- | :--- |
| `android/core-protocol` | — | `com.mamercast.protocol` | Shared JVM library: 16-byte binary framing, `PacketChannel` (`TCP_NODELAY`), JSON models, `CastQrPayload` URI codec, `StreamQuality`, unit tests |
| `android/mobile-sender` | **Mamer Cast** | `com.mamercast.sender` | Android sender app (`MediaProjection` + `MediaCodec` H.264 encoder, mDNS discovery, QR scanner, Settings screen, Quick Settings Tile) |
| `android/tv-receiver` | **Mamer Cast Hub** | `com.mamercast.tv` | Android TV receiver app (`CastReceiverService` background listener, boot auto-start, QR standby screen, `MediaCodec` → `SurfaceView` decoder) |
| `ios/MamerCast` *(Phase 2)* | **Mamer Cast** | — | Planned Swift Main App + ReplayKit Broadcast Upload Extension (`VideoToolbox` AVCC → Annex-B) |

---

## Key Features (Phase 1 — Implemented & Device-Verified)

### Mamer Cast (Android Phone)
- **2-Way Connection:** Automatic LAN discovery via mDNS (`_mamercast._tcp.`) + **Scan TV QR Code**.
- **Quick Settings Tile:** Start casting to your last connected TV or stop an active session directly from the Android status bar.
- **Full Screen & Single App Capture:** Supports entire screen capture on Android 8+ and native single-app isolation on Android 14+.
- **Auto-Rotation (Portrait ↔ Landscape):** Automatically reconfigures encoder & `VirtualDisplay` on orientation change (`DisplayManager.DisplayListener` + Android 14 `onCapturedContentResize`) for full-screen landscape playback on TV.
- **Cast Settings Screen:** Persistent configuration for Resolution (`480p` / `720p` / `1080p`), Frame Rate (`30` / `60 fps`), Bitrate (`1–12 Mbps`), Keyframe Interval (`1s` / `2s` / `4s`), Low-Latency Frame Drop, and Device Display Name.
- **Spatial Dark UI:** Bundled offline Google Fonts (**Plus Jakarta Sans** + **JetBrains Mono**), live RTT telemetry, pulsing scan/live indicators, error feedback, and disabled connected TV list items.

### Mamer Cast Hub (Android TV)
- **Zero-Copy Hardware Decode:** Decodes H.264 Annex-B via `MediaCodec` (`KEY_LOW_LATENCY`, realtime priority) directly onto `SurfaceView` with automatic aspect-ratio scaling.
- **Background Cast Listener:** `CastReceiverService` keeps TCP + mDNS active even when the UI is closed, automatically bringing **Mamer Cast Hub** to the foreground and requesting an immediate IDR keyframe when a phone connects.
- **Auto-Start on Boot:** `BootCompletedReceiver` starts the listener automatically after TV reboot.
- **Remote-Friendly Standby Screen:** Displays QR Code + IP:Port, live FPS/resolution HUD during casting, and D-Pad focusable toggles for **Auto-start** and **Background Cast**.

---

## Repository Structure

```text
mamercast/
├── README.md
├── docs/
│   ├── protocol.md          # Wire protocol v1 + mDNS + QR URI specification (audio-ready)
│   ├── architecture.md      # System architecture, Clean Architecture layering, encoder defaults
│   └── coding-standards.md  # Clean Architecture, reusability, resource safety, testing standards
├── android/
│   ├── core-protocol/       # Shared Kotlin protocol & TCP PacketChannel + unit tests
│   ├── mobile-sender/       # Mamer Cast (Android Phone)
│   └── tv-receiver/         # Mamer Cast Hub (Android TV)
└── ios/                     # (Phase 2) Swift Main App + ReplayKit Broadcast Extension
```

---

## Build, Test & Install

Requires **JDK 17+** (tested with JDK 21) and **Android SDK 35** (`minSdk = 26`).

```bash
cd android

# Run shared protocol unit tests
./gradlew :core-protocol:test

# Build debug APKs
./gradlew :mobile-sender:assembleDebug :tv-receiver:assembleDebug
```

Generated APKs:
- Mobile: `android/mobile-sender/build/outputs/apk/debug/MamerCast-Mobile-v0.1.0-debug.apk`
- TV: `android/tv-receiver/build/outputs/apk/debug/MamerCast-TV-v0.1.0-debug.apk`

Install via ADB:
```bash
adb -s <TV_SERIAL> install -r android/tv-receiver/build/outputs/apk/debug/MamerCast-TV-v0.1.0-debug.apk
adb -s <PHONE_SERIAL> install -r android/mobile-sender/build/outputs/apk/debug/MamerCast-Mobile-v0.1.0-debug.apk
```

### Automated APK Releases (GitHub Actions)

Pushing a version tag (`v*`) automatically runs unit tests, builds both APKs with that version name, and attaches them to a GitHub Release:

```bash
git tag v0.1.0
git push origin v0.1.0
```

---

## Roadmap

- [x] **Phase 1 — Android Core (Video Only):** `core-protocol`, **Mamer Cast** (Phone), **Mamer Cast Hub** (TV), Clean Architecture, mDNS + QR pairing, Settings, Quick Settings Tile, background TV listener & boot auto-start, auto-rotation, Spatial Dark UI.
- [ ] **Phase 2 — iOS Sender:** Swift Main App (Bonjour + QR scanner) + ReplayKit Broadcast Upload Extension (`VideoToolbox` AVCC → Annex-B, < 50 MB RAM budget).
- [ ] **Phase 3 — Audio & Polish:** Enable reserved `AUDIO_CONFIG` / `AUDIO_FRAME` packets (`AudioPlaybackCapture` / `ReplayKit` → AAC → `AudioTrack` + PTS sync) and adaptive bitrate.
