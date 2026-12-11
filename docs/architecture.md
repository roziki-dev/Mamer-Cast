# Mamer Cast Architecture

## High-Level Data Flow

```text
[Mamer Cast — Android / iOS Sender]                    [Mamer Cast Hub — Android TV Receiver]
  ├── Discovery: mDNS (_mamercast._tcp.) / QR Scan  ↔  NsdServiceAdvertiser + QR Standby Screen
  ├── Capture:                                         CastReceiverService (Foreground + Boot Auto-Start)
  │    ├── Android: MediaProjection + DisplayListener    │
  │    └── iOS (Phase 2): ReplayKit Extension            ▼
  ├── Hardware Encoder                                 TcpCastServer (PacketChannel, TCP_NODELAY)
  │    ├── Android: MediaCodec (H.264 Annex-B)           ├── 0x02/0x03 → MediaCodecVideoDecoder → SurfaceView
  │    └── iOS (Phase 2): VideoToolbox (AVCC→Annex-B)    ├── 0x04/0x05 → AudioOutputSink (Phase 3)
  └── TcpCastTransport (PacketChannel, TCP_NODELAY) ──▶  └── 0x06      → Control (PING/PONG, REQUEST_KEYFRAME, STOP)
```

---

## Clean Architecture Layering

Both Android apps (`mobile-sender` and `tv-receiver`) follow strict unidirectional dependencies (`presentation → domain ← data`):

### `android/core-protocol` (Shared Reusable Core)
- `ProtocolConstants`, `ProtocolModels` (`HELLO`, `VIDEO_CONFIG`, `VIDEO_FRAME`, `AUDIO_CONFIG`, `AUDIO_FRAME`, `CONTROL`)
- `PacketCodec` (16-byte Big-Endian framing) & `PacketChannel` (reusable `TCP_NODELAY` socket channel)
- `CastQrPayload` (`mamercast://connect?...` encoder/parser) & `StreamQuality` (resolution alignment helpers)

### `android/mobile-sender` (**Mamer Cast**)
- `domain/`: `CastState`, `DiscoveredTv`, `CastSettings`, `ResolutionPreset`, ports (`TvDiscoverySource`, `CastTransport`, `VideoFrameEncoder`, `SettingsRepository`), `CastSessionController`
- `data/`: `NsdTvDiscovery`, `TcpCastTransport`, `MediaProjectionVideoEncoder`, `SharedPrefsSettingsRepository`
- `service/`: `ScreenCastService` (`mediaProjection` foreground service), `CastQuickSettingsTileService` (status bar Quick Settings tile)
- `presentation/`: `MainActivity`, `SettingsActivity`, `TvListAdapter`

### `android/tv-receiver` (**Mamer Cast Hub**)
- `domain/`: `ReceiverState`, `TvSettings`, ports (`VideoSurfaceDecoder`, `AudioOutputSink`, `ServiceAdvertiser`, `CastServerSource`, `TvSettingsRepository`), `ReceiverSessionCoordinator`
- `data/`: `MediaCodecVideoDecoder`, `TcpCastServer`, `NsdServiceAdvertiser`, `LocalNetworkProvider`, `QrCodeBitmapGenerator`, `SharedPrefsTvSettingsRepository`
- `service/`: `CastReceiverService` (`mediaPlayback` foreground background listener), `BootCompletedReceiver`
- `presentation/`: `MainActivity` (thin UI observing `CastReceiverService.state` + D-Pad toggle controls)

---

## Capture Modes & Rotation Handling

| Platform | Full Screen | Single App | Rotation Handling |
| :--- | :--- | :--- | :--- |
| **Android 14+ (API 34+)** | Supported | Supported (native) | `onCapturedContentResize` + `DisplayManager.DisplayListener` |
| **Android 8–13 (API 26–33)** | Supported | In-app only | `DisplayManager.DisplayListener` triggers live encoder + `VirtualDisplay` reconfigure & sends new `VIDEO_CONFIG` |
| **iOS (Phase 2)** | Supported | In-app only | ReplayKit `RPVideoSampleOrientationKey` + `VideoToolbox` reconfigure (50 MB extension RAM budget) |

---

## Encoder Defaults (Configurable in Cast Settings)

- **Codec:** H.264 (`video/avc`), `KEY_MAX_B_FRAMES = 0`, `KEY_PRIORITY = 0`, `KEY_LATENCY = 1`
- **Resolution:** `720p` default (configurable `480p` / `720p` / `1080p`, aligned to multiples of 16)
- **Frame Rate:** `60 fps` default (configurable `30` / `60 fps`)
- **Bitrate:** `4 Mbps` default (configurable `1–12 Mbps`)
- **Keyframe Interval:** `2s` default (configurable `1s` / `2s` / `4s`) + on-demand IDR on `REQUEST_KEYFRAME`
- **Backpressure:** Bounded send queue (`3` frames); when Low-Latency Frame Drop is enabled, stale non-keyframes are dropped and a fresh IDR keyframe is requested.

See [coding-standards.md](coding-standards.md) for engineering rules and [protocol.md](protocol.md) for the wire contract.
