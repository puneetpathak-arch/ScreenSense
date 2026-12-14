package com.screensense.app.inference

import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.LogSeverity
import com.google.ai.edge.litertlm.SamplerConfig
import com.google.ai.edge.litertlm.ThinkingConfig
import com.screensense.inference.LocalBackendType
import com.screensense.inference.LocalRuntimeBackend
import java.io.File

/**
 * LiteRT-LM adapter implementing [LocalRuntimeBackend] (ARCHITECTURE.md §4 L4).
 *
 * Uses `com.google.ai.edge.litertlm:litertlm-android:0.20.1` (`Engine`, `EngineConfig`,
 * `ConversationConfig`, `sendMessageAsync`). Lifecycle & single-threaded dispatch are
 * governed by `LocalEngine`.
 */
class LiteRtLmBackend : LocalRuntimeBackend {

    private var engine: Engine? = null

    override suspend fun load(
        modelFile: File,
        preferredBackend: LocalBackendType,
        maxNumTokens: Int
    ) {
        if (!modelFile.exists() || modelFile.length() == 0L) {
            throw IllegalStateException("Model weights missing at ${modelFile.absolutePath}")
        }
        close()

        Engine.setNativeMinLogSeverity(LogSeverity.ERROR)
        val backend = when (preferredBackend) {
            LocalBackendType.GPU_OR_NPU -> Backend.GPU()
            LocalBackendType.CPU_XNNPACK -> Backend.CPU()
        }

        val config = EngineConfig(
            modelPath = modelFile.absolutePath,
            backend = backend,
            maxNumTokens = maxNumTokens
        )

        val instance = Engine(config)
        instance.initialize()
        engine = instance
    }

    override suspend fun generateJson(systemPrompt: String, userPrompt: String): String {
        val activeEngine = engine ?: throw IllegalStateException("LiteRT-LM engine not loaded")
        val conversationConfig = ConversationConfig(
            systemInstruction = Contents.of(systemPrompt),
            samplerConfig = SamplerConfig(
                topK = 20,
                topP = 0.9,
                temperature = 0.0
            )
        )
        val responseText = activeEngine.createConversation(conversationConfig).use { conversation ->
            conversation.sendMessage(
                userPrompt,
                thinkingConfig = ThinkingConfig(enableThinking = false)
            ).toString()
        }
        return extractFirstJsonObject(responseText)
    }

    override suspend fun close() {
        val active = engine
        engine = null
        try {
            active?.close()
        } catch (_: Throwable) {
            // Never throw during cleanup / memory trim
        }
    }

    /**
     * Strips optional `<think>...</think>` blocks or markdown fences from local SLMs
     * and extracts the JSON object so `CloudSchemaValidator` can strictly validate it.
     */
    private fun extractFirstJsonObject(text: String): String {
        val withoutThink = text.replace(Regex("""(?s)<think>.*?</think>"""), "").trim()
        val start = withoutThink.indexOf('{')
        val end = withoutThink.lastIndexOf('}')
        return if (start >= 0 && end > start) {
            withoutThink.substring(start, end + 1)
        } else {
            withoutThink
        }
    }
}
