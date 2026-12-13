# ScreenSense — Engineering Rules & Guardrails

These rules govern every commit, PR, design change, and AI-generated patch. Treat violations of **MUST / NEVER** rules as blocking defects.

---

## 1. Phase-Wise Build Rules
1. **Complete one phase before starting the next.** Do not scaffold `LocalEngine`, vector DB, voice tile, or biometric vault while Phase 0 or Phase 1 exit criteria are still failing.
2. **Keep interfaces ahead of implementations.** Lock `L5` models and `ExtractionEngine` in Phase 0; plug concrete `CloudEngine` (Phase 1) and `LocalEngine` (Phase 2) behind them without changing domain or UI contracts.
3. **Every phase must be runnable and testable.** Ship unit tests in Phase 0, device end-to-end verification in Phase 1, Airplane Mode `0 B` verification in Phase 2, and profiling traces in Phase 3.

## 2. Open-Source Reuse & Dependency Rules
1. **Reuse proven libraries; never reinvent runtimes.** Use the approved stack in `ARCHITECTURE.md` §7 (`LiteRT-LM`, `PdfBox-Android`, `sherpa-onnx`, `objectbox-java`/`sqlite-vec`, `WorkManager`, `Room`, `OkHttp`, `kotlinx.serialization`).
2. **Pull focused libraries, not giant starter apps.** Study `google-ai-edge/gallery` and `loyality7/speech-to-speech-mobile` for patterns, but integrate only needed dependencies into our 7-layer modules.
3. **Check licenses before adding dependencies.** Prefer Apache-2.0 / MIT; flag GPL/AGPL or closed-source SDKs (like ML Kit OCR v2) explicitly.
4. **Do not pull heavy native/AI dependencies in Phase 0.** Phase 0 stays pure Kotlin + `kotlinx.serialization` + JUnit.

## 3. Multi-Layer Architecture Rules
1. **Strict downward dependencies only** (see `ARCHITECTURE.md` dependency matrix):
   - `L2 Capture` **MUST NOT** call LLMs, hit the network, or reference Compose UI.
   - `L3 Gatekeeper` **MUST** remain pure Kotlin (zero Android framework imports, 100% JVM unit-testable).
   - `L5 Domain` **MUST NOT** import Compose, LiteRT-LM, OkHttp, or Room entities directly.
   - `L1 Presentation` **MUST** interact only with immutable state and `L5` action commands—never concrete inference engines.
2. **Threading discipline:**
   - Never block `onNotificationPosted()` or the main thread.
   - Run `LocalEngine` exclusively on a single-threaded dispatcher (`limitedParallelism(1)`).
   - Always call `engine.release()` inside a cancellation-safe `finally` or lifecycle hook when shutting down or under memory pressure.

## 4. Data Privacy, Security & Safety Rules
1. **Zero silent external mutations:** Calendar writes, reminders, or future clipboard actions **MUST** require an explicit user tap.
2. **Single-message cloud boundary:** `CloudEngine` **MUST** receive only `GatedSignal.redactedText` for the single matching message—never full chat threads, raw PDFs, or placeholder reverse maps.
3. **Never mislabel privacy:**
   - `CLOUD` tier is always *"privacy-minimized"*, never *"private"*.
   - `L3` PII masking is always documented as *"best-effort pattern redaction"* (covers structured tokens: phone, email, UPI ID, account, GSTIN, PAN, IFSC, PIN). Do not claim regex reliably redacts unstructured person names.
4. **Always inspectable:** In Cloud mode, log exact request bytes via `NetworkByteTracker` and store the redacted payload preview locally for user inspection.
5. **Untrusted input assumption:** Treat all notification text, PDF content, and OCR output as untrusted (prompt-injection risk).
   - Enforce strict JSON schema validation; invalid output → `NeedsManualEdit`.
   - Always render `sourcePackage` app name, `senderLabel`, and active `Tier` badge in `L1`.
   - Never auto-populate payment recipients from unknown senders.
6. **Respect OS security boundaries:**
   - Banking/payment apps are excluded from the notification allowlist by default.
   - Detect and skip Android 15/16 OTP-redacted notifications cleanly; never attempt to bypass OS redaction.
7. **No silent privacy downgrades:** When `privateModeOnly == true`, never fall back to `CloudEngine`. On `LocalEngine` OOM, call `release()`, show `NeedsManualEdit`, and ask before switching to Cloud.

## 5. Android & Resource Engineering Rules
1. **Anchor relative time to `messageTimestampMs`**, never `System.currentTimeMillis()`, using `Asia/Kolkata` timezone by default.
2. **Parse `MessagingStyle` (`EXTRA_MESSAGES`)** before falling back to `EXTRA_TEXT` so grouped chat notifications aren't lost.
3. **Check real headroom in `TierRouter`:** Gate `ON_DEVICE` on `totalRamBytes`, `availMemBytes`, `!lowMemoryFlag`, `modelReady`, and thermal state—never nominal RAM alone.
4. **Memory & thermal hooks are mandatory in Phase 2+:** Implement `ComponentCallbacks2.onTrimMemory()` and `PowerManager.OnThermalStatusChangedListener` before enabling warm sessions (`Instant Assist`).
5. **Keep unloaded idle separate from warm memory:** Document and measure `ram_idle_unloaded` (`L2`+`L3` only) separately from `ram_warm_peak` (`LocalEngine` loaded).
6. **Safe model downloads:** Use `WorkManager` with `NetworkType.UNMETERED` (Wi-Fi), resumable range support, and SHA-256 verification before flipping `modelReady = true`.
7. **Graceful OEM behavior:** Include battery-optimization / autostart guidance in Phase 3 and test 15-minute locked-screen survival on real hardware.

## 6. Testing, Verification & Honesty Rules
1. **Never fabricate metrics, latency, RAM, accuracy, or citation data.** Unmeasured entries stay `TBD`.
2. **Never ship a regex gate change without checking recall.** Filter rate alone is useless if real commitments are dropped.
3. **Test failure paths explicitly:** Every engine implementation (`CloudEngine`, `LocalEngine`) must pass unit tests for timeout, malformed JSON, empty input, and cancellation.
4. **Flag unverified SDK/model assumptions:** Verify exact Android `targetSdk`, LiteRT-LM artifact size, and ML Kit dependency versions against current upstream docs before locking Gradle files.

## 7. Pre-Merge Checklist (Humans & AI Agents)
- [ ] Change belongs strictly to the active build phase.
- [ ] Layer dependency matrix in `ARCHITECTURE.md` is unbroken.
- [ ] Threading, timeout, and `release()` paths are safe on cancellation/OOM.
- [ ] No raw PII can reach `CloudEngine`; `redactedText` preview matches wire payload.
- [ ] Invalid/low-confidence outputs degrade to `NeedsManualEdit` / `"Confirm?"`.
- [ ] Unit/integration tests added and real measurement status accurately reported (`TBD` if not run).
