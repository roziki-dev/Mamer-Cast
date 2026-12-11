# Mamer Cast

Low-latency local network (LAN) screen & audio casting from **Android** (and upcoming **iOS**) to **Android TV**.

Built with **Clean Architecture** (`presentation → domain ← data`), **WebRTC over LAN** (hardware H.264 video + internal app audio via `AudioPlaybackCapture` over WebRTC DataChannel), zero cloud dependency, and a cohesive **Flat UI American Palette** theme across phone and TV.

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
- **WebRTC over LAN (Video + Internal Audio):** Hardware H.264 video with `MAINTAIN_FRAMERATE` + Google Congestion Control over local UDP (no internet/STUN/TURN) plus internal app/game audio (`AudioPlaybackCapture`, Android 10+) streamed via WebRTC DataChannel.
- **2-Way Connection:** Automatic LAN discovery via mDNS (`_mamercast._tcp.`) + **Scan TV QR Code**, with double-tap protection and disabled connected TV list state.
- **Quick Settings Tile:** Start casting to your last connected TV or stop an active session directly from the Android status bar.
- **Full Screen & Single App Capture + Auto-Rotation:** Supports entire screen capture (Android 8+) and native single-app isolation (Android 14+), recreating `VirtualDisplay` cleanly on Portrait ↔ Landscape rotation.
- **Cast Settings & Gaming Anti-Kill:** Persistent settings for Resolution (`480p`/`720p`/`1080p`), Frame Rate (`30`/`60 fps`), Bitrate (`1–12 Mbps`), Audio Output Mode (`Off` / `TV Only` / `Phone + TV`), Battery Optimization exemption, and OEM-aware background guidance (Xiaomi/MIUI, Samsung, OPPO/Realme/OnePlus, Vivo).
- **Flat UI American Palette:** Bundled offline Google Fonts (**Plus Jakarta Sans** + **JetBrains Mono**), sticky brand header with full-page landscape scroll, live RTT telemetry, and pulsing scan/live indicators.

### Mamer Cast Hub (Android TV)
- **WebRTC Hardware Decode & Low-Latency Audio:** Decodes hardware H.264 via WebRTC `SurfaceViewRenderer` (`SCALE_ASPECT_FIT`, centered) and plays internal audio via low-latency `AudioTrack`.
- **Background Cast Listener & Boot Auto-Start:** `CastReceiverService` keeps mDNS + signaling active even when closed (auto-opening UI on incoming cast), plus `BootCompletedReceiver` and D-Pad focusable toggles (**Auto-start** & **Background Cast**).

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
