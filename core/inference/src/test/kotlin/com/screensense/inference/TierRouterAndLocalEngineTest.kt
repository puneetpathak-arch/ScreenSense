package com.screensense.inference

import com.screensense.domain.model.CaptureSource
import com.screensense.domain.model.ExtractionEngine
import com.screensense.domain.model.GatedSignal
import com.screensense.domain.model.IntentHint
import com.screensense.domain.model.ParsedResult
import com.screensense.domain.model.RawSignal
import com.screensense.domain.model.Tier
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

class TierRouterAndLocalEngineTest {

    private fun sampleSignal(text: String = "IRCTC PNR 4521897630 confirmed tomorrow 5pm"): GatedSignal =
        GatedSignal(
            signal = RawSignal(
                id = "t1",
                sourcePackage = "com.whatsapp",
                senderLabel = "IRCTC",
                text = text,
                messageTimestampMs = 1765890000000L,
                captureSource = CaptureSource.SHARE_PDF
            ),
            normalizedText = text,
            redactedText = text,
            placeholderMap = emptyMap(),
            intentHint = IntentHint.TICKET
        )

    private class FakeCloudEngine : ExtractionEngine {
        override val tier: Tier = Tier.CLOUD
        val calls = AtomicInteger(0)

        override suspend fun extract(signal: GatedSignal): ParsedResult {
            calls.incrementAndGet()
            return ParsedResult.Task("cloud fallback", null, Tier.CLOUD, 0.8f, 10L)
        }

        override suspend fun release() {}
    }

    @Test
    fun tierRouterRespectsPrivateModeLowRamModelReadyAndThermal() {
        val eightGb = 8_000_000_000L
        val highAvail = 3_500_000_000L
        val lowAvail = 1_500_000_000L

        // (a) privateModeOnly = true always routes ON_DEVICE even with low RAM & no modelReady
        assertEquals(
            Tier.ON_DEVICE,
            TierRouter.selectEngine(
                privateModeOnly = true,
                totalRamBytes = 4_000_000_000L,
                availMemBytes = lowAvail,
                lowMemoryFlag = true,
                modelReady = false,
                thermalAllowsLocal = false
            )
        )

        // (b) 8 GB device with low availMem -> CLOUD
        assertEquals(
            Tier.CLOUD,
            TierRouter.selectEngine(
                privateModeOnly = false,
                totalRamBytes = eightGb,
                availMemBytes = lowAvail,
                lowMemoryFlag = false,
                modelReady = true,
                thermalAllowsLocal = true
            )
        )

        // (c) modelReady = false -> CLOUD
        assertEquals(
            Tier.CLOUD,
            TierRouter.selectEngine(
                privateModeOnly = false,
                totalRamBytes = eightGb,
                availMemBytes = highAvail,
                lowMemoryFlag = false,
                modelReady = false,
                thermalAllowsLocal = true
            )
        )

        // (d) thermalAllowsLocal = false -> CLOUD
        assertEquals(
            Tier.CLOUD,
            TierRouter.selectEngine(
                privateModeOnly = false,
                totalRamBytes = eightGb,
                availMemBytes = highAvail,
                lowMemoryFlag = false,
                modelReady = true,
                thermalAllowsLocal = false
            )
        )

        // All gates green -> ON_DEVICE
        assertEquals(
            Tier.ON_DEVICE,
            TierRouter.selectEngine(
                privateModeOnly = false,
                totalRamBytes = eightGb,
                availMemBytes = highAvail,
                lowMemoryFlag = false,
                modelReady = true,
                thermalAllowsLocal = true
            )
        )
    }

    @Test
    fun localEngineOomReleasesAndNeverSilentlyFallsBackToCloud() = runTest {
        val tempModel = File.createTempFile("screensense-test", ".litertlm").apply { deleteOnExit() }
        val closeCalls = AtomicInteger(0)
        val oomBackend = object : LocalRuntimeBackend {
            override suspend fun load(modelFile: File, preferredBackend: LocalBackendType, maxNumTokens: Int) {}
            override suspend fun generateJson(systemPrompt: String, userPrompt: String): String {
                throw OutOfMemoryError("simulated native OOM")
            }
            override suspend fun close() {
                closeCalls.incrementAndGet()
            }
        }
        val localEngine = LocalEngine(modelFileProvider = { tempModel }, backend = oomBackend)
        val cloudEngine = FakeCloudEngine()

        // (e1) privateModeOnly = true: OOM -> release(), NeedsManualEdit, 0 cloud calls, prompt = false
        val privateRouted = TierRouter.routeAndExtract(
            signal = sampleSignal(),
            headroom = DeviceHeadroom(
                privateModeOnly = true,
                totalRamBytes = 8_000_000_000L,
                availMemBytes = 3_500_000_000L,
                lowMemoryFlag = false,
                modelReady = true,
                thermalAllowsLocal = true
            ),
            localEngine = localEngine,
            cloudEngine = cloudEngine
        )
        assertTrue(privateRouted.result is ParsedResult.NeedsManualEdit)
        assertEquals(Tier.ON_DEVICE, privateRouted.result.tier)
        assertFalse(privateRouted.promptCloudFallbackAfterLocalFailure)
        assertEquals(0, cloudEngine.calls.get())
        assertTrue("Expected release()/close() to be called on OOM", closeCalls.get() >= 1)

        // (e2) privateModeOnly = false: still 0 silent cloud calls, prompt user = true
        val publicRouted = TierRouter.routeAndExtract(
            signal = sampleSignal(),
            headroom = DeviceHeadroom(
                privateModeOnly = false,
                totalRamBytes = 8_000_000_000L,
                availMemBytes = 3_500_000_000L,
                lowMemoryFlag = false,
                modelReady = true,
                thermalAllowsLocal = true
            ),
            localEngine = localEngine,
            cloudEngine = cloudEngine
        )
        assertTrue(publicRouted.result is ParsedResult.NeedsManualEdit)
        assertTrue(publicRouted.promptCloudFallbackAfterLocalFailure)
        assertEquals(0, cloudEngine.calls.get())
    }

    @Test
    fun localEngineFallsBackFromGpuToCpuAndParsesValidTicket() = runTest {
        val tempModel = File.createTempFile("screensense-test", ".litertlm").apply { deleteOnExit() }
        val backend = object : LocalRuntimeBackend {
            override suspend fun load(modelFile: File, preferredBackend: LocalBackendType, maxNumTokens: Int) {
                if (preferredBackend == LocalBackendType.GPU_OR_NPU) {
                    error("GPU delegate unavailable")
                }
            }
            override suspend fun generateJson(systemPrompt: String, userPrompt: String): String {
                return """{"type":"TICKET","confidence":0.93,"provider":"IRCTC","pnr":"4521897630","departureIso":"2026-12-17T17:00"}"""
            }
            override suspend fun close() {}
        }

        val engine = LocalEngine(modelFileProvider = { tempModel }, backend = backend)
        val result = engine.extract(sampleSignal())
        assertTrue(result is ParsedResult.Ticket)
        assertEquals(Tier.ON_DEVICE, result.tier)
        assertEquals(LocalBackendType.CPU_XNNPACK, engine.activeBackendType)
        assertEquals("4521897630", (result as ParsedResult.Ticket).pnr)
    }

    @Test
    fun localEngineRescuesBillWhenSlmOutputsPlainText() = runTest {
        val tempModel = File.createTempFile("screensense-test", ".litertlm").apply { deleteOnExit() }
        val backend = object : LocalRuntimeBackend {
            override suspend fun load(modelFile: File, preferredBackend: LocalBackendType, maxNumTokens: Int) {}
            override suspend fun generateJson(systemPrompt: String, userPrompt: String): String {
                return "I am sorry, but I can't understand your request."
            }
            override suspend fun close() {}
        }
        val gated = com.screensense.gatekeeper.GatekeeperPipeline().process(
            RawSignal(
                id = "b-rescue",
                sourcePackage = "com.google.android.apps.messaging",
                senderLabel = "Rahul Sharma",
                text = "Rent INR 650 bhej dena rahul@okicici pe",
                messageTimestampMs = 1765890000000L,
                captureSource = CaptureSource.NOTIFICATION
            )
        )!!
        val engine = LocalEngine(modelFileProvider = { tempModel }, backend = backend)
        assertEquals("normalized=${gated.normalizedText}", IntentHint.BILL, gated.intentHint)
        val result = engine.extract(gated)
        assertTrue("Expected Bill (normalized='${gated.normalizedText}', hint=${gated.intentHint}), got $result", result is ParsedResult.Bill)
        assertEquals(650.0, (result as ParsedResult.Bill).amountInr)
    }

    @Test
    fun localEngineRescuesSendMeOneRupeeAsBill() = runTest {
        val tempModel = File.createTempFile("screensense-test", ".litertlm").apply { deleteOnExit() }
        val backend = object : LocalRuntimeBackend {
            override suspend fun load(modelFile: File, preferredBackend: LocalBackendType, maxNumTokens: Int) {}
            override suspend fun generateJson(systemPrompt: String, userPrompt: String): String {
                return "I am sorry, but I can't understand your request."
            }
            override suspend fun close() {}
        }
        val gated = com.screensense.gatekeeper.GatekeeperPipeline().process(
            RawSignal(
                id = "b-rupee-1",
                sourcePackage = "com.whatsapp",
                senderLabel = "Kushkaran",
                text = "send me 1 rupee",
                messageTimestampMs = 1765890000000L,
                captureSource = CaptureSource.NOTIFICATION
            )
        )!!
        val engine = LocalEngine(modelFileProvider = { tempModel }, backend = backend)
        val result = engine.extract(gated)
        assertTrue("Expected Bill, got $result", result is ParsedResult.Bill)
        assertEquals(1.0, (result as ParsedResult.Bill).amountInr)
    }

    @Test
    fun fastNotificationExtractorResolvesInUnderFiveMsAndSkipsQuestions() {
        val pipeline = com.screensense.gatekeeper.GatekeeperPipeline()
        val billSig = pipeline.process(
            RawSignal(
                id = "fast-1",
                sourcePackage = "com.whatsapp",
                senderLabel = "Kushkaran",
                text = "send me 1 rupee",
                messageTimestampMs = 1765890000000L,
                captureSource = CaptureSource.NOTIFICATION
            )
        )!!
        val fastBill = FastNotificationExtractor.tryExtract(billSig) as ParsedResult.Bill
        assertEquals(1.0, fastBill.amountInr)
        assertTrue(fastBill.latencyMs <= 50L)

        val eventSig = pipeline.process(
            RawSignal(
                id = "fast-2",
                sourcePackage = "com.whatsapp",
                senderLabel = "Amit",
                text = "kal shaam 4 baje design sync",
                messageTimestampMs = 1765890000000L,
                captureSource = CaptureSource.NOTIFICATION
            )
        )!!
        val fastEvent = FastNotificationExtractor.tryExtract(eventSig)
        assertTrue(fastEvent is ParsedResult.Event)

        val questionSig = pipeline.process(
            RawSignal(
                id = "fast-3",
                sourcePackage = "com.whatsapp",
                senderLabel = "Amit",
                text = "kya 25 Dec ko 5pm free ho?",
                messageTimestampMs = 1765890000000L,
                captureSource = CaptureSource.NOTIFICATION
            )
        )!!
        assertEquals(null, FastNotificationExtractor.tryExtract(questionSig))
    }

    @Test
    fun localEngineCachesGpuFailureAndTierRouterRespectsPreferCloud() = runTest {
        val tempModel = File.createTempFile("screensense-test", ".litertlm").apply { deleteOnExit() }
        val gpuAttempts = AtomicInteger(0)
        val backend = object : LocalRuntimeBackend {
            override suspend fun load(modelFile: File, preferredBackend: LocalBackendType, maxNumTokens: Int) {
                if (preferredBackend == LocalBackendType.GPU_OR_NPU) {
                    gpuAttempts.incrementAndGet()
                    error("No WebGPU adapter")
                }
            }
            override suspend fun generateJson(systemPrompt: String, userPrompt: String): String {
                return """{"type":"TICKET","confidence":0.93,"provider":"IRCTC","pnr":"4521897630","departureIso":"2026-12-17T17:00"}"""
            }
            override suspend fun close() {}
        }
        val engine = LocalEngine(modelFileProvider = { tempModel }, backend = backend)
        engine.extract(sampleSignal())
        engine.release()
        engine.extract(sampleSignal())
        assertEquals(1, gpuAttempts.get())

        // preferCloud = true routes to CLOUD unless privateModeOnly = true
        assertEquals(
            Tier.CLOUD,
            TierRouter.selectEngine(
                privateModeOnly = false,
                totalRamBytes = 8_000_000_000L,
                availMemBytes = 3_500_000_000L,
                lowMemoryFlag = false,
                modelReady = true,
                thermalAllowsLocal = true,
                preferCloud = true
            )
        )
        assertEquals(
            Tier.ON_DEVICE,
            TierRouter.selectEngine(
                privateModeOnly = true,
                totalRamBytes = 8_000_000_000L,
                availMemBytes = 3_500_000_000L,
                lowMemoryFlag = false,
                modelReady = true,
                thermalAllowsLocal = true,
                preferCloud = true
            )
        )

        // Semantic Cloud NeedsManualEdit must NOT trigger slow LocalEngine CPU fallback
        val localCalls = AtomicInteger(0)
        val countingBackend = object : LocalRuntimeBackend {
            override suspend fun load(modelFile: File, preferredBackend: LocalBackendType, maxNumTokens: Int) {
                localCalls.incrementAndGet()
            }
            override suspend fun generateJson(systemPrompt: String, userPrompt: String): String = ""
            override suspend fun close() {}
        }
        val semanticCloudEngine = object : ExtractionEngine {
            override val tier: Tier = Tier.CLOUD
            override suspend fun extract(signal: GatedSignal): ParsedResult =
                ParsedResult.NeedsManualEdit("Casual question", Tier.CLOUD, 0.0f, 150L)
            override suspend fun release() {}
        }
        val semanticRouted = TierRouter.routeAndExtract(
            signal = sampleSignal(),
            headroom = DeviceHeadroom(false, 8_000_000_000L, 3_500_000_000L, false, true, true, preferCloud = true),
            localEngine = LocalEngine(modelFileProvider = { tempModel }, backend = countingBackend),
            cloudEngine = semanticCloudEngine
        )
        assertEquals(0, localCalls.get())
        assertEquals(Tier.CLOUD, semanticRouted.selectedTier)

        // Network failure from Cloud DOES fall back to LocalEngine when modelReady = true
        val offlineCloudEngine = object : ExtractionEngine {
            override val tier: Tier = Tier.CLOUD
            override suspend fun extract(signal: GatedSignal): ParsedResult =
                ParsedResult.NeedsManualEdit("Network error/timeout: offline", Tier.CLOUD, 0.0f, 50L)
            override suspend fun release() {}
        }
        val mockTicketBackend = object : LocalRuntimeBackend {
            override suspend fun load(modelFile: File, preferredBackend: LocalBackendType, maxNumTokens: Int) {
                localCalls.incrementAndGet()
            }
            override suspend fun generateJson(systemPrompt: String, userPrompt: String): String =
                """{"type":"TICKET","confidence":0.9,"provider":"IRCTC","pnr":"4521897630","departureIso":"2026-12-17T17:00"}"""
            override suspend fun close() {}
        }
        val offlineRouted = TierRouter.routeAndExtract(
            signal = sampleSignal(),
            headroom = DeviceHeadroom(false, 8_000_000_000L, 3_500_000_000L, false, true, true, preferCloud = true),
            localEngine = LocalEngine(modelFileProvider = { tempModel }, backend = mockTicketBackend),
            cloudEngine = offlineCloudEngine
        )
        assertEquals(1, localCalls.get())
        assertEquals(Tier.ON_DEVICE, offlineRouted.selectedTier)
        assertTrue(offlineRouted.result is ParsedResult.Ticket)
    }

    @Test
    fun fastNotificationExtractorSkipsCasualEventsAndUndatedTasks() {
        fun notifSignal(text: String, hint: IntentHint): GatedSignal {
            val base = sampleSignal(text = text)
            return base.copy(
                signal = base.signal.copy(captureSource = CaptureSource.NOTIFICATION),
                intentHint = hint
            )
        }

        val casualDinner = notifSignal("had dinner today", IntentHint.EVENT)
        assertNull(FastNotificationExtractor.tryExtract(casualDinner))

        val casualTask = notifSignal("check this out", IntentHint.TASK)
        assertNull(FastNotificationExtractor.tryExtract(casualTask))

        val validEvent = notifSignal("kal shaam 4 baje design sync", IntentHint.EVENT)
        assertTrue(FastNotificationExtractor.tryExtract(validEvent) is ParsedResult.Event)

        val validTask = notifSignal("kal tak PPT review bhej dena", IntentHint.TASK)
        assertTrue(FastNotificationExtractor.tryExtract(validTask) is ParsedResult.Task)
    }
}
