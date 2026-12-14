# ScreenSense — Multi-Layered Android Architecture Specification

> **Type:** Engineering Architecture Spec  
> **Platform:** Android (Kotlin, Coroutines/Flow, Jetpack Compose)  
> **Target SDK:** `minSdk = 29` (Android 10) · `targetSdk = 36` (verify exact SDK installed before build)  
> **Package Root:** `com.screensense`  
> **Build Philosophy:** Build strictly phase-by-phase. Keep interfaces stable; activate layers incrementally instead of building all 7 layers end-to-end on day one.

---

## 1. Architectural Principles

1. **Strict downward dependencies:** Upper layers depend on lower layers (or contracts owned by `L5`). Lower layers never import Compose, ViewModels, or higher layers.
2. **Deterministic before probabilistic:** Every signal passes cheap, testable Kotlin logic (`L3`) before touching any LLM (`L4`).
3. **Human-in-the-loop side effects:** `L4` returns immutable `ParsedResult` values only. External mutations (`CalendarContract`, reminders, clipboard) happen exclusively in `L5` after an explicit user interaction event from `L1`.
4. **Explicit privacy boundary:** Every `GatedSignal` distinguishes `rawText` (local only) from `redactedText` (safe for `CloudEngine`). `CloudEngine` never receives full threads, raw PDFs, or unredacted structured IDs.
5. **Engine swappability:** `L5` and `L1` know only `ExtractionEngine` and `Tier`. Concrete runtimes (LiteRT-LM, HTTPS LLM client) are bound in `L4` via DI.
6. **Bounded resources:** Native LLM sessions are explicitly lifecycle-managed (`release()` on idle timer, `onTrimMemory`, or `ThermalStatus >= SEVERE`).

---

## 2. Seven-Layer Module Structure

```text
:app (wiring, DI, navigation, manifest, foreground service declarations)
├── L1  :feature:ui          Compose screens, FloatingPillOverlay, ShareCard, Inspector
├── L2  :core:capture       NotificationListenerService, ShareSheetReceiver, Pdf/OCR
├── L3  :core:gatekeeper    Dedup LRU, Hinglish normalizer, Regex gate, PII redactor
├── L4  :core:inference     ExtractionEngine, TierRouter, LocalEngine, CloudEngine
├── L5  :core:domain        Pure Kotlin models, DateResolver, ConflictChecker, Executors
├── L6  :core:data          Room DB, EncryptedPrefs, RollingBuffer, Audit/Byte logs
└── L7  :core:platform      Keystore, Memory/Thermal monitors, ModelDownloader, NetTracker
```

### Allowed Dependency Matrix

| Layer | May Depend On | Forbidden Dependencies |
|---|---|---|
| `L1` UI | `L5`, `L6` (read-only state), `L7` (status) | `L2` internals, `L4` concrete engines, HTTP/LiteRT APIs |
| `L2` Capture | `L3` (emits `RawSignal`), `L6` (allowlist read) | `L1`, `L4`, `L5` side effects, network |
| `L3` Gatekeeper | Pure Kotlin + `L5` value types (optional) | Android UI, `L4`, network, disk I/O |
| `L4` Inference | `L3` (`GatedSignal`), `L5` (result types), `L7` (memory/bytes) | `L1`, `L2`, `CalendarContract` |
| `L5` Domain | Pure Kotlin + Android abstractions behind interfaces | Compose UI, LiteRT-LM, HTTP clients |
| `L6` Data | `L7` (Keystore encryption keys) | `L1`–`L4` |
| `L7` Platform | Android Framework only | `L1`–`L6` |

### Concurrency & Threading Model
- `L2` callbacks (`onNotificationPosted`) return fast: parse extras → enqueue to a bounded `Channel<RawSignal>(capacity = 32, onBufferOverflow = DROP_OLDEST)` → process on `Dispatchers.Default`.
- `L3` pipeline runs purely on `Dispatchers.Default` (target `< 5 ms` per message).
- `L4` `CloudEngine` runs on `Dispatchers.IO` with strict connect/read timeouts (`3 s` / `6 s`).
- `L4` `LocalEngine` runs on a **single-threaded dedicated dispatcher** (`LimitedParallelism(1)`) because native LLM sessions are not thread-safe.
- `L6` Room/SQLite operations run on `Dispatchers.IO`.
- `L1` observes immutable `StateFlow` on `Dispatchers.Main`.

---

## 3. Core Data Contracts (Kotlin)

```kotlin
package com.screensense.domain.model

enum class Tier { ON_DEVICE, CLOUD }
enum class CaptureSource { NOTIFICATION, SHARE_PDF, SHARE_IMAGE, SHARE_TEXT, VOICE }
enum class IntentHint { EVENT, BILL, TICKET, TASK, QUESTION, OTHER }

data class RawSignal(
    val id: String,
    val sourcePackage: String,
    val senderLabel: String,          // Attribution only; never an identity/auth key
    val text: String,
    val messageTimestampMs: Long,     // Anchor for relative time parsing ("kal", "Thu")
    val captureSource: CaptureSource
)

data class GatedSignal(
    val signal: RawSignal,
    val normalizedText: String,
    val redactedText: String,         // Only field permitted to leave device
    val placeholderMap: Map<String, String>, // Kept strictly in-memory / local
    val intentHint: IntentHint
)

sealed interface ParsedResult {
    val tier: Tier
    val confidence: Float             // 0.0f..1.0f
    val latencyMs: Long

    data class Event(
        val title: String,
        val startEpochMs: Long,
        val endEpochMs: Long,
        val location: String?,
        override val tier: Tier,
        override val confidence: Float,
        override val latencyMs: Long
    ) : ParsedResult

    data class Bill(
        val biller: String?,
        val amountInr: Double?,
        val dueDateIso: String?,      // YYYY-MM-DD
        val referenceId: String?,     // e.g., invoice/consumer ID
        override val tier: Tier,
        override val confidence: Float,
        override val latencyMs: Long
    ) : ParsedResult

    data class Ticket(
        val provider: String?,        // e.g., IRCTC, Indigo
        val pnr: String?,
        val departureEpochMs: Long?,
        val origin: String?,
        val destination: String?,
        override val tier: Tier,
        override val confidence: Float,
        override val latencyMs: Long
    ) : ParsedResult

    data class Task(
        val summary: String,
        val dueEpochMs: Long?,
        override val tier: Tier,
        override val confidence: Float,
        override val latencyMs: Long
    ) : ParsedResult

    data class NeedsManualEdit(
        val reason: String,
        override val tier: Tier,
        override val confidence: Float = 0f,
        override val latencyMs: Long
    ) : ParsedResult
}

interface ExtractionEngine {
    val tier: Tier
    suspend fun extract(signal: GatedSignal): ParsedResult
    suspend fun release()
}
```

---

## 4. Layer Specifications

### L1 — Presentation (`:feature:ui`)
- **Phase 1–3:** `FloatingPillOverlay` (WindowManager `TYPE_APPLICATION_OVERLAY` hosting `ComposeView` with minimal lifecycle owner), `ShareSummaryCard`, `VaultSearchScreen`, `RedactedPayloadInspector`, `SettingsScreen` (allowlist, pause toggle, cloud quota, Trusted UPI contacts via `ACTION_PICK`), `OemSurvivalScreen`, `TierBadge`, `ModelDownloadCard`, `ByteCounterView`.
- **Visual System:** Warm Paper (light) & Quiet Slate (dark) palette (`ScreenSenseTheme.kt`) + Option A **Sense Peek** Android Adaptive Icon (`ic_launcher_foreground/background/monochrome`).
- **UX guard:** Pill displays `sourcePackage` app name, `senderLabel`, confidence badge (`Confirm?` if `< 0.70f`), and one-tap **dismiss-to-mute**.

### L2 — Capture (`:core:capture`)
- **`ScreenSenseNotificationListener` (`NotificationListenerService`):**
  - Checks `allowlist` (banking/UPI/payment apps excluded by default).
  - Extracts `Notification.MessagingStyle` (`Notification.EXTRA_MESSAGES`) when available so grouped WhatsApp notifications are not collapsed to `"3 new messages"`.
  - Falls back to `EXTRA_BIG_TEXT` / `EXTRA_TEXT` if not `MessagingStyle`.
  - Reads `message.timestamp` (fallback: `sbn.postTime`).
  - **Android 15/16 OTP redaction handling:** Checks for OS-redacted notification strings/flags and drops them immediately without attempting to reconstruct or bypass OS security.
- **`ShareSheetReceiver` (Phase 2):**
  - Handles `ACTION_SEND` for `application/pdf`, `image/*`, `text/plain`.
  - Digital PDF text extraction via **`TomRoush/PdfBox-Android`** (`PDFTextStripper` on `Dispatchers.IO`; `PDFBoxResourceLoader.init()` in `Application`).
  - Scanned PDFs / screenshots via page rasterization (`PdfRenderer`) + on-device OCR (**Google ML Kit Text Recognition v2** — Latin + Devanagari scripts; note: free SDK, closed-source binary).

### L3 — Gatekeeper & Redactor (`:core:gatekeeper`)
Pure Kotlin, 100% JVM unit-testable with zero Android dependencies:
1. **Hash Deduplicator:** Normalized text → SHA-256 → bounded `LinkedHashMap` LRU (e.g., 512 entries, 10-min TTL).
2. **Hinglish & Currency Normalizer:** Maps common spelling variants (`kal/kl`, `parso/prs`, `aaj`, `baje/bje`, `shaam/sham`, `subah`, `raat`, `rs/₹/inr/-`, `1.2k` → `1200`) into canonical tokens while preserving original text for local unmasking.
3. **Regex Gate:** Passes only if signal matches at least one cue: date/time pattern, currency/amount, bill/due cue, PNR/ticket cue, GST/invoice cue, or scheduling/commitment verb (`meeting`, `sync`, `call`, `shift`, `reschedule`, `milte`, `bhej`, `pay`).
   - *Design note:* Gate misses are unrecoverable false negatives. Every regex change must be validated against the regression test set for **both** filter rate and recall.
4. **Rule-Based Pre-Classifier:** Emits `IntentHint` to guide prompt selection / schema narrowing.
5. **Best-Effort Pattern Redactor:** Replaces structured PII with deterministic placeholders (`<PHONE_1>`, `<EMAIL_1>`, `<UPI_1>`, `<ACCT_1>`, `<GSTIN_1>`, `<PAN_1>`, `<IFSC_1>`, `<PIN_1>`).
   - *Known limitation:* Unstructured person names and nicknames cannot be reliably redacted by regex. Documented explicitly in code and UI.

### L4 — Inference (`:core:inference`)
- **`CloudEngine` (Phase 1):**
  - Sends **only** `redactedText`, `intentHint`, `messageTimestampMs`, and `Asia/Kolkata` timezone.
  - Enforces strict JSON schema response via provider API + local `kotlinx.serialization` validation.
  - Any HTTP error, timeout, or schema failure → `ParsedResult.NeedsManualEdit` (never retries endlessly, never guesses).
  - Logs outbound byte count via `L7 NetworkByteTracker` and stores redacted request snippet locally for user inspection.
- **`LocalEngine` (Phase 2):**
  - Primary runtime: **`google-ai-edge/LiteRT-LM`** loading a quantized `.litertlm` model file (reference Kotlin/Compose lifecycle patterns: **`google-ai-edge/gallery`**).
  - Fallback option (GGUF models): `llama.cpp` Android wrapper (e.g., **`ffmpegkit-maintained/llama-android`**) behind the same `ExtractionEngine` interface.
  - Execution backend preference: `GPU/NPU` → fallback to `CPU (XNNPACK)`.
  - Caps `maxNumTokens` (e.g., `1024–2048`) to bound KV-cache RAM.
  - Runs on single-threaded dispatcher; automatically invokes `release()` after idle timeout (configurable: immediate in `On-Demand`, `45–60 s` in `Instant Assist`).
- **`TierRouter`:**

```kotlin
fun selectEngine(
    privateModeOnly: Boolean,
    totalRamBytes: Long,
    availMemBytes: Long,
    lowMemoryFlag: Boolean,
    modelReady: Boolean,
    thermalAllowsLocal: Boolean
): Tier {
    if (privateModeOnly) return Tier.ON_DEVICE
    val isFlagshipRam = totalRamBytes >= 7_500_000_000L // ~8 GB nominal devices
    val hasHeadroom = availMemBytes >= 2_200_000_000L   // tuned during Phase 2 profiling
    return if (isFlagshipRam && hasHeadroom && !lowMemoryFlag && modelReady && thermalAllowsLocal) {
        Tier.ON_DEVICE
    } else {
        Tier.CLOUD
    }
}
```
  - **Failure handling:**
    - `LocalEngine` OOM / load error → `release()` → emit `NeedsManualEdit` and *prompt* user before any cloud fallback.
    - `CloudEngine` error → if `modelReady`, fallback to `LocalEngine`; else emit `NeedsManualEdit`.

### L5 — Domain & Actions (`:core:domain`)
- `LocalUnmasker`: Restores placeholders from `GatedSignal.placeholderMap` only after JSON schema validation.
- `RelativeDateResolver`: Converts relative tokens against `messageTimestampMs` using `java.time` (`ZoneId.of("Asia/Kolkata")`).
- `CalendarConflictChecker`: Queries `CalendarContract.Instances` over `[startEpochMs, endEpochMs]` to flag overlapping events (read-only).
- `ActionCommand` (sealed interface) + `ActionPlanner` (pure Kotlin): Maps any `ParsedResult` to **at most 3 tappable commands** (1 primary + up to 2 secondary) with zero Android `Intent` imports in domain or Compose:
  - `AddCalendarEvent` (`CalendarContract` `ACTION_INSERT` / `ACTION_EDIT`)
  - `SetAlarm` (`AlarmClock.ACTION_SET_ALARM`; normal permission `SET_ALARM` — 2 hrs before train/flight, 15 min before urgent meeting)
  - `CopyText` (`ClipboardManager`; sets `ClipDescription.EXTRA_IS_SENSITIVE` for sensitive fields; e.g. `Copy PNR`, `Copy Amount`, `Copy Ref ID`)
  - `OpenMaps` (`geo:0,0?q=<location>` when `Event.location != null`)
  - `ShareSummary` (`Intent.ACTION_SEND` `text/plain` formatted receipt/ticket/event summary)
  - `OpenUpiDraft` (`upi://pay?pa=<vpa>&pn=<name>&am=<amt>&cu=INR` — **strictly gated by `SafetyPolicy`**)
- `ActionExecutor`: Executes a single `ActionCommand` **only on explicit user tap**. Never fires silently or automates clicks/PIN entry.
- `SafetyPolicy`:
  - Enforces `sourcePackage` + `senderLabel` + `Tier` attribution on every card/pill.
  - **UPI Draft gate (strict):** Permits `OpenUpiDraft` **only** when (a) the bill/chat contains an explicit valid VPA (`name@bank`) from a non-blocked sender **or** (b) `(sourcePackage, senderLabel)` matches a **user-pinned trusted contact** in local `trusted_upi_contacts` (added via zero-permission `ACTION_PICK` system contact picker — never blind `READ_CONTACTS` display-name guessing, never unknown senders). Supports both VPA (`upi://pay?pa=...`) and phone-number-only fallback (copies 10-digit number + opens UPI app; never guesses `@ybl`/`@upi`). Flags extra confirmation warning above configurable amount threshold (`₹500`) and appends scam cues as a warning badge.

### L6 — Memory & Data (`:core:data`)
- **Room Database (SQLite):**
  - `action_history` (approved/dismissed items, `sourcePackage`, `tier`, `confidence`, `userFeedback`, **`status`: `PENDING` | `DONE` | `PAID`**, `completedAtMs`)
  - `mute_rules` (`sourcePackage`, optional `senderLabel`, `mutedUntilMs`)
  - `trusted_upi_contacts` (user-pinned `senderLabel`, `sourcePackage`, `displayName`, `phoneNumber?`, `vpa?`, `verifiedAtMs` — added via `ACTION_PICK`, explicit user opt-in only)
  - `audit_log` (timestamp, `tier`, `outboundBytes`, `redactedPreview` — capped ring table, e.g., 200 rows)
- **EncryptedSharedPreferences / DataStore + Keystore:** Settings, allowlist, power mode, monthly cloud quota counter.
- **ObjectBox Vault (`io.objectbox:objectbox-kotlin`):** Stores embedded captures + **`isCompleted` / `status` (`PENDING` | `DONE` | `PAID`)** synced with `action_history` for in-app Mark Paid / Mark Done tracking.
- **Phase 4 additions:**
  - Local vector search: **Option A** — **`objectbox/objectbox-java`** (native HNSW vector search, Kotlin API, separate DB from Room — *implemented*); **Option B** — **`asg017/sqlite-vec`** + **`hub-bla/room-vec`**.
  - Voice STT/VAD: **`k2-fsa/sherpa-onnx`** pre-built Android AARs (reference orchestration: **`loyality7/speech-to-speech-mobile`**).
  - `quick_facts` table encrypted with `L7` biometric-gated keys.

### L7 — Platform, Security & Resource Management (`:core:platform`)
- `HardwareKeyManager`: Android Keystore key generation (StrongBox/TEE where supported).
- `MemoryAndThermalMonitor`:
  - `ActivityManager.MemoryInfo` provider (`availMem`, `totalMem`, `lowMemory`).
  - `ComponentCallbacks2.onTrimMemory(level)` → triggers `engine.release()` at `TRIM_MEMORY_RUNNING_LOW` or higher.
  - `PowerManager.OnThermalStatusChangedListener` → disables `Instant Assist` warm session at `THERMAL_STATUS_MODERATE`+; defers indexing at `SEVERE`.
- `ModelDownloadManager` (Phase 2): `WorkManager` job supporting Wi-Fi and mobile data, resumable HTTP range downloads, SHA-256 verification before marking `modelReady = true`.
- `NetworkByteTracker`: OkHttp interceptor recording exact request/response byte counts per call (`0 KB` guaranteed on `ON_DEVICE` path).

---

## 5. Phase-Wise Layer Activation Map

| Layer | Phase 0 (Foundation) | Phase 1 (Cloud MVP) | Phase 2 (Local & Share) | Phase 3 (Hardening) | Phase 4 (Expansion) |
|---|---|---|---|---|---|
| `L1` UI | — | Floating pill, inspector, settings | Share card, tier badge, downloader | OEM setup guide, polish | Voice UI, Vault search |
| `L2` Capture | — | `NotificationListener` (`MessagingStyle`) | `ShareSheetReceiver`, PDF/ML Kit OCR | Replay/debug harness | Voice tile (`TileService`) |
| `L3` Gatekeeper | **Full + unit tests** | Tuning from real msgs | PDF text normalizer | Regex recall optimization | Multilingual tokens |
| `L4` Inference | Interfaces + fakes | `CloudEngine` | `LocalEngine` + `TierRouter` | Local Action Pill tuning | Baton-pass STT/Embed |
| `L5` Domain | Models + `DateResolver` | Conflict check + executors | `Bill`/`Ticket` actions | SafetyPolicy audit | Smart reply builder |
| `L6` Data | — | Room + prefs + audit log | Download metadata | Retention/quota cleanup | Vector index + vault |
| `L7` Platform | — | Basic byte tracker | `ModelDownloader`, `onTrimMemory`, thermal | Full profiling | `BiometricPrompt` |

---

## 7. Open-Source Reuse vs. Custom Code

| Layer | Reused Open-Source / Standard SDK | Phase | Custom Code We Own |
|---|---|---|---|
| `L2` Capture | `TomRoush/PdfBox-Android` (digital PDF), ML Kit OCR v2 (scanned/images, closed-source free SDK), `k2-fsa/sherpa-onnx` (Phase 4 STT/VAD) | 2 / 4 | `NotificationListenerService` wrapper (`MessagingStyle`, timestamp, OTP-redaction skip, allowlist) |
| `L3` Gatekeeper | Pure Kotlin + `kotlinx.serialization` | 0 | SHA-256 LRU dedup, Hinglish/currency normalizer, regex gate, Indian structured PII redactor |
| `L4` Inference | `google-ai-edge/LiteRT-LM` (`google-ai-edge/gallery` patterns); optional fallback `ffmpegkit-maintained/llama-android`; `OkHttp` for `CloudEngine` | 1 / 2 | `ExtractionEngine` contract, `TierRouter`, JSON schema validator, idle `release()` lifecycle |
| `L5` Domain | `java.time` (`Asia/Kolkata`), Android `CalendarContract`, `AlarmClock.ACTION_SET_ALARM`, `geo:` Maps URI, `ACTION_SEND`, `upi://pay` | 0 / 1 / 3+ | Models, `LocalUnmasker`, `RelativeDateResolver`, `CalendarConflictChecker`, `ActionCommand` + `ActionPlanner`, tap-only `ActionExecutor`, `SafetyPolicy` |
| `L6` Data | `Room` + Encrypted prefs; Phase 4: `objectbox/objectbox-java` **or** `asg017/sqlite-vec` + `hub-bla/room-vec` | 1 / 4 | Schemas, mute rules, audit ring log, retention policy |
| `L7` Platform | `WorkManager`, Android Keystore, `BiometricPrompt`, `OkHttp` interceptor | 1 / 2 / 4 | `MemoryAndThermalMonitor`, `ModelDownloadManager` config (Wi-Fi + SHA-256), `NetworkByteTracker` |

> **Integration rule:** Pull focused libraries into our 7-layer modules rather than cloning giant starter apps. Check license compatibility (prefer Apache-2.0 / MIT) before adding any new dependency.

## 8. Verification & Observability Strategy
- **Unit tests (`L3` + `L5`):** Run on JVM (`./gradlew test`) against a versioned 200-message JSONL fixture (English + Romanized Hinglish + Devanagari + bills + PNRs + negatives). Track: `gate_filter_rate`, `gate_recall`, `redaction_leak_count`, `date_resolution_accuracy`.
- **Integration tests (`L4`):** Contract tests verifying both `CloudEngine` and `LocalEngine` handle malformed JSON, timeouts, and empty text by returning `NeedsManualEdit`.
- **Device profiling (`L7`):** Measure separately:
  - Unloaded idle RSS/PSS (`L2` + `L3` only)
  - Warm-session RSS/PSS (`LocalEngine` loaded)
  - Cold load latency vs. warm inference latency (p50 / p95)
  - Battery delta & thermal status over 30–60 min representative runs
- **Offline verification:** Disable network (Airplane Mode) and confirm `NetworkByteTracker` stays at `0 B` during Share-Sheet / Local Action Pill execution.
