# ScreenSense — Operating Modes & Comparison vs. Other Apps

> **Companion Docs:** [README.md](../README.md) · [ARCHITECTURE.md](../ARCHITECTURE.md) · [DESIGN.md](../DESIGN.md) · [RULES.md](../RULES.md)

ScreenSense is an Android assistant built around one core rule: **detect actionable commitments from informal chats, PDFs, and screenshots — then let the user tap once to hand off to Google Calendar or save locally.** It never replaces your calendar, never writes silently without a tap, and never hides what data leaves your phone.

---

## 1. What ScreenSense Does in Each Mode

ScreenSense adapts across **four orthogonal dimensions**: Inference Tier (`TierRouter`), Power Lifecycle (`PowerMode`), Input Flow (`Flow A` / `Flow B` / `Vault`), and Safety Controls (`Pause` / `Mute` / `OTP & Banking Skip`).

### A. Inference & Privacy Modes (`TierRouter`)

| Mode | Trigger / Condition | What Happens Internally | Network Data Sent | Failure / Fallback Behavior |
|---|---|---|---|---|
| **Auto / Adaptive Mode** *(Default: `privateModeOnly = false`)* | `TierRouter.selectEngine()` evaluates device headroom on each request | Chooses **`ON_DEVICE`** only if all 5 hold: `totalRamBytes >= 7.5 GB`, `availMemBytes >= 2.2 GB`, `!lowMemoryFlag`, `modelReady == true`, and `thermalAllowsLocal == true`. Otherwise routes to **`CLOUD`**. | `0 B` when `ON_DEVICE`; single-message `redactedText` + `intentHint` + `messageTimestampMs` + `Asia/Kolkata` when `CLOUD` | If `CLOUD` fails and `modelReady && thermalAllowsLocal`, tries `LocalEngine`. If `ON_DEVICE` OOMs/fails, calls `release()`, shows `NeedsManualEdit`, and **asks** before trying Cloud. |
| **Private Mode Only** *(`privateModeOnly = true`)* | User toggles **Private Mode Only (On-Device)** ON in Settings | Forces **`Tier.ON_DEVICE`** (`LocalEngine` via `LiteRT-LM`) regardless of RAM headroom. Ideal for Airplane Mode and sensitive documents. | **`0 B` guaranteed** (`NetworkByteTracker` logs `0 B`; `AuditLogEntity` records `ON_DEVICE · 0 B`) | **No silent privacy downgrade:** on `LocalEngine` OOM or missing weights, calls `release()` and returns `NeedsManualEdit` (`Try Cloud` is never called silently). |
| **Cloud Mode — Privacy-Minimized** *(`Tier.CLOUD`)* | Selected automatically on 4–6 GB devices, when `availMem < 2.2 GB`, or before model download | Runs `GroqCloudEngine` (`openai/gpt-oss-20b`), `GeminiCloudEngine`, or generic `CloudEngine` over HTTPS (`3 s` connect / `6 s` read timeout). **Never labeled "private."** | Only `GatedSignal.redactedText` for **one** gated message (`<PHONE_n>`, `<UPI_n>`, `<GSTIN_n>`, `<PAN_n>`, `<IFSC_n>`, `<EMAIL_n>`, `<ACCT_n>`, `<PIN_n>` masked best-effort). Never sends full threads, raw PDFs, or `placeholderMap`. | Any HTTP error, rate limit (`429`), timeout, or invalid JSON degrades cleanly to `NeedsManualEdit`. Exact wire body & byte count are inspectable in **Inspector**. |
| **On-Device Mode** *(`Tier.ON_DEVICE`)* | Selected by `TierRouter` when headroom is green or `Private Mode Only` is ON | Runs `LocalEngine` on a dedicated single-threaded dispatcher (`limitedParallelism(1)`), tries `Backend.GPU()` → falls back to `Backend.CPU()` (XNNPACK), caps `maxNumTokens` (`1024..2048`), uses schema-narrowed prompts + deterministic Kotlin rescue for PNRs, INR amounts, and relative dates. | **`0 B`** | Releases native memory cleanly on cancellation, OOM, or `onTrimMemory(RUNNING_LOW)`. |

> **Important honesty note:** `L3` PII masking (`PatternPiiRedactor`) is **best-effort pattern redaction** for structured tokens. Unstructured person names and nicknames cannot be reliably redacted by regex—use **Private Mode Only** when even names must stay offline.

---

### B. Power & Session Lifecycle Modes (`PowerMode` + `LocalSessionManager`)

| Mode | Default? | Behavior | Thermal / Memory Guard | Best For |
|---|---|---|---|---|
| **On-Demand** *(`PowerMode.ON_DEMAND`)* | **Yes** | Loads `LocalEngine`, extracts one item, and calls `release()` **immediately** afterward. Keeps idle RAM at `~68–86 MB` PSS. | Minimal RAM & battery impact | Everyday use; 6–8 GB phones sharing RAM with other apps |
| **Instant Assist** *(`PowerMode.INSTANT_ASSIST`)* | Opt-in toggle | Keeps `LocalEngine` warm for a **50 s idle timer** (`45–60 s` spec) so back-to-back messages skip the ~4.8 s cold load (`ram_warm_peak` ~`1.34 GB` PSS on Moto G85 5G with `Qwen3-0.6B`). | **Auto-downgrades to `ON_DEMAND`** whenever `ThermalStatus >= MODERATE` or `onTrimMemory(RUNNING_LOW)` fires | Rapid multi-message bursts or consecutive document shares |

---

### C. Capture, Document & Memory Modes

1. **Flow A — Chat Notification → Floating Action Pill:**
   - **What it does:** `ScreenSenseNotificationListener` extracts `MessagingStyle` (`EXTRA_MESSAGES`) with original message timestamps, passes `L3 GatekeeperPipeline` (`< 0.5 ms` median; drops casual chatter like `ok`/`theek hai`), runs `TierRouter`, unmasks placeholders locally, checks Google Calendar read-only (`CalendarContract.Instances`) for overlaps, and pops up `FloatingPillContent`.
   - **User control:** Shows app name, sender, tier badge (`On-device` or `Cloud (privacy-minimized)`), conflict badge, `"Confirm?"` warning when `confidence < 0.70f` or unknown-sender payment recipient is blocked, plus `[Add]`, `[Mute]`, and `[Dismiss]`.
2. **Flow B — Share-Sheet Document → Summary Card (`ShareSheetActivity`):**
   - **What it does:** Accepts shared PDFs, screenshots/images, or text (`ACTION_SEND`). Digital PDFs use **`PdfBox-Android`** off the main thread; scanned PDFs and screenshots use `PdfRenderer` + on-device **ML Kit OCR v2** (Latin + Devanagari).
   - **Output:** Renders `ShareSummaryCard` with `TierBadge`, `ByteCounterView` (`0 B` offline), extraction method (`PDFBOX`, `MLKIT_OCR`, `PDF_RENDERER_MLKIT_OCR`), parsed Bill/Ticket/Event/Task fields, and tap-only reminder creation.
3. **Phase 4B — Local Memory Vault & Citation Q&A (`Vault` tab):**
   - **What it does:** Approved Flow A items and Share-Sheet captures are embedded locally via `HashingEmbedder` (128-dim L2-normalized vectors) and indexed in **`ObjectBoxVaultStore`** (`@HnswIndex` cosine vector search, separate from Room).
   - **Output:** Queries search top-K bounded records with category filters (`All`, `Events`, `Bills`, `Tickets`, `Tasks`), and `CitationQaVerifier` ensures every `[sourceId]` cited in the answer belongs to a retrieved local document—zero fabricated sources.
4. **Safety & Suppression Modes:**
   - **Global Pause:** Stops processing all notifications immediately (`EncryptedSettingsStore`).
   - **Allowlist & Banking Exclusion:** Only allowlisted chat apps are read; Google Pay, PhonePe, Paytm, BHIM, and bank apps are excluded by default.
   - **OTP-Redaction Skip:** Android 15/16 OS-redacted or sensitive OTP notifications are dropped in `L2` without attempting reconstruction.
   - **Per-Sender Mute:** Tapping `[Mute]` writes a `mute_rules` row in Room so future notifications from that sender/app are silently skipped.

---

## 2. ScreenSense vs. Other Apps

### At-a-Glance Comparison

| Capability | **ScreenSense** | **Google Calendar / Standard Calendars** | **Cloud AI Chat Apps** *(ChatGPT / Gemini / Perplexity)* | **OCR / PDF Scanners** *(Adobe Scan / Lens)* | **Local LLM Apps** *(PocketPal / AI Edge Gallery)* | **Automation / Notification Apps** *(Tasker / Notification History)* |
|---|---|---|---|---|---|---|
| **Passive WhatsApp / Telegram / SMS capture** | **Yes** (`MessagingStyle` + original timestamp) | No (email/manual only) | No (manual copy-paste) | No | No | Partial (raw text only, no Hinglish/AI semantics) |
| **Understands Hinglish & IST relative dates** (`kal shaam 4 baje`, `parso`) | **Yes** (`HinglishNormalizer` + `RelativeDateResolver` + few-shot) | No | Partial (cloud-only, no message anchor) | No | Model-dependent (no deterministic date anchor) | No |
| **Drops casual chatter before LLM** (`L3` Gatekeeper) | **Yes** (`98.67%` casual dropped in `<0.5 ms` locally) | N/A | No (every prompt hits cloud) | N/A | No | Rule-based only |
| **Best-effort PII redaction + Wire Payload Inspector** | **Yes** (masks structured IDs before Cloud + shows exact bytes/JSON) | N/A | No (full raw text sent to cloud) | Cloud OCR tools upload full docs | N/A (local only) | No |
| **True 0 B Offline PDF + Screenshot OCR → Action** | **Yes** (`PdfBox` + ML Kit OCR + `LiteRT-LM`) | No | No (requires internet) | OCR only — no structured Event/Bill/PNR actions | Text chat only — no PDF/OCR/Calendar pipeline | No |
| **Google Calendar conflict check & tap-only handoff** | **Yes** (`CalendarContract` read-only check + `[Add]` intent) | Is the destination app | No native conflict-checked overlay pill | No | No | Requires complex manual scripting |
| **Banking app exclusion & Android 15/16 OTP skip** | **Yes** (dropped in `L2`) | N/A | N/A | N/A | N/A | Manual setup per app |
| **Cited local vector Q&A over past bills/tickets** | **Yes** (ObjectBox HNSW + `CitationQaVerifier`) | Event title search only | Cloud chat history (server-stored) | Filename/text search only | No structured capture vault | Raw notification log only |

---

### Detailed Comparison by App Category

#### 1. ScreenSense vs. Google Calendar
- **Not a competitor — a feeder:** Google Calendar excels at multi-device sync, recurring rules, and reminders, so ScreenSense **does not replace it**.
- **What ScreenSense adds:** Informal commitments arrive in Hinglish WhatsApp/Telegram messages and PDF tickets where Google Calendar never looks. ScreenSense detects those signals, resolves `kal shaam 4 baje` against the message's actual send time, checks Google Calendar for conflicts beforehand, and hands off via `ACTION_INSERT` **only** when you tap `[Add]`.

#### 2. ScreenSense vs. Cloud AI Assistants (ChatGPT, Gemini, Copilot)
- **Zero copy-paste friction:** In general chat apps, you have to screenshot/copy a message, switch apps, paste it, explain today's date, and then manually copy the details into your calendar. ScreenSense surfaces a one-tap pill over the app you're already in.
- **Data minimization vs. full-context upload:** Cloud AI apps receive whatever raw text/PDF/screenshot you upload. ScreenSense filters out ~99% of casual messages locally (`L3`), strips structured PII (`PHONE`, `UPI`, `GSTIN`, `PAN`, `IFSC`, `EMAIL`, `ACCT`, `PIN`) before calling `CloudEngine`, never sends full threads, and lets you audit the exact JSON wire payload in the **Inspector** tab.
- **Works offline:** General cloud assistants stop working in Airplane Mode; ScreenSense's `Private Mode Only` + `Share-Sheet` + `Vault` work at `0 B` network.

#### 3. ScreenSense vs. Document Scanners & OCR Apps (Google Lens, Adobe Scan)
- **Actionable extraction vs. raw text:** Scanners stop at extracting text or saving a PDF. ScreenSense classifies whether a shared PDF/screenshot is a `Bill`, `Ticket`, `Event`, or `Task`, extracts PNR / INR amount / due date / departure time, indexes it into the local ObjectBox Vault, and offers a one-tap Calendar reminder.

#### 4. ScreenSense vs. Local LLM Playground Apps (AI Edge Gallery, PocketPal)
- **System integration & bounded resources:** Playground apps keep a model loaded in foreground chat without notification filtering, Calendar integration, or thermal throttling. ScreenSense pairs **`LiteRT-LM`** (`0.16.1`) with an `L3` gatekeeper, single-threaded execution, `On-Demand` immediate `release()` (or 50 s `Instant Assist`), `onTrimMemory` cleanup, and thermal auto-downgrade so an 8 GB phone isn't starved of RAM continuously.

#### 5. ScreenSense vs. Automation & Notification History Apps (Tasker, MacroDroid)
- **Zero brittle scripting + strict safety:** Automation tools can read notifications, but turning `"parso dopahar 2 baje client demo"` or an IRCTC PDF into typed JSON requires NLP/LLM extraction. ScreenSense handles unstructured Hinglish and documents out of the box while enforcing hardcoded safety policies: banking apps excluded, OS-redacted OTPs skipped, unknown-sender payment recipients blocked, and zero silent external writes.

---

## 3. Quick Guide: Which Mode Should You Use?

- **Daily battery-friendly use on 4–8 GB phones:** `Auto Mode` (`Private Mode Only` = **OFF**) + `PowerMode` = **On-Demand** + **Survival** unrestricted battery enabled.
- **Maximum privacy / Flights / No-internet travel:** `Private Mode Only` = **ON** + `LiteRT-LM` model **Downloaded** (share boarding passes, IRCTC tickets, and utility bills in Airplane Mode at `0 B`).
- **Back-to-back chats or batch document sharing:** Toggle **Instant Assist (50 s Warm Local)** **ON** when `ThermalStatus` is normal; it automatically cools down to **On-Demand** if the phone heats up.
