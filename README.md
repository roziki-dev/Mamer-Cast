# MamerCast

Low-latency local network screen casting from **Android** and **iOS** to **Android TV**.

## Overview

MamerCast streams hardware-encoded H.264/HEVC video directly over local Wi-Fi (LAN) using a lightweight binary protocol over TCP (`TCP_NODELAY`), targeting sub-80 ms latency with zero cloud dependency.

## Repository Structure

```text
mamercast/
├── docs/
│   ├── protocol.md          # Wire protocol specification (v1, audio-ready)
│   └── architecture.md      # System architecture, platform notes, roadmap
├── android/                 # (Phase 1) Gradle multi-module project
│   ├── core-protocol/       # Shared Kotlin protocol encoder/decoder & mDNS constants
│   ├── tv-receiver/         # Android TV receiver app (MediaCodec -> SurfaceView)
│   └── mobile-sender/       # Android sender app (MediaProjection -> MediaCodec)
└── ios/                     # (Phase 2) Xcode project
    └── MamerCast/           # Main App + ReplayKit Broadcast Upload Extension
```

## Roadmap

- **Phase 1 — Android Core (Video Only):** `core-protocol`, `tv-receiver`, and `mobile-sender` with mDNS discovery, full-screen & single-app capture (Android 14+), and auto-rotation.
- **Phase 2 — iOS Sender:** Swift Main App (Bonjour discovery) + ReplayKit Broadcast Upload Extension (`VideoToolbox`, AVCC → Annex-B).
- **Phase 3 — Audio & Polish:** Enable `AUDIO_CONFIG` / `AUDIO_FRAME` with PTS-based A/V sync, adaptive bitrate, and auto-reconnect.
