# MamerCast Architecture

## High-Level Data Flow

```text
[Android / iOS Sender]                              [Android TV Receiver]
  ├── mDNS / Bonjour Discover  <------------------>  NsdManager (_mamercast._tcp)
  ├── Screen Capture                                 TCP Server (TCP_NODELAY)
  │    ├── Android: MediaProjection                    │
  │    └── iOS: ReplayKit Broadcast Extension          ▼
  ├── Hardware Encoder                              Packet Parser (16-byte header)
  │    ├── Android: MediaCodec (H.264 Annex-B)         ├── 0x02/0x03 → MediaCodec Decoder → SurfaceView
  │    └── iOS: VideoToolbox (AVCC → Annex-B)          ├── 0x04/0x05 → AudioTrack (Phase 3)
  └── TCP Client (TCP_NODELAY) ------------------->    └── 0x06      → Control / Rotation / Heartbeat
```

## Capture Modes: Full Screen vs Single App

| Platform | Full Screen | Single App | Notes |
| :--- | :--- | :--- | :--- |
| **Android 14+ (API 34+)** | Supported | Supported (native) | `MediaProjection` system dialog natively lets the user pick *"A single app"* or *"Entire screen"*. |
| **Android 10–13** | Supported | In-app only | OS `MediaProjection` captures entire screen only. |
| **iOS** | Supported | In-app only | Apple `ReplayKit` Broadcast Extension captures entire screen (50 MB RAM limit). Third-party single-app isolation is not exposed by iOS. |

## Recommended Encoder Defaults (Phase 1)

- **Codec:** H.264 (`video/avc`), Baseline/Main profile (no B-frames)
- **Resolution:** Scaled to max `1080p` (maintaining source aspect ratio, dimensions aligned to multiples of 16)
- **Frame Rate:** `60 fps` target (adaptive down to `30 fps` if needed)
- **Bitrate:** `6–8 Mbps` (LAN 5GHz default; configurable)
- **I-Frame Interval:** `2 seconds` + on-demand IDR on `REQUEST_KEYFRAME`

## Phased Delivery

1. **Phase 1 (Android MVP — Video Only):**
   - `android/core-protocol`: Shared binary packet reader/writer, models, mDNS constants.
   - `android/tv-receiver`: Standby UI (device name, IP/port), TCP server, `MediaCodec` surface decoder, auto aspect-ratio & rotation.
   - `android/mobile-sender`: TV discovery list, `MediaProjection` foreground service, hardware H.264 encoder, TCP sender with drop-frame backpressure.
2. **Phase 2 (iOS Sender):**
   - Swift Main App (Bonjour discovery, App Groups config, `RPSystemBroadcastPickerView`).
   - Broadcast Upload Extension (`VideoToolbox` + AVCC→Annex-B + `NWConnection`, kept under 30 MB RAM).
3. **Phase 3 (Audio & Reliability):**
   - Android `AudioPlaybackCapture` & iOS `ReplayKit` audio buffers → AAC/Opus → `AUDIO_CONFIG` / `AUDIO_FRAME` with PTS sync.
   - Adaptive bitrate based on `PING`/`PONG` RTT and send queue pressure.
