<div align="center">

<img src="./docs/assets/hero-banner.jpg" alt="ScreenSense — Offline-First Hinglish AI Assistant for Android" width="100%" />

# ScreenSense

**Your Android notices what you'd miss — quietly, accurately, and with honest privacy.**

*An offline-first, multi-layered Android assistant that turns informal English / Hinglish chat notifications and shared PDFs or screenshots into one-tap, human-confirmed actions — without replacing Google Calendar.*

<p>
  <img alt="Platform" src="https://img.shields.io/badge/Platform-Android_10%E2%80%9316_(SDK_29%E2%80%9336)-34D399?style=flat-square&logo=android&logoColor=white" />
  <img alt="Language" src="https://img.shields.io/badge/Kotlin-Coroutines_%7C_Compose-7F52FF?style=flat-square&logo=kotlin&logoColor=white" />
  <img alt="On-Device AI" src="https://img.shields.io/badge/On--Device-LiteRT--LM_(0_B_Offline)-22D3EE?style=flat-square" />
  <img alt="Tests" src="https://img.shields.io/badge/JVM_Tests-50%2F50_PASS-10B981?style=flat-square" />
  <img alt="Gate Recall" src="https://img.shields.io/badge/Gate_Recall-100%25_(75%2F75)-0EA5E9?style=flat-square" />
  <img alt="PII Leaks" src="https://img.shields.io/badge/Structured_PII_Leaks-0-10B981?style=flat-square" />
</p>

**[At a Glance](#-at-a-glance) · [Core Flows](#-core-flows) · [Architecture](#-7-layer-architecture) · [Benchmarks](#-measured-proof) · [Privacy & Safety](#-privacy--safety-by-design) · [Verify It Yourself](#-verify-it-yourself)**

</div>

---

## 🎯 At a Glance

| Question | Answer |
|---|---|
| **Problem** | Important commitments, bills, and tickets are buried inside Hinglish WhatsApp chats (*"kal shaam 4 baje design sync"*), forwarded GST PDFs, and IRCTC screenshots — no quiet Android app catches them across apps. |
| **Who has it** | Indian freelancers, small-business owners, and working professionals who run daily work, bills, and travel on WhatsApp and UPI. |
| **What it does** | Stays silent until something actionable arrives, extracts structured data into a strict schema, checks Google Calendar for conflicts, and surfaces **one tappable Floating Action Pill** (`Add to Calendar`, `Set Alarm`, `Copy PNR/Amount`, `Open Maps`, `Share`, or strictly verified `UPI Draft`). |
| **Where info lives** | **Google Calendar** (`CalendarContract`) remains the source of truth for events. Bills, tickets, tasks, and history live locally inside ScreenSense's **ObjectBox HNSW Memory Vault** with `Mark Paid` / `Mark Done` tracking and cited Q&A. |
| **Why it needs the phone** | Built natively on Android using `NotificationListenerService` (`MessagingStyle` + OTP skip), Share Sheet + `PdfBox-Android` + ML Kit OCR v2 (Latin & Devanagari), `CalendarContract`, `AlarmClock`, `LiteRT-LM` on-device inference (`0 B` offline), `onTrimMemory`, and thermal throttling. |
| **Why it's different** | Unlike SMS-only apps (Truecaller/Axio) or OS-locked assistants (Pixel/Samsung), ScreenSense handles **informal Hinglish chats + forwarded PDFs + honest `On-device` vs `Cloud` transparency** on everyday and flagship Android phones alike. |

---

## 🔄 Core Flows

<p align="center">
  <img src="./docs/assets/flows.svg" alt="ScreenSense Core Flows — Action Pill, Share-Sheet Parser, and Vault Q&A" width="100%" />
</p>

### Rich One-Tap Actions (Zero Silent Mutations)
Every extracted item surfaces **at most 3 clean action chips** — nothing writes to Calendar, Clock, Maps, Clipboard, or UPI without an explicit user tap:

| Type | Primary Action | Secondary Actions |
|---|---|---|
| **`Event`** | `[Add to Calendar]` *(conflict-checked)* | `[Set 15m Alarm]` · `[Open Maps]` *(when venue present)* |
| **`Ticket`** *(IRCTC / Flight / Bus)* | `[Set -2h Alarm]` *(midnight-safe)* | `[Copy PNR]` · `[Share Summary]` |
| **`Bill`** *(Utility / GST Invoice)* | `[Remind Due Date]` | `[Copy Amount / Ref]` · `[Share]` · `[Verified UPI Draft]` *(pinned/explicit VPA only)* |
| **`Task`** | `[Add Reminder]` | `[Copy]` · `[Mark Done]` *(synced in Room + ObjectBox Vault)* |

### 💸 Verified One-Tap UPI Draft (Zero-Permission & Scam-Guarded)
When a **pinned trusted contact** (or a non-blocked sender sharing an explicit UPI ID) texts *"send me 500 rupees"*, ScreenSense offers a safe payment handoff — **without** touching UPI PINs, scraping contacts, or risking blind transfers:

1. **Easy setup, zero `READ_CONTACTS`:** Add trusted contacts via Android's native **`ACTION_PICK`** system picker (grants temporary access to **one** chosen contact only).
2. **Dual handoff path:**
   - **UPI ID (`vpa`) saved** → opens your UPI app pre-filled via `upi://pay?pa=<vpa>&pn=<name>&am=<amt>&cu=INR`.
   - **Phone number only** → copies the 10-digit number (`EXTRA_IS_SENSITIVE` on API 33+), shows the amount toast, and opens your UPI app cleanly *(never guesses `@ybl`/`@upi` handles)*.
3. **Hard safety guardrails:** Strict VPA regex · **no Pay button for unknown senders** · scam/urgency warning badge · **extra confirmation dialog above `₹500`** · user always checks the official banking name and enters their UPI PIN inside the UPI app.

---

## 🏗 7-Layer Architecture

Strict downward dependencies across **8 Gradle modules** (`:app`, `:feature:ui`, `:core:capture`, `:core:gatekeeper`, `:core:inference`, `:core:domain`, `:core:data`, `:core:platform`):

<p align="center">
  <img src="./docs/assets/architecture.svg" alt="ScreenSense 7-Layer Architecture Diagram" width="100%" />
</p>

### Hybrid `TierRouter` Decision Flow

```mermaid
flowchart LR
    A["GatedSignal\n(redactedText)"] --> B{"privateModeOnly\n== true?"}
    B -- Yes --> L["LocalEngine\n(LiteRT-LM · 0 B)"]
    B -- No --> C{"RAM >= 7.5 GB &\navailMem >= 2.2 GB &\nmodelReady & cool?"}
    C -- Yes --> L
    C -- No --> CL["CloudEngine\n(Groq / Gemini)"]
    L -- "OOM / error" --> M["release() → NeedsManualEdit\n(Ask before Cloud)"]
    CL -- "429 / timeout / bad JSON" --> F{"modelReady &\ncool?"}
    F -- Yes --> L
    F -- No --> M2["NeedsManualEdit\n(never guess)"]
```

| Concurrency Rule | Implementation |
|---|---|
| `L2` Notification callback | Non-blocking `Channel(32, DROP_OLDEST)` → `Dispatchers.Default` |
| `L3` Gatekeeper & Redactor | Pure Kotlin JVM — **`0.47 ms`** median per message |
| `L4` `LocalEngine` (`LiteRT-LM`) | Single-threaded (`limitedParallelism(1)`), `maxNumTokens` capped (`1024..2048`), GPU → CPU fallback |
| `L4` `CloudEngine` / `L6` Storage | `Dispatchers.IO` (`3 s` connect / `6 s` read timeout; Room + ObjectBox off main thread) |

---

## 📊 Measured Proof

All numbers below are from a fresh JVM eval run (`eval/messages_v1.jsonl`, **150 messages**, **42.7% Hinglish/Hindi**) and a physical **Android 16 device (7.6 GB RAM)**.

<p align="center">
  <img src="./docs/assets/benchmarks.svg" alt="ScreenSense Measured Benchmarks" width="100%" />
</p>

| Metric | Measured Result | Notes |
|---|---|---|
| **JVM Unit & Contract Tests** | **50 / 50 PASS** | `1` skipped (opt-in live cloud test); `0` failures/errors |
| **Gate Filter Rate** (75 negatives) | **98.67%** (`74/75`) | Casual chatter dropped before any LLM (`1` FP: `m119`) |
| **Gate Recall** (75 actionable) | **100.00%** (`75/75`) | Zero actionable items dropped |
| **Structured PII Leaks** | **0** | Tested across `PHONE`, `EMAIL`, `UPI`, `GSTIN`, `PAN`, `IFSC`, `ACCT`, `PIN` |
| **IST Date Resolution** | **100.00%** (`10/10`) | Anchored to original `messageTimestampMs` |
| **`L3` Gatekeeper Latency** | **0.4698 ms** median | `p95 = 1.5680 ms` |
| **Cloud Precision** | **92.31%** (`12/13`) | Groq `openai/gpt-oss-20b` (`62` hit free-tier `HTTP 429`) |
| **Local Precision (`Qwen3-0.6B`)** | `TBD` | Full 75-msg run pending |
| **Idle RAM (unloaded PSS)** | **68.1 MB** (w/ ObjectBox) / **85.5 MB** (bare) | `118.1 MB` `MainActivity` active UI |
| **Warm Peak RAM (`LocalEngine`)** | **1.34 GB** PSS / **1.42 GB** RSS | `On-Demand` mode releases immediately after inference |
| **Offline Network Bytes** | **`0 B`** | Verified in `AuditLogEntity` on `ON_DEVICE` path |
| **Battery / Thermal Soak (30–60 min)** | `TBD` | Short 20-msg burst: `+0.0 °C` (`49% → 49%`) |

---

## 🔒 Privacy & Safety by Design

| Data | `ON_DEVICE` (`Private Mode`) | `CLOUD` (`Privacy-Minimized`) |
|---|---|---|
| Raw chat / PDF text | Stays on device | Stays on device |
| Structured IDs (`placeholderMap`) | Stays on device | **Never sent** |
| Single gated `redactedText` | Never leaves | Sent for extraction only |
| Full threads, Banking/UPI apps, OTP alerts | Excluded in `L2` | **Never sent** |
| Outbound bytes (`NetworkByteTracker`) | **`0 B`** | Logged & inspectable in **Inspector** |

- **No silent privacy downgrades:** `Private Mode Only` never falls back to Cloud; `LocalEngine` OOM calls `release()` and asks first.
- **No blind contact scraping or UPI guessing:** Trusted UPI contacts use Android's zero-permission **`ACTION_PICK`** system contact picker (`READ_CONTACTS` is **not** requested), strict VPA validation, scam-cue warnings, and an extra confirmation dialog above **`₹500`**.
- **Honest redaction claim:** Structured tokens are masked with regex; unstructured person names cannot be reliably masked by regex alone, so the Cloud tier is **never** called *"private"*.

---

## ⚡ Verify It Yourself

### 1. Run the JVM Test & Eval Suite (no emulator needed)
```bash
./gradlew :core:domain:test :core:gatekeeper:test :core:platform:test :core:inference:test
```
> Expected: **`50 / 50` PASS**, `gate_filter_rate: 98.67%`, `gate_recall: 100.00%`, `redaction_leak_count: 0`.

### 2. Configure `local.properties` *(git-ignored — optional for Cloud tier)*
```properties
sdk.dir=/path/to/Android/Sdk
CLOUD_LLM_PROVIDER=groq
CLOUD_LLM_ENDPOINT=https://api.groq.com/openai/v1/chat/completions
CLOUD_LLM_API_KEY=your_api_key_here
```

### 3. Build & Install Debug APK
```bash
./gradlew :app:assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

### 4. Replay a Hinglish Message & Check Memory *(Debug Build)*
```bash
adb shell am broadcast \
  -n com.screensense.app/com.screensense.app.debug.DebugReplayReceiver \
  -a com.screensense.app.DEBUG_REPLAY \
  --es pkg "com.whatsapp" --es sender "Amit" --es text "kal shaam 4 baje design sync"

adb shell dumpsys meminfo com.screensense.app
```

---

## 📦 Key Open-Source Dependencies

| Component | Library | License |
|---|---|---|
| On-Device LLM | `com.google.ai.edge.litertlm:litertlm-android:0.16.1` | Apache-2.0 |
| Digital PDF Parsing | `com.tom-roush:pdfbox-android:2.0.27.0` | Apache-2.0 |
| On-Device OCR | Google ML Kit Text Recognition v2 (Latin & Devanagari) | Free closed-source SDK |
| Local Vector Vault | `io.objectbox:objectbox-kotlin:5.4.2` | Runtime Apache-2.0 (`objectbox-generator` KAPT tool is AGPL v3) |
| Cloud HTTP / JSON / Jobs | `OkHttp 4.12.0`, `kotlinx-serialization 1.8.0`, `Room 2.8.5`, `WorkManager 2.10.0` | Apache-2.0 |

---

## 📚 Documentation

- **[ARCHITECTURE.md](./ARCHITECTURE.md)** — Full 7-layer module boundaries, Kotlin contracts, and threading model
- **[DESIGN.md](./DESIGN.md)** — Product flows, Google Calendar handoff, and feature specifications
- **[Modes & Comparison](./docs/ScreenSense_Modes_and_Comparison.md)** — Detailed operating modes and comparison vs. existing apps
- **[Manual Test Guide](./docs/ScreenSense_Manual_Test_Guide.md)** — Step-by-step physical device QA checklist
