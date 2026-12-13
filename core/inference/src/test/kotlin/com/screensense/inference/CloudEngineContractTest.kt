package com.screensense.inference

import com.screensense.domain.model.CaptureSource
import com.screensense.domain.model.GatedSignal
import com.screensense.domain.model.IntentHint
import com.screensense.domain.model.ParsedResult
import com.screensense.domain.model.RawSignal
import com.screensense.domain.model.Tier
import com.screensense.gatekeeper.GatekeeperPipeline
import com.screensense.gatekeeper.HashDeduplicator
import com.screensense.platform.NetworkByteTracker
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

class CloudEngineContractTest {

    private lateinit var server: HttpServer
    private lateinit var baseUrl: String
    private val lastWireBody = AtomicReference("")
    private val requestCount = AtomicInteger(0)

    @Volatile
    private var nextStatus = 200
    @Volatile
    private var nextBody = ""
    @Volatile
    private var nextDelayMs = 0L

    @Before
    fun setUp() {
        requestCount.set(0)
        lastWireBody.set("")
        nextStatus = 200
        nextBody = ""
        nextDelayMs = 0L

        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/extract") { exchange ->
            requestCount.incrementAndGet()
            val reqBytes = exchange.requestBody.readBytes()
            lastWireBody.set(String(reqBytes, Charsets.UTF_8))

            if (nextDelayMs > 0L) {
                Thread.sleep(nextDelayMs)
            }

            val respBytes = nextBody.toByteArray(Charsets.UTF_8)
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(nextStatus, respBytes.size.toLong())
            exchange.responseBody.use { it.write(respBytes) }
        }
        server.start()
        baseUrl = "http://127.0.0.1:${server.address.port}/extract"
    }

    @After
    fun tearDown() {
        server.stop(0)
    }

    private fun sampleGatedSignal(text: String): GatedSignal {
        val pipeline = GatekeeperPipeline(HashDeduplicator(clockMs = { 1000L }))
        val raw = RawSignal(
            id = "sig-1",
            sourcePackage = "com.whatsapp",
            senderLabel = "Amit",
            text = text,
            messageTimestampMs = 1765890000000L,
            captureSource = CaptureSource.NOTIFICATION
        )
        return requireNotNull(pipeline.process(raw)) { "Expected signal to pass gatekeeper: $text" }
    }

    @Test
    fun validEventJsonParsesCleanlyAndTracksExactBytes() = runTest {
        nextBody = """
            {"type":"EVENT","confidence":0.91,"title":"Design sync","startEpochMs":1765967400000,"endEpochMs":1765971000000,"location":"Google Meet"}
        """.trimIndent()
        val tracker = NetworkByteTracker()
        val engine = CloudEngine(endpointUrl = baseUrl, byteTracker = tracker)

        val result = engine.extract(sampleGatedSignal("kal shaam 4 baje design sync"))
        assertTrue("Expected Event, got $result", result is ParsedResult.Event)
        val event = result as ParsedResult.Event
        assertEquals("Design sync", event.title)
        assertEquals(Tier.CLOUD, event.tier)
        assertEquals(0.91f, event.confidence, 0.001f)
        assertEquals("Google Meet", event.location)

        val record = tracker.lastRecord
        assertNotNull(record)
        assertTrue("Expected outbound bytes > 0", record!!.requestBytes > 0L)
        assertTrue("Expected inbound bytes > 0", record.responseBytes > 0L)
        assertEquals(lastWireBody.get(), record.requestBodyPreview)
    }

    @Test
    fun malformedJsonReturnsNeedsManualEdit() = runTest {
        nextBody = """{not valid json"""
        val engine = CloudEngine(endpointUrl = baseUrl)
        val result = engine.extract(sampleGatedSignal("kal shaam 4 baje design sync"))
        assertTrue("Expected NeedsManualEdit, got $result", result is ParsedResult.NeedsManualEdit)
    }

    @Test
    fun http500ReturnsNeedsManualEdit() = runTest {
        nextStatus = 500
        nextBody = """{"error":"boom"}"""
        val engine = CloudEngine(endpointUrl = baseUrl)
        val result = engine.extract(sampleGatedSignal("kal shaam 4 baje design sync"))
        assertTrue("Expected NeedsManualEdit, got $result", result is ParsedResult.NeedsManualEdit)
        assertTrue((result as ParsedResult.NeedsManualEdit).reason.contains("500"))
    }

    @Test
    fun readTimeoutReturnsNeedsManualEdit() = runTest {
        nextDelayMs = 1500L
        nextBody = """{"type":"EVENT","confidence":0.9,"title":"Late","startEpochMs":1,"endEpochMs":2}"""
        val engine = CloudEngine(
            endpointUrl = baseUrl,
            connectTimeoutSeconds = 1L,
            readTimeoutSeconds = 1L
        )
        val result = engine.extract(sampleGatedSignal("kal shaam 4 baje design sync"))
        assertTrue("Expected NeedsManualEdit on timeout, got $result", result is ParsedResult.NeedsManualEdit)
    }

    @Test
    fun emptyRedactedTextReturnsNeedsManualEditWithoutHttpCall() = runTest {
        val engine = CloudEngine(endpointUrl = baseUrl)
        val emptySignal = GatedSignal(
            signal = RawSignal("id", "com.whatsapp", "Amit", "", 1765890000000L, CaptureSource.NOTIFICATION),
            normalizedText = "",
            redactedText = "   ",
            placeholderMap = emptyMap(),
            intentHint = IntentHint.OTHER
        )
        val result = engine.extract(emptySignal)
        assertTrue(result is ParsedResult.NeedsManualEdit)
        assertEquals(0, requestCount.get())
    }

    @Test
    fun wirePayloadContainsOnlyRedactedTextNeverRawPii() = runTest {
        nextBody = """{"type":"BILL","confidence":0.88,"biller":"Vendor","amountInr":24500.0,"dueDateIso":"2026-12-18","referenceId":"<GSTIN_1>"}"""
        val tracker = NetworkByteTracker()
        val engine = CloudEngine(endpointUrl = baseUrl, byteTracker = tracker)

        val gated = sampleGatedSignal(
            "GST invoice due Friday INR 24500 GSTIN 29ABCDE1234F1Z5 UPI amit99@ybl phone 9876543210"
        )
        engine.extract(gated)

        val wire = lastWireBody.get()
        assertTrue("Expected wire payload to contain redacted placeholders", wire.contains("<GSTIN_1>"))
        assertTrue(wire.contains("<UPI_1>"))
        assertTrue(wire.contains("<PHONE_1>"))
        assertFalse("Raw GSTIN leaked!", wire.contains("29ABCDE1234F1Z5"))
        assertFalse("Raw UPI leaked!", wire.contains("amit99@ybl"))
        assertFalse("Raw phone leaked!", wire.contains("9876543210"))
        assertFalse("placeholderMap leaked!", wire.contains("placeholderMap"))
        assertEquals(wire, tracker.lastRecord?.requestBodyPreview)
    }

    @Test
    fun startIsoConvertsDeterministicallyToIstEpochMs() = runTest {
        nextBody = """
            {"type":"EVENT","confidence":0.94,"title":"Design sync","startIso":"2026-12-17T16:00","endIso":"2026-12-17T17:00","location":null}
        """.trimIndent()
        val engine = CloudEngine(endpointUrl = baseUrl)
        val result = engine.extract(sampleGatedSignal("kal shaam 4 baje design sync"))
        assertTrue("Expected Event, got $result", result is ParsedResult.Event)
        val event = result as ParsedResult.Event
        assertEquals("Design sync", event.title)
        val expectedStart = java.time.LocalDateTime.of(2026, 12, 17, 16, 0)
            .atZone(java.time.ZoneId.of("Asia/Kolkata")).toInstant().toEpochMilli()
        val expectedEnd = java.time.LocalDateTime.of(2026, 12, 17, 17, 0)
            .atZone(java.time.ZoneId.of("Asia/Kolkata")).toInstant().toEpochMilli()
        assertEquals(expectedStart, event.startEpochMs)
        assertEquals(expectedEnd, event.endEpochMs)
    }
}
