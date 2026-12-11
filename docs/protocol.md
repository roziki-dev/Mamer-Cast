# MamerCast Wire Protocol Specification (v1)

This document is the single source of truth for communication between MamerCast Senders (Android, iOS) and Receivers (Android TV).

## 1. Service Discovery (mDNS / Bonjour)

- **Service Type:** `_mamercast._tcp.`
- **Default Port:** `19500` (Receiver may bind an ephemeral port if occupied and advertise the actual port via mDNS)
- **TXT Records:**
  - `v=1` — Protocol version
  - `name=<string>` — Human-readable TV name (e.g. `Living Room TV`)
  - `codecs=h264,hevc` — Comma-separated video codecs supported by Receiver
  - `audio=aac` — Comma-separated audio codecs supported (reserved for Phase 3)
  - `w=<int>` / `h=<int>` — TV display resolution hint (e.g. `1920` / `1080`)

Fallback discovery: Receiver displays a scannable **QR Code** and its local IPv4 address + port on the standby screen for networks where mDNS/multicast is restricted.

### 1.1 QR Code Pairing URI

Both Android and iOS senders parse the following URI format encoded into the Receiver's standby QR code:

```text
mamercast://connect?host=<ipv4_or_hostname>&port=<port>&name=<url_encoded_tv_name>
```

Example:
```text
mamercast://connect?host=192.168.18.31&port=19500&name=MamerCast-Smart_TV
```

Validation rules:
- `scheme` must be `mamercast` and authority/host must be `connect`.
- `host` must be non-empty and `port` must be an integer in `1..65535`.
- `name` is optional (defaults to `host`).

---

## 2. Transport Layer

- **Protocol:** TCP over LAN (IPv4 / IPv6)
- **Socket Options:**
  - `TCP_NODELAY = true` (mandatory — disables Nagle's algorithm)
  - Keep-alive enabled + application-level `PING`/`PONG` heartbeat every 3 seconds
- **Byte Order:** Big-Endian (Network Byte Order) for all multi-byte integers.

---

## 3. Packet Framing (16-Byte Fixed Header)

Every message on the TCP stream uses the following 16-byte header followed by `payload_length` bytes:

```text
 0                   1                   2                   3
 0 1 2 3 4 5 6 7 8 9 0 1 2 3 4 5 6 7 8 9 0 1 2 3 4 5 6 7 8 9 0 1
+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+
|  Packet Type  |     Flags     |           Reserved            |
+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+
|                                                               |
+                   PTS (int64, microseconds)                   +
|                                                               |
+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+
|                   Payload Length (uint32)                     |
+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+
|                        Payload (N bytes)                      |
...
```

| Field | Offset | Size | Type | Description |
| :--- | :--- | :--- | :--- | :--- |
| `packet_type` | 0 | 1 byte | `uint8` | Message type (see Section 4) |
| `flags` | 1 | 1 byte | `uint8` | Bitmask flags (see Section 5) |
| `reserved` | 2 | 2 bytes | `uint16` | Must be `0x0000` in v1 (future stream/seq ID) |
| `pts_us` | 4 | 8 bytes | `int64` | Monotonic presentation timestamp in microseconds (`0` for non-media packets) |
| `payload_length` | 12 | 4 bytes | `uint32` | Byte length of payload (max sanity limit: `8,388,608` bytes / 8 MB) |

---

## 4. Packet Types

| Hex | Name | Direction | Payload Format | Status |
| :--- | :--- | :--- | :--- | :--- |
| `0x01` | `HELLO` | Bidirectional | UTF-8 JSON | Phase 1 |
| `0x02` | `VIDEO_CONFIG` | Sender → TV | UTF-8 JSON | Phase 1 |
| `0x03` | `VIDEO_FRAME` | Sender → TV | Raw Annex-B NAL units | Phase 1 |
| `0x04` | `AUDIO_CONFIG` | Sender → TV | UTF-8 JSON | Phase 3 (Reserved) |
| `0x05` | `AUDIO_FRAME` | Sender → TV | Raw encoded audio frame | Phase 3 (Reserved) |
| `0x06` | `CONTROL` | Bidirectional | UTF-8 JSON | Phase 1 |

---

## 5. Flags Bitmask

| Bit | Mask | Name | Applies To | Meaning |
| :--- | :--- | :--- | :--- | :--- |
| 0 | `0x01` | `FLAG_KEYFRAME` | `VIDEO_FRAME` | Frame contains an IDR keyframe |
| 1 | `0x02` | `FLAG_CODEC_CONFIG` | `VIDEO_FRAME` / `AUDIO_FRAME` | Payload contains codec config (e.g. H.264 SPS/PPS or AAC ASC) |
| 2 | `0x04` | `FLAG_END_OF_STREAM` | `VIDEO_FRAME` / `AUDIO_FRAME` | Stream is ending cleanly |

---

## 6. Payload Definitions

### `0x01` `HELLO` (JSON)
Sent immediately after TCP connect by Sender; Receiver replies with its own `HELLO`.

```json
{
  "version": 1,
  "platform": "android",
  "deviceName": "Pixel 9",
  "capabilities": {
    "videoCodecs": ["h264"],
    "audio": false
  }
}
```

### `0x02` `VIDEO_CONFIG` (JSON)
Sent before the first `VIDEO_FRAME` and whenever resolution, orientation, or codec changes.

```json
{
  "codec": "h264",
  "width": 1080,
  "height": 1920,
  "rotation": 0,
  "fps": 60,
  "bitrate": 6000000
}
```

### `0x03` `VIDEO_FRAME` (Binary)
- Must use **Annex-B** framing (`0x00 0x00 0x00 0x01` start code before each NAL unit).
- On iOS (`VideoToolbox`), length-prefixed AVCC NAL units **must** be converted to Annex-B before sending.
- SPS/PPS must be sent either as a `VIDEO_FRAME` with `FLAG_CODEC_CONFIG` before the first IDR frame, or prepended directly to every keyframe (`FLAG_KEYFRAME`).

### `0x04` `AUDIO_CONFIG` (JSON — Reserved for Phase 3)
```json
{
  "codec": "aac",
  "sampleRate": 48000,
  "channels": 2,
  "bitrate": 128000
}
```

### `0x05` `AUDIO_FRAME` (Binary — Reserved for Phase 3)
- Raw AAC/Opus packet sharing the same monotonic `pts_us` clock base as `VIDEO_FRAME` so the Receiver can synchronize playback.

### `0x06` `CONTROL` (JSON)
Used for heartbeat/RTT measurement, session teardown, and **WebRTC LAN signaling** (exchanging SDP Offer/Answer and local ICE candidates over TCP without external STUN/TURN servers):

```json
{ "action": "PING", "ts": 1733900000000 }
{ "action": "PONG", "ts": 1733900000000 }
{ "action": "WEBRTC_OFFER", "sdp": "v=0\r\n..." }
{ "action": "WEBRTC_ANSWER", "sdp": "v=0\r\n..." }
{ "action": "WEBRTC_ICE", "sdpMid": "0", "sdpMLineIndex": 0, "candidate": "candidate:..." }
{ "action": "REQUEST_KEYFRAME" }
{ "action": "ROTATION_CHANGED", "rotation": 90, "width": 1920, "height": 1080 }
{ "action": "STOP", "reason": "user_stopped" }
```

### WebRTC Media & DataChannel (`v0.2.0+`)
- **Video Track:** Negotiated via `WEBRTC_OFFER` / `WEBRTC_ANSWER` with H.264 prioritized first in `m=video`.
- **Internal Audio DataChannel (`mamercast-audio`):** Unordered, `maxRetransmits = 0` binary DataChannel carrying 10ms frames (960 bytes) of 48kHz mono PCM16 audio captured via Android 10+ `AudioPlaybackCapture`.

---

## 7. Low-Latency Operational Rules

1. **Zero B-Frames:** Senders must configure hardware encoders with `0` B-frames (`B-frame reordering` adds 2–3 frames of unavoidable delay).
2. **Bounded Send Queue:** If TCP backpressure builds up (e.g. temporary Wi-Fi congestion), Senders must drop queued non-keyframe packets and trigger a new IDR keyframe rather than letting latency accumulate.
3. **Immediate Render:** Receiver decodes via hardware `MediaCodec` directly onto a `SurfaceView` without software frame buffering.
