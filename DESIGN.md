# ScreenSense — Technical Design & Phase-Wise Build Plan

> **Type:** Engineering Build Plan & Product Spec  
> **Companion Docs:** [README.md](./README.md) · [ARCHITECTURE.md](./ARCHITECTURE.md) · [Modes & Comparison](./docs/ScreenSense_Modes_and_Comparison.md)  
> **UI System:** Warm Paper (light) / Quiet Slate (dark) + **Sense Peek** Adaptive Icon (`app/src/main/res/`)

---

## 1. Product Definition & Constraints

- **Problem:** Actionable commitments, bills, and travel details arrive inside informal chat notifications (English + Hinglish), PDFs, and screenshots across disconnected apps.
- **Core Behavior:** Stay quiet until a signal passes deterministic filtering; extract structured data into a strict schema; surface a single tappable action with full source attribution and explicit processing tier (`On-device` vs. `Cloud`).
- **Key Engineering Constraints:**
  - Must run cleanly on mid-range Android devices (4–6 GB RAM) via privacy-minimized cloud fallback.
  - Must run fully offline on capable hardware (8 GB+ RAM with sufficient `availMem` and downloaded weights).
  - Zero silent external mutations (every write requires an explicit user tap).
  - Respect Android 15/16 OTP-redacted notifications and OEM background-execution limits.

---

## 2. Where Users See Information (Mental Model)

ScreenSense **does not replace Google Calendar** — it detects, proposes, and hands off to the user's existing apps:

1. **Floating Action Pill (immediate proposal):** Appears over the current app when a chat notification passes `L3` + `L4`. Shows title, time/amount, conflict badge, sender/app, tier badge, `[Add]`, and `[Mute]`. Nothing is saved yet.
2. **Default Calendar App — e.g., Google Calendar (source of truth for events):** After the user taps `[Add]`, `ActionExecutor` pushes the event via Android's standard `CalendarContract` (`ACTION_INSERT` / `ACTION_EDIT`). From that point on, reminders and cross-device sync live inside Google Calendar normally. ScreenSense also queries it read-only beforehand to detect time conflicts.
3. **ScreenSense History / Vault (backup log & non-calendar items):** Every approved or dismissed capture is saved locally inside ScreenSense (grouped into Events, Bills, Tickets, Tasks) with its source app and sender — useful for bills, PNR tickets, and checking *"where did that 4 PM meeting come from?"*

## 3. Core User Flows (MVP)

### Flow A — Notification → Action Pill
1. Incoming WhatsApp/SMS notification passes allowlist + OTP-redaction check (`L2`).
2. `L3` deduplicates, normalizes Hinglish/currency tokens, applies regex gate, and redacts structured PII.
3. `L4` extracts typed `Event` / `Bill` / `Ticket` / `Task` JSON (schema-validated).
4. `L5` unmasks placeholders locally, resolves relative dates against `messageTimestampMs`, checks `CalendarContract` conflicts.
5. `L1` displays `FloatingPillOverlay`:
   - Title + resolved time/amount
   - Conflict badge (if overlapping event exists)
   - Source app + sender label + tier badge (`On-device` / `Cloud`)
   - Primary tap action (opens Calendar insert/update or saves reminder) + dismiss-to-mute button.

### Flow B — Share-Sheet Document → Summary Card
1. User shares a PDF or screenshot (utility bill, GST invoice, IRCTC/flight ticket) to ScreenSense (`L2`).
2. Digital PDF text is extracted on-device via **`TomRoush/PdfBox-Android`**; scanned PDFs/screenshots use **`PdfRenderer` + ML Kit OCR v2** (Latin + Devanagari).
3. `L3` normalizes and redacts structured PII.
4. `L4` extracts typed `Bill` or `Ticket` JSON (offline on `LocalEngine` via **`google-ai-edge/LiteRT-LM`** when ready).
5. `L1` displays `ShareSummaryCard` with confidence indicator (`Confirm?` if `< 0.70f`), manual-edit fallback, and one-tap reminder creation.

### Rich One-Tap Action Surface (`ActionCommand` + `ActionPlanner`)
Each `ParsedResult` type exposes **up to 3 tappable chips** (1 primary + 2 secondary) on both `FloatingPillOverlay` and `ShareSummaryCard`, executed only on user tap via native Android intents:

| `ParsedResult` Type | Primary Button | Secondary Chips | Notes |
|---|---|---|---|
| **`Event`** | `[Add to Calendar]` | `[Set 15m Alarm]` · `[Open Maps]` *(if `location != null`)* | `CalendarContract` + `AlarmClock.ACTION_SET_ALARM` + `geo:0,0?q=` |
| **`Ticket`** *(IRCTC / Flight / Bus)* | `[Set Alarm (-2h)]` | `[Copy PNR]` · `[Share]` *(or `[Add to Calendar]`)* | 1-line summary preview: e.g. `IRCTC · PNR 2451829301 · 18 Dec 06:15` |
| **`Bill`** *(Utility / GST)* | `[Remind Due Date]` | `[Copy Amount / Ref]` · `[Share]` · `[Draft UPI]` *(strictly verified only)* | `[Draft UPI]` shown **only** with explicit VPA or user-pinned trusted contact + warning above `₹500` |
| **`Task`** | `[Add Reminder]` | `[Copy]` · `[Mark Done]` | Syncs status (`PENDING` / `DONE` / `PAID`) across Room + ObjectBox Vault |

### Vault Tracker Status (`Mark Paid` / `Mark Done`)
In the **Vault** tab, `Bill` entries show a **`Mark Paid`** toggle and `Task` entries show a **`Mark Done`** toggle (with filter chips: `Pending` / `Completed` / `All`).

## 4. Phase-Wise Build Plan

Each phase is strictly time-boxed to its dependencies. Do **not** begin Phase `N+1` until Phase `N`'s exit criteria pass.

### Phase 0 — Foundation, Contracts & Eval Harness
- **Goal:** Lock module boundaries, pure Kotlin contracts, deterministic `L3` pipeline, and the test dataset before writing any UI or LLM integration.
- **Build:**
  - Create Gradle multi-module (or strictly separated package) layout matching `ARCHITECTURE.md`.
  - Implement `L5` models (`RawSignal`, `GatedSignal`, `ParsedResult`, `ExtractionEngine`, `RelativeDateResolver`).
  - Implement `L3` pipeline (`Deduplicator`, `HinglishNormalizer`, `RegexGate`, `IntentPreClassifier`, `PatternPiiRedactor`).
  - Create `eval/messages_v1.jsonl` (start with 100–200 anonymized cases: ≥40% Hinglish/Hindi, events, bills, tickets, tasks, and casual negatives).
  - Add JVM unit test runner reporting filter rate, recall, date accuracy, and PII leak checks.
- **Do NOT build yet:** Compose overlays, `NotificationListenerService`, HTTP clients, LiteRT-LM integration.
- **Exit Criteria:**
  - `./gradlew test` passes on JVM.
  - `L3` executes `< 5 ms` median per message.
  - Baseline `gate_filter_rate` and `gate_recall` recorded from real test run.

### Phase 1 — Vertical Slice MVP (Flow A via CloudEngine)
- **Goal:** First working end-to-end build on a real Android phone using `CloudEngine`.
- **Build:**
  - `L2`: `ScreenSenseNotificationListener` (allowlist, `MessagingStyle` `EXTRA_MESSAGES`, message timestamp, Android 15/16 OTP-redaction skip).
  - `L4`: `CloudEngine` (strict JSON schema, `kotlinx.serialization` validator, timeouts, `NeedsManualEdit` fallback).
  - `L5`: `CalendarConflictChecker`, `ActionExecutor` (tap-only Calendar intent), `SafetyPolicy`.
  - `L6`: Room database (`action_history`, `mute_rules`, `audit_log`), encrypted prefs, cloud quota counter.
  - `L7`: `NetworkByteTracker` OkHttp interceptor.
  - `L1`: Minimal `FloatingPillOverlay`, `RedactedPayloadInspector`, `SettingsScreen` (allowlist, pause toggle).
- **Do NOT build yet:** `LocalEngine`, PDF/OCR share sheet, embeddings, voice, biometrics.
- **Exit Criteria:**
  - Live WhatsApp/test notification → pill → conflict badge → Calendar intent works on physical device.
  - Redacted payload preview matches exact HTTP body sent over the wire.
  - Invalid/timed-out API responses cleanly show `NeedsManualEdit` (zero crashes).
  - `eval/messages_v1.jsonl` benchmarked against `CloudEngine` (precision, recall, p50/p95 latency logged).

### Phase 2 — Offline Share-Sheet Parser & Local Inference (Flow B + LocalEngine)
- **Goal:** True on-device capability with verified offline execution and lifecycle-safe memory management.
- **Build:**
  - `L2`: `ShareSheetReceiver`, digital PDF extraction (**`TomRoush/PdfBox-Android`**), scanned PDF/screenshot OCR (ML Kit v2 Latin + Devanagari).
  - `L4`: `LocalEngine` (**`google-ai-edge/LiteRT-LM`**, reference patterns from **`google-ai-edge/gallery`**; fallback option: `llama.cpp` wrapper), single-threaded dispatcher, GPU/NPU → CPU fallback, capped context window, idle `release()`, `TierRouter` (`PRIVATE_MODE_ONLY`, `totalRam`, `availMem`, `lowMemoryFlag`, `modelReady`, thermal check).
  - `L7`: `ModelDownloadManager` (`WorkManager`, resumable Wi-Fi/mobile download, SHA-256 check), `MemoryAndThermalMonitor` (`onTrimMemory` + `OnThermalStatusChangedListener`).
  - `L1`: `ShareSummaryCard`, `TierBadge` (`On-device` / `Cloud`), `ModelDownloadCard`, `ByteCounterView`.
- **Do NOT build yet:** Voice tile, vector DB/RAG, smart replies.
- **Exit Criteria:**
  - Share a PDF bill/ticket and screenshot in **Airplane Mode** → valid summary card → reminder created, `NetworkByteTracker` logs **`0 B`**.
  - `onTrimMemory(TRIM_MEMORY_RUNNING_LOW)` demonstrably releases native model memory without crash.
  - `LocalEngine` benchmarked against `eval/messages_v1.jsonl` (same set as Phase 1 for apples-to-apples comparison).

### Phase 3 — Local Action Pill, Hardening & Profiling
- **Goal:** Bring Flow A onto `LocalEngine` for capable phones, tune power/thermals, and harden against real-world Android failure modes.
- **Build:**
  - Route `Flow A` through `TierRouter` → `LocalEngine` (with `Instant Assist` opt-in warm timer `45–60 s` vs. default `On-Demand`).
  - OEM onboarding flow for battery-optimization exemption & autostart (tested on target device skin, e.g., Funtouch/OriginOS).
  - Prompt-injection & spoofed-sender test suite (malicious chat strings attempting fake UPI/bill pills).
  - Debug notification replay harness for deterministic regression testing.
  - Full profiling pass (separate unloaded idle vs. warm-session RAM, cold vs. warm latency, 1-hr battery & thermal delta).
- **Exit Criteria:**
  - 15-minute locked-screen listener survival verified on physical hardware.
  - Zero crashes across repeated notification bursts + Airplane Mode toggles + low-memory pressure simulation.
  - Engineering benchmark table populated with measured values (no placeholders).

### Completed Baseline (Phases 0–3, 4B & 5–9)
Phases 0–3, 4B (ObjectBox HNSW Vault + `CitationQaVerifier`), and **Phases 5–9** (`ActionCommand` / `ActionPlanner`, `Copy` / `Share`, `SetAlarm`, `OpenMaps`, Vault `Mark Paid` / `Mark Done`, and Verified One-Tap UPI Draft with `ACTION_PICK` Contact Import) are **implemented and tested** (`50/50` JVM tests PASS). Remaining unbuilt backlog items from Phase 4: `4A` (Voice Quick Tile), `4C` (Quick-Facts Smart Replies), `4D` (Additional Indian Languages).

---

### Phase 5 — `ActionCommand` Contract + `CopyText` + `ShareSummary`
- **Modules:** `:core:domain` (`ActionCommand`, `ActionPlanner`), `:app` (`AndroidActionExecutor`), `:feature:ui` (`FloatingPillContent`, `ShareSummaryCard`).
- **Technical spec:**
  - Define sealed interface `ActionCommand` (`AddCalendarEvent`, `SetAlarm`, `CopyText`, `OpenMaps`, `ShareSummary`, `OpenUpiDraft`) with **zero Android imports** in `:core:domain`.
  - Implement pure-Kotlin `ActionPlanner.plan(result: ParsedResult): List<ActionCommand>` enforcing `size <= 3` (1 primary + up to 2 secondary).
  - `Ticket`: `CopyText(label = "Copy PNR", value = pnr)` + `ShareSummary` + 1-line header (`"<provider> · PNR <pnr> · <dd MMM HH:mm>"`).
  - `Bill`: `CopyText(label = "Copy Amount", ...)` / `Copy Ref ID` + `ShareSummary`.
  - `AndroidActionExecutor`: `ClipboardManager.setPrimaryClip(ClipData.newPlainText(...))`; on `Build.VERSION.SDK_INT >= 33` set `PersistableBundle().putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)` when `sensitive == true`. `ShareSummary` uses `Intent.createChooser(Intent(ACTION_SEND).setType("text/plain"), ...)`.
- **Exit Criteria:** JVM tests verify `<= 3` commands per type and formatted summary text; device test confirms clipboard copy + chooser sheet + clean fallback when `pnr`/`referenceId` is null.

### Phase 6 — `SetAlarm` (Urgent Departure & Meeting Alarms)
- **Modules:** `:core:domain` (`ActionPlanner`, time math), `:app` (`AndroidManifest.xml`, `AndroidActionExecutor`).
- **Technical spec:**
  - Add normal permission `<uses-permission android:name="com.android.alarm.permission.SET_ALARM" />` (no runtime prompt).
  - `Ticket` with `departureEpochMs != null`: default alarm offset **`-2 hours`** (`-120 min`).
  - `Event` with `startEpochMs != null`: secondary alarm offset **`-15 minutes`**.
  - Convert epoch millis to local `HOUR` / `MINUTES` using `ZoneId.of("Asia/Kolkata")` (handles midnight wrap cleanly: e.g., `00:30` departure → `22:30` previous day; omit alarm chip if computed alarm time is already in the past relative to `nowMs`).
  - Fire `Intent(AlarmClock.ACTION_SET_ALARM)` with `EXTRA_HOUR`, `EXTRA_MINUTES`, `EXTRA_MESSAGE`, `EXTRA_SKIP_UI = false` (always let user verify inside Clock app). Handle `ActivityNotFoundException` gracefully with snackbar/toast.
- **Exit Criteria:** JVM tests cover `-2h`, `-15m`, midnight wrap, and past-time suppression; device test opens Clock app pre-filled with exact hour/minute/label.

### Phase 7 — `OpenMaps` (Venue / Meeting Location)
- **Modules:** `:core:domain` (`ActionPlanner`), `:app` (`AndroidActionExecutor`), `:feature:ui`.
- **Technical spec:**
  - Emit `ActionCommand.OpenMaps(query = location.trim())` **only** when `Event.location` is non-null and non-blank.
  - Build URI using `Uri.parse("geo:0,0?q=" + Uri.encode(query))` with `Intent(ACTION_VIEW, uri)`.
  - Verify handler availability (`try { startActivity(...) } catch (ActivityNotFoundException)`) and fall back cleanly to copying the address string if no Maps app is installed.
- **Exit Criteria:** JVM test confirms `OpenMaps` omitted for `null`/`"   "` and present for valid locations; device test launches Google Maps search pin for a real address string.

### Phase 8 — Vault `Mark Paid` / `Mark Done` Tracker
- **Modules:** `:core:data` (Room schema + migration, `ObjectBoxVaultStore`), `:core:domain` (status enum), `:feature:ui` (`VaultSearchScreen`).
- **Technical spec:**
  - Add enum `CaptureStatus { PENDING, DONE, PAID }` in `:core:domain`.
  - Room migration on `action_history`: add `status TEXT NOT NULL DEFAULT 'PENDING'` and `completedAtMs INTEGER NULL` (increment DB version + explicit `Migration(v, v+1)` — no destructive fallback!).
  - ObjectBox entity update: add `status: String = "PENDING"` and `completedAtMs: Long = 0L` synced by `sourceId`/`historyId` when user toggles status.
  - UI in `VaultSearchScreen`: show `Mark Paid` toggle on `BILL` cards and `Mark Done` toggle on `TASK` cards, plus filter chips: `Pending` | `Completed` | `All`.
- **Exit Criteria:** Migration test preserves existing rows as `PENDING`; toggling `Mark Paid` / `Mark Done` persists across process kill + app restart and updates filter chip lists immediately.

### Phase 9 — Verified One-Tap UPI Draft (`OpenUpiDraft`)
- **Modules:** `:core:domain` (`SafetyPolicy`, VPA validator, `ActionPlanner`), `:core:data` (Room `trusted_upi_contacts` + migration), `:app` (`AndroidActionExecutor`), `:feature:ui` (Settings pinning UI + confirm dialog).
- **Technical spec:**
  - Room migration adding `trusted_upi_contacts (id PK, senderLabel TEXT, sourcePackage TEXT, displayName TEXT, phoneNumber TEXT, vpa TEXT, verifiedAtMs INTEGER)` with **explicit unique index on `(sourcePackage, senderLabel)`** — user opt-in via Android's zero-permission **`Intent.ACTION_PICK`** system contact picker (`ContactsContract.CommonDataKinds.Phone.CONTENT_URI`), **zero `READ_CONTACTS` permission / display-name guessing**.
  - Strict VPA regex: `^[a-zA-Z0-9._-]{2,256}@[a-zA-Z]{2,64}$`; Indian 10-digit phone normalization (`^[6-9][0-9]{9}$`).
  - `SafetyPolicy` gate: emit `OpenUpiDraft` **only** when `(a) explicit valid VPA extracted from non-blocked sender` **or** `(b) (sourcePackage, senderLabel) matches a row in trusted_upi_contacts`. Block unknown senders completely and emit warning badge if message contains urgency/scam cues (`"urgent"`, `"immediately"`, `"block"`).
  - Amount guard: amounts `> 500.0` INR (configurable) require an **extra confirmation dialog** showing full recipient VPA/masked phone, sender name, source app, and amount before launching the intent.
  - Dual execution path: if `vpa != null`, launch `upi://pay?pa=<encodedVpa>&pn=<encodedName>&am=<2-decimal-amt>&cu=INR&tn=<encodedNote>`; if `vpa == null && phoneNumber != null`, copy the 10-digit number (`EXTRA_IS_SENSITIVE`), show amount toast, and open the UPI app cleanly (never guess `@ybl`/`@upi`).
  - Never automate clicks, overlay UPI screens, or read/store UPI PINs.
- **Exit Criteria:** Unit tests cover valid/invalid VPA, unknown sender block, pinned trusted contact allow, scam-cue warning flag, and `> ₹500` confirm gate; device test verifies pre-filled handoff stops cleanly at the UPI app's own confirmation/PIN screen.

### Phase 4 — Post-MVP Expansion (Remaining Backlog: 4A, 4C, 4D)
- **4A — Voice Quick Tile:** `TileService` + **`k2-fsa/sherpa-onnx`** AARs (reference: `loyality7/speech-to-speech-mobile`) using sequential baton-pass (`STT → release → LLM → release → Embed → release`) to bound peak RAM.
- **4B — Local Memory Vault & Citation Q&A *(Completed)*:** **`objectbox/objectbox-kotlin`** (`@HnswIndex` 128-dim cosine), metadata filters, top-K bounded context with required `sourceId` citations (`CitationQaVerifier`).
- **4C — Quick-Facts Smart Replies:** Biometric-gated (`BiometricPrompt`) encrypted vault for saved UPI ID/address with `ClipDescription.EXTRA_IS_SENSITIVE` + auto-clear timer (`30–60 s`).
- **4D — Additional Indian Languages:** Expanded normalization & eval sets beyond English/Hinglish/Devanagari.

---

## 5. Benchmark & Telemetry Spec

Maintain this table in-repo as real runs complete. Never mix targets with measured values.

| Metric | How Measured | Target (Pre-Build) | Phase 1 (Cloud) | Phase 2/3 (Local) |
|---|---|---|---|---|
| `gate_filter_rate` | JVM eval (`eval/messages_v1.jsonl`, 150 msgs) | ~90% casual dropped | `98.67%` (`74/75`) | `98.67%` (`74/75`) |
| `gate_recall` | JVM eval (actionable kept / total) | ≥ 92% | `100.00%` (`75/75`) | `100.00%` (`75/75`) |
| `extraction_precision` | End-to-end eval (valid action / shown) | ≥ 90% | `92.31%` (`12/13` non-429 Groq `gpt-oss-20b`; `62` hit free-tier `HTTP 429`) | TBD (Qwen3-0.6B full 75-msg run pending) |
| `redaction_leak_rate` | Regex check for unmasked IDs in `redactedText` | 0 structured leaks | `0` structured leaks | `0` structured leaks |
| `latency_p50 / p95` | Monotonic timer around `extract()` (L3 median: `0.4698 ms`, p95: `1.5680 ms`) | Cloud < 1.5 s / Local < 2.0 s | `1667 ms` single device call; `166 ms / 977 ms` batch (`n=75`, incl. 429s) | Cold load `4808 ms`, burst total `37214 ms` (`Qwen3-0.6B` CPU XNNPACK under memory pressure) |
| `ram_idle_unloaded` | `dumpsys meminfo` (`L2`+`L3`+UI on physical Android 16 device) | < 90 MB | `85.5 MB` (`87,598 KB` PSS bare) / `118.1 MB` (`120,977 KB` MainActivity) | `85.5 MB` (`87,598 KB` PSS bare) / `68.1 MB` w/ ObjectBox |
| `ram_warm_peak` | `dumpsys meminfo` (`LocalEngine` active on physical Android 16 device) | Profile & bound | N/A | `1.34 GB` (`1,401,165 KB` PSS) / `1.42 GB` (`1,493,348 KB` RSS) |
| `battery_temp_delta` | `dumpsys battery` before/after 20-msg burst (short run) | Profile & bound | `+0.0 °C` (`31.7 °C -> 31.7 °C`, 49% -> 49% over burst) | 30–60 min active soak: TBD |
| `offline_bytes_sent` | `NetworkByteTracker` + `ShareSheetActivity` | `0 B` | N/A | `0 B` (`AuditLogEntity` `ON_DEVICE` path) |

---

## 6. UX Error & Edge-Case Matrix

| Condition | Expected UI / System Behavior |
|---|---|
| Confidence `< 0.70f` | Show `"Confirm?"` pill styling; never highlight as ready-to-save. |
| Invalid JSON / schema mismatch | Show `NeedsManualEdit` card pre-filled with source text. |
| `LocalEngine` OOM / load failure | Call `release()`; show manual card; ask before falling back to `CloudEngine`. |
| `CloudEngine` timeout / offline | Try `LocalEngine` if `modelReady`; otherwise queue locally and show manual card. |
| OS-redacted OTP notification | Drop silently in `L2`; log counter only (never store content). |
| Repeated wrong pill from sender | User taps `Mute` → write `mute_rules` entry in `L6`. |
| Thermal status ≥ `SEVERE` | Force `On-Demand` mode; pause non-urgent background work. |
