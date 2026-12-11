# MamerCast Architecture & Clean Code Standards

These standards apply to all modules across **Android (Kotlin)** and **iOS (Swift)**.

---

## 1. Clean Architecture Layering

Every app module (`tv-receiver`, `mobile-sender`, and future `ios/MamerCast`) follows strict unidirectional dependencies:

```text
presentation  ──▶  domain  ◀──  data
```

- **`domain/` (Pure business logic & contracts)**
  - Contains models (`State`, `Config`, `Endpoint`), ports/interfaces (`VideoSurfaceDecoder`, `VideoFrameEncoder`, `AudioOutputSink`, `CastTransport`, `TvDiscoverySource`, `ServiceAdvertiser`), and coordinators/use cases.
  - **Rule:** Must NOT import UI widgets (`View`, `Activity`, `SwiftUI`) or concrete network/codec implementations.
- **`data/` (Platform & I/O implementations)**
  - Implements `domain/port` interfaces using Android/iOS APIs (`MediaCodec`, `VideoToolbox`, `NsdManager`, `NWBrowser`, `Socket`, `NWConnection`).
  - **Rule:** Each adapter has a single responsibility and exposes explicit `start()` / `stop()` / `release()` lifecycle methods.
- **`presentation/` (Thin UI layer)**
  - Activities, Views, and Adapters only render immutable `StateFlow` (Kotlin) / `@Published` (Swift) state and forward user intents.
  - **Rule:** No socket I/O, codec configuration, or packet parsing inside `Activity` or `ViewController`.

---

## 2. Reusability Rules

1. **Single Source of Truth for Wire Protocol:**
   - Binary framing, packet models, and socket transport (`PacketChannel`) live in `core-protocol` (Android) and `SharedProtocol` (iOS).
   - App modules must never duplicate header serialization, socket option setup (`TCP_NODELAY`), or JSON codec configuration.
2. **Feature Extension via Ports (Open/Closed Principle):**
   - Adding **Phase 3 Audio** (`AudioOutputSink`, `AudioFrameEncoder`) or **HEVC / WebRTC transport** must only require adding a new `data` implementation behind existing `domain/port` interfaces.
3. **Immutable Models & Presets:**
   - Use immutable `data class` / `struct` for state and configuration (`StreamQuality`, `VideoConfigPayload`).

---

## 3. Low-Latency & Resource Safety

- **No unbounded queues:** Media frame queues must be bounded (drop stale non-keyframes + request IDR on backpressure).
- **Explicit cleanup:** Every `MediaCodec`, `VirtualDisplay`, `MediaProjection`, `Socket`, and `NsdManager` listener must be released idempotently in `stop()` / `release()` / `close()`.
- **Structured concurrency:** Tie coroutines to scoped `CoroutineScope`s (`SupervisorJob`) and cancel cleanly on lifecycle teardown.

---

## 4. Testing Standards

- `core-protocol` must have unit tests covering binary framing round-trips, flags, EOF handling, and malformed/oversized payload rejection.
- Domain helpers (e.g., resolution alignment, stream quality presets) must be pure functions covered by unit tests.

---

## 5. Git Branching Workflow

- **`main`:** Production / release-only branch. **Never commit or push directly to `main`.** Changes enter `main` only via PR / merge from `develop` or release branches.
- **`develop`:** Primary integration branch for ongoing development.
- **`feat/<name>`, `fix/<name>`, `docs/<name>`:** Short-lived feature/fix branches created from `develop` and merged back into `develop`.
- **Release tags (`vX.Y.Z`):** Tagged on `main` after merging `develop` to trigger GitHub Actions APK release builds.
