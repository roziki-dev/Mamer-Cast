# Mamer Cast Architecture (v0.2.0 — WebRTC over LAN)

## High-Level Data Flow

```text
[Mamer Cast — Android / iOS Sender]                    [Mamer Cast Hub — Android TV Receiver]
  ├── Discovery: mDNS (_mamercast._tcp.) / QR Scan  ↔  NsdServiceAdvertiser + QR Standby Screen
  ├── Local Signaling (TCP PacketChannel)           ↔  TcpCastServer (HELLO, OFFER/ANSWER/ICE, PING)
  ├── Capture:                                         CastReceiverService (Foreground + Boot Auto-Start)
  │    ├── Video: ProjectionVideoCapturer                │
  │    │    (MediaProjection + DisplayListener)          ▼
  │    └── Audio: InternalAudioCapturer                WebRtcReceiverEngine (UDP, iceServers=[])
  │         (AudioPlaybackCapture, Android 10+)          ├── Video Track (H.264) → SurfaceViewRenderer
  └── WebRtcSenderEngine (UDP, H.264 + DataChannel) ─▶   └── Audio DataChannel   → TvAudioPlayer (AudioTrack)
```

---

## Clean Architecture Layering

Both Android apps (`mobile-sender` and `tv-receiver`) follow strict unidirectional dependencies (`presentation → domain ← data`):

### `android/core-protocol` (Shared Reusable Core)
- `ProtocolConstants`, `ProtocolModels` (`HELLO`, `CONTROL` including `WEBRTC_OFFER`, `WEBRTC_ANSWER`, `WEBRTC_ICE`, `PING`/`PONG`, `STOP`, plus legacy `VIDEO_*` / `AUDIO_*` framing)
- `PacketCodec` (16-byte Big-Endian framing) & `PacketChannel` (reusable `TCP_NODELAY` socket channel)
- `CastQrPayload` (`mamercast://connect?...` encoder/parser) & `StreamQuality`

### `android/mobile-sender` (**Mamer Cast**)
- `domain/`: `CastState`, `DiscoveredTv`, `CastSettings`, `ResolutionPreset`, `VideoCodecOption`, `AudioOutputMode`, ports (`TvDiscoverySource`, `CastTransport`, `VideoFrameEncoder`, `SettingsRepository`), `CastSessionController`
- `data/`:
  - `webrtc/`: `WebRtcSenderEngine` (hardware H.264 preference, `MAINTAIN_FRAMERATE`, GCC), `ProjectionVideoCapturer` (single `MediaProjection` token + clean `VirtualDisplay` recreate on rotation)
  - `audio/`: `InternalAudioCapturer` (`AudioPlaybackCapture` 48kHz mono PCM16, 10ms UDP chunks), `PhoneAudioMuteController`
  - `discovery/`: `NsdTvDiscovery`
  - `settings/`: `SharedPrefsSettingsRepository`, `OemBatteryHelper` (Xiaomi/Samsung/OPPO/Realme/OnePlus/Vivo guidance)
- `service/`: `ScreenCastService` (`mediaProjection` foreground service, `stopWithTask="false"`, `PARTIAL_WAKE_LOCK`, `WIFI_MODE_FULL_LOW_LATENCY`), `CastQuickSettingsTileService`
- `presentation/`: `MainActivity` (sticky header + `NestedScrollView`, double-tap guard), `SettingsActivity`, `TvListAdapter`

### `android/tv-receiver` (**Mamer Cast Hub**)
- `domain/`: `ReceiverState`, `TvSettings`, ports (`VideoSurfaceDecoder`, `AudioOutputSink`, `ServiceAdvertiser`, `CastServerSource`, `TvSettingsRepository`)
- `data/`:
  - `webrtc/`: `WebRtcReceiverEngine` (hardware decoder + `SurfaceViewRenderer` centered `SCALE_ASPECT_FIT`)
  - `audio/`: `TvAudioPlayer` (`AudioTrack`, `PERFORMANCE_MODE_LOW_LATENCY`)
  - `network/`: `TcpCastServer`, `NsdServiceAdvertiser`, `LocalNetworkProvider`
  - `qr/`: `QrCodeBitmapGenerator`
  - `settings/`: `SharedPrefsTvSettingsRepository`
- `service/`: `CastReceiverService` (`mediaPlayback` background listener + auto-open UI on incoming cast), `BootCompletedReceiver`
- `presentation/`: `MainActivity` (observes `CastReceiverService.state` + D-Pad toggle controls)

---

## Capture Modes & Rotation Handling

| Platform | Full Screen | Single App | Rotation Handling |
| :--- | :--- | :--- | :--- |
| **Android 14+ (API 34+)** | Supported | Supported (native) | `onCapturedContentResize` + `DisplayManager.DisplayListener` recreates `VirtualDisplay` cleanly |
| **Android 8–13 (API 26–33)** | Supported | In-app only | `DisplayManager.DisplayListener` recreates `VirtualDisplay` on Portrait ↔ Landscape |
| **iOS (Phase 2)** | Supported | In-app only | ReplayKit Broadcast Extension (`VideoToolbox` + WebRTC, < 50 MB RAM budget) |

---

## Media & Transport Defaults

- **Transport:** WebRTC over LAN (`iceServers = emptyList()`, `UNIFIED_PLAN`, `MAXBUNDLE`, `rtcpMuxPolicy = REQUIRE`)
- **Video Codec:** Hardware H.264 prioritized in SDP Offer (`MAINTAIN_FRAMERATE` + WebRTC GCC)
- **Internal Audio:** Android 10+ `AudioPlaybackCapture` (`USAGE_MEDIA`, `USAGE_GAME`, `USAGE_UNKNOWN`) → 48kHz mono PCM16 (960 bytes / 10ms) over unreliable unordered WebRTC `DataChannel` (`mamercast-audio`) → TV `AudioTrack`
- **Resolution & Bitrate:** `720p` @ `60 fps` / `4 Mbps` default (configurable `480p`/`720p`/`1080p`, `30`/`60 fps`, `1–12 Mbps`)

See [coding-standards.md](coding-standards.md) for engineering rules and [protocol.md](protocol.md) for the signaling & wire contract.
