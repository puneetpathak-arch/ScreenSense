# ScreenSense

**ScreenSense** is a privacy-first, multi-layered Android assistant that turns informal chat notifications (English, Romanized Hinglish, and Devanagari) and shared PDFs/screenshots into **one-tap, human-confirmed actions**—without replacing your existing calendar app.

---

## Core Product Model & Guardrails

1. **Propose → Tap `[Add]` → Hand Off (Zero Silent Mutations):**
   - ScreenSense **does not replace Google Calendar**.
   - **Floating Action Pill** proposes an extracted event/bill/ticket/task with full source attribution (`app name`, `sender`, `tier badge`, `confidence`) and conflict detection.
   - Only after an explicit user tap (`[Add]` / `[Create Reminder]`) does `ActionExecutor` launch Android's `CalendarContract` (`ACTION_INSERT` / `ACTION_EDIT`).
   - Approved/dismissed items and non-calendar captures (bills, PNRs, tasks) are logged locally inside ScreenSense (Room + ObjectBox HNSW Vault).
2. **Deterministic Before Probabilistic:**
   - Every incoming signal passes cheap, pure-Kotlin filtering and best-effort structured PII redaction (`L3` Gatekeeper, `< 0.5 ms` median) before touching any LLM (`L4`).
3. **Explicit Privacy Boundaries:**
   - **`ON_DEVICE` tier:** Runs completely offline via `LiteRT-LM` (`0 B` sent over the network).
   - **`CLOUD` tier:** Always labeled **`Cloud (privacy-minimized)`**—never *"private"*. Sends **only** `GatedSignal.redactedText`, `intentHint`, `messageTimestampMs`, and `Asia/Kolkata` for a single message—never full threads, raw PDFs, or `placeholderMap`.
   - **`L3` PII masking:** Documented as **best-effort pattern redaction** for structured Indian/global tokens (`PHONE`, `EMAIL`, `UPI`, `ACCT`, `GSTIN`, `PAN`, `IFSC`, `PIN`). Unstructured person names cannot be reliably redacted by regex.
   - **No silent privacy downgrades:** When `privateModeOnly == true`, `TierRouter` never falls back to `CloudEngine`. On `LocalEngine` OOM/failure, it calls `release()`, returns `NeedsManualEdit`, and asks before any cloud fallback.

---

## Seven-Layer Architecture

ScreenSense enforces strict downward dependencies across 8 Gradle modules:

```text
:app                  Wiring, Application lifecycle, Overlay host, Calendar adapters, Debug replay
├── L1  :feature:ui   Jetpack Compose UI (FloatingPillContent, ShareSummaryCard, VaultSearchScreen,
│                     RedactedPayloadInspector, SettingsScreen, ModelDownloadCard, OemSurvivalScreen)
├── L2  :core:capture NotificationListenerService (MessagingStyle + OTP-redaction skip + allowlist),
│                     ShareSheetReceiver, DocumentExtractor (PdfBox-Android + PdfRenderer + ML Kit OCR v2)
├── L3  :core:gatekeeper Pure Kotlin JVM: HashDeduplicator, HinglishNormalizer, RegexGate,
│                     IntentPreClassifier, PatternPiiRedactor, GatekeeperPipeline
├── L4  :core:inference ExtractionEngine, CloudEngine / GroqCloudEngine / GeminiCloudEngine,
│                     LocalEngine (LiteRT-LM), TierRouter, LocalSessionManager, VaultQaEngine, HashingEmbedder
├── L5  :core:domain  Pure Kotlin JVM: Contracts, RelativeDateResolver (Asia/Kolkata), LocalUnmasker,
│                     SafetyPolicy, CalendarConflictChecker/ActionExecutor interfaces, CitationQaVerifier
├── L6  :core:data    Room DB (action_history, mute_rules, 200-row audit_log ring), EncryptedSettingsStore,
│                     ObjectBoxVaultStore (@HnswIndex 128-dim cosine vector vault)
└── L7  :core:platform NetworkByteTracker (OkHttp interceptor), Sha256Verifier (+ Android ModelDownloadManager
                      & MemoryAndThermalMonitor in :app)
```

### Threading Model
- **`L2` (`onNotificationPosted`):** Non-blocking; parses `MessagingStyle` (`EXTRA_MESSAGES`) or `EXTRA_BIG_TEXT`/`EXTRA_TEXT`, drops banking apps & OS-redacted OTPs, and pushes to a bounded `Channel<RawSignal>(capacity = 32, DROP_OLDEST)` on `Dispatchers.Default`.
- **`L3` Gatekeeper:** Runs on `Dispatchers.Default`.
- **`L4` `CloudEngine` / `GroqCloudEngine` / `GeminiCloudEngine`:** Runs on `Dispatchers.IO` (`3 s` connect / `6 s` read timeout).
- **`L4` `LocalEngine`:** Runs on a **single-threaded dispatcher** (`Dispatchers.Default.limitedParallelism(1)`) with `maxNumTokens` capped (`1024..2048`), GPU → CPU (XNNPACK) fallback, and `LocalSessionManager` (`ON_DEMAND` immediate release vs `INSTANT_ASSIST` 50 s warm idle timer).
- **`L6` Room & ObjectBox:** Runs on `Dispatchers.IO`.

---

## How Each Flow Works

### Flow A — Chat Notification → Floating Action Pill
1. `ScreenSenseNotificationListener` checks `isPaused`, the app allowlist (banking/UPI apps excluded by default), and skips Android 15/16 OTP-redacted notifications.
2. `GatekeeperPipeline` (`L3`):
   - `HinglishNormalizer`: expands `1.2k` → `1200`, normalizes `Rs./₹/INR/.../-` and Hinglish shorthands (`kl` → `kal`, `bje` → `baje`, `sham` → `shaam`, `subh` → `subah`).
   - `HashDeduplicator`: SHA-256 LRU (512 entries, 10-min TTL).
   - `RegexGate`: passes only messages with date/time, currency/bill, ticket/PNR, or commitment cues.
   - `IntentPreClassifier`: assigns `EVENT`, `BILL`, `TICKET`, `TASK`, `QUESTION`, or `OTHER`.
   - `PatternPiiRedactor`: masks structured tokens (`<PHONE_1>`, `<UPI_1>`, `<GSTIN_1>`, etc.), keeping `placeholderMap` strictly local.
3. `TierRouter` (`L4`) picks `ON_DEVICE` (`LocalEngine` via `LiteRT-LM`) or `CLOUD` (`GroqCloudEngine` / `GeminiCloudEngine` / `CloudEngine`) based on `privateModeOnly`, `totalRamBytes >= 7.5 GB`, `availMemBytes >= 2.2 GB`, `!lowMemoryFlag`, `modelReady`, and `thermalAllowsLocal`.
4. `CloudSchemaValidator` strictly validates JSON (`ignoreUnknownKeys = false`); any timeout, HTTP error, or invalid JSON degrades cleanly to `NeedsManualEdit`.
5. `L5` restores placeholders via `LocalUnmasker`, queries `CalendarContract.Instances` read-only for overlaps (`CalendarConflictChecker`), and applies `SafetyPolicy` (flags `"Confirm?"` if `confidence < 0.70f` and blocks payment recipients from unknown senders).
6. `FloatingPillOverlayHost` renders `FloatingPillContent` via `WindowManager` (`TYPE_APPLICATION_OVERLAY`). Tapping **`[Add]`** fires `ACTION_INSERT`; **`[Mute]`** writes to `mute_rules`; **`[Dismiss]`** logs locally. Approved captures are also indexed into the ObjectBox Vault.

### Flow B — Share-Sheet PDF / Screenshot → Summary Card
1. User shares a PDF, screenshot, or text snippet (`ACTION_SEND`) to `ShareSheetActivity`.
2. `DocumentExtractor` (`L2`) extracts text off the main thread:
   - **Digital PDFs:** `PdfBox-Android` (`PDFTextStripper`).
   - **Scanned PDFs / Screenshots:** `PdfRenderer` + on-device **ML Kit OCR v2** (Latin + Devanagari).
3. `L3` normalizes and redacts structured PII; `TierRouter` routes through `LocalEngine` (`ON_DEVICE`) or `Cloud` (never silent fallback when `privateModeOnly == true`).
4. `ShareSummaryCard` displays extracted fields, `TierBadge`, `ByteCounterView` (`0 B` in Airplane Mode), confidence badge, and one-tap reminder creation.

### Phase 4B — Local Memory Vault & Citation Q&A (ObjectBox HNSW)
1. Approved notifications and Share-Sheet captures are embedded via `HashingEmbedder` (128-dim L2-normalized word + char-trigram vectors) and stored in `ObjectBoxVaultStore` (`@HnswIndex(dimensions = 128, distanceType = VectorDistanceType.COSINE)`).
2. In the **Vault** tab (`VaultSearchScreen`), user queries search top-K bounded context (`topK <= 5`) with optional metadata filters (`EVENT`, `BILL`, `TICKET`, `TASK`).
3. `CitationQaVerifier` enforces that every `[sourceId]` cited in the answer matches a retrieved local record—stripping any fabricated IDs.

---

## Project Setup & Running

### Prerequisites
- JDK 21 (configured via `JAVA_HOME` or Gradle toolchain)
- Android SDK (`minSdk = 29`, `compileSdk = 36`, `targetSdk = 36`)
- Physical Android phone or emulator (for APK verification)

### 1. Configure `local.properties` (Never Commit)
`.gitignore` ignores `local.properties`, `.gradle/`, `build/`, and `*.apk`. Create `local.properties` in the repo root:

```properties
sdk.dir=/path/to/Android/Sdk

# Cloud provider for privacy-minimized Tier.CLOUD ("groq" | "gemini" | "generic")
CLOUD_LLM_PROVIDER=groq
CLOUD_LLM_ENDPOINT=https://api.groq.com/openai/v1/chat/completions
CLOUD_LLM_API_KEY=your_api_key_here
```

### 2. Run Pure-JVM Unit & Contract Tests (No Emulator Required)
```bash
./gradlew :core:domain:test :core:gatekeeper:test :core:platform:test :core:inference:test
```
To run the live Cloud benchmark against `eval/messages_v1.jsonl` (uses your `local.properties` key):
```bash
./gradlew :core:inference:test --tests "com.screensense.inference.LiveCloudBenchmarkTest" -DrunLiveCloudEval=true
```

### 3. Build & Install Debug APK
```bash
./gradlew :app:assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

### 4. On-Device Model (`LiteRT-LM`) Setup
- Open **ScreenSense → Settings → On-Device AI Model** and tap **Download Model** (supports Wi-Fi and mobile data via `ModelDownloadManager`, resumable with SHA-256 verification before activation), **or** push a verified `.litertlm` bundle (e.g., `Qwen3-0.6B.litertlm`) to the app's `files/models/model.litertlm`.
- Toggle **Private Mode Only (On-Device)** ON to force local inference (`0 B` network).

### 5. Debug Replay Harness (Debug Builds Only)
Trigger deterministic notifications via `adb` (compiled only under `app/src/debug/`):
```bash
adb shell am broadcast \
  -n com.screensense.app/com.screensense.app.debug.DebugReplayReceiver \
  -a com.screensense.app.DEBUG_REPLAY \
  --es pkg "com.whatsapp" \
  --es sender "Amit" \
  --es text "kal shaam 4 baje design sync"
```
Simulate memory pressure:
```bash
adb shell am send-trim-memory com.screensense.app RUNNING_LOW
```

---

## Measured Benchmarks & Status

All numbers below are from real runs on JVM and a physical **Moto G85 5G** (`Android 16`, `7.6 GB` RAM, `ZA222Z33X4`). Unmeasured long-soak entries remain `TBD` in [DESIGN.md](file:///home/puneetpathak/Documents/ScreenSense/DESIGN.md) §5:

| Metric | Measured Result |
|---|---|
| JVM Unit & Contract Suite | **29 / 29 PASS** (`:core:domain`, `:core:gatekeeper`, `:core:platform`, `:core:inference`) |
| `gate_filter_rate` (`eval/messages_v1.jsonl`, 150 msgs) | **98.67%** (`74/75` casual negatives dropped; 1 FP: `m119`) |
| `gate_recall` (`eval/messages_v1.jsonl`) | **100.00%** (`75/75` actionable kept) |
| `redaction_leak_rate` | **0** structured leaks |
| `date_resolution_accuracy` (fixed IST anchor) | **100.00%** (`10/10` fixtures) |
| Median `L3` latency | **0.4043 ms** (`p95 = 1.7970 ms`) |
| `extraction_precision` (Cloud `Groq openai/gpt-oss-20b`) | **92.31%** (`12/13` non-429 calls; `62` hit free-tier `HTTP 429`) |
| `ram_idle_unloaded` (`dumpsys meminfo`) | **85.5 MB** PSS bare (`87,598 KB`) / **68.1 MB** PSS with ObjectBox |
| `ram_warm_peak` (`LocalEngine` `Qwen3-0.6B` XNNPACK active) | **1.34 GB** PSS (`1,401,165 KB`) / **1.42 GB** RSS (`1,493,348 KB`) |
| `offline_bytes_sent` (`ON_DEVICE`) | **0 B** |
| 15-min locked-screen & 30–60 min battery soak | `TBD` (short burst delta: `+0.0 °C`, `49% -> 49%`) |

---

## Dependencies & Licenses

| Component | Library | License / Notes |
|---|---|---|
| Local LLM Runtime | `com.google.ai.edge.litertlm:litertlm-android:0.16.1` | Apache-2.0 |
| Digital PDF Extraction | `com.tom-roush:pdfbox-android:2.0.27.0` | Apache-2.0 |
| On-Device OCR | `com.google.mlkit:text-recognition` + `text-recognition-devanagari:16.0.1` | Free closed-source SDK (Google) |
| Local Vector Vault | `io.objectbox:objectbox-kotlin:5.4.2` | Runtime Apache-2.0 (`objectbox-generator` KAPT tool is GNU AGPL v3) |
| Cloud HTTP & JSON | `OkHttp 4.12.0`, `kotlinx-serialization-json 1.8.0` | Apache-2.0 |
| Persistence & Scheduling | `Room 2.8.5`, `security-crypto`, `WorkManager 2.10.0` | Apache-2.0 |

---

## Companion Docs
- [RULES.md](file:///home/puneetpathak/Documents/ScreenSense/RULES.md) — Engineering, privacy, security, and honesty guardrails
- [ARCHITECTURE.md](file:///home/puneetpathak/Documents/ScreenSense/ARCHITECTURE.md) — 7-layer architecture, Kotlin contracts, threading model, and OSS stack
- [DESIGN.md](file:///home/puneetpathak/Documents/ScreenSense/DESIGN.md) — Product flows, Google Calendar handoff model, phase plan, and benchmark spec
