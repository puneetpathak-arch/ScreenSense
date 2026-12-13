package com.screensense.inference

import com.screensense.domain.vault.CitationQaVerifier
import com.screensense.domain.vault.MemoryVaultRepository
import com.screensense.domain.vault.TextEmbedder
import com.screensense.domain.vault.VaultAnswer
import com.screensense.domain.vault.VaultCitation
import com.screensense.domain.vault.VaultDocument
import com.screensense.domain.vault.VaultQueryFilter

/**
 * Phase 4B local Memory Vault Q&A engine (L4).
 *
 * - Indexes approved/proposed captures locally with metadata + vector embeddings.
 * - Searches top-K bounded context (`filter.boundedTopK`, max 5) with metadata filters.
 * - Optionally synthesizes natural-language answers via [localBackend] if already warm,
 *   or falls back to deterministic grounded synthesis.
 * - Strictly enforces [CitationQaVerifier] so every cited `sourceId` maps to a real local doc.
 */
class VaultQaEngine(
    private val repository: MemoryVaultRepository,
    private val embedder: TextEmbedder = HashingEmbedder(),
    private val localBackend: LocalRuntimeBackend? = null,
    private val isLocalLoaded: () -> Boolean = { false }
) {
    suspend fun indexCapture(
        sourceId: String,
        sourcePackage: String,
        senderLabel: String,
        category: String,
        title: String,
        content: String,
        createdAtMs: Long
    ) {
        val combinedText = "$category $senderLabel $title $content"
        val doc = VaultDocument(
            sourceId = sourceId,
            sourcePackage = sourcePackage,
            senderLabel = senderLabel,
            category = category,
            title = title,
            content = content,
            createdAtMs = createdAtMs,
            embedding = embedder.embed(combinedText)
        )
        repository.index(doc)
    }

    suspend fun ask(
        query: String,
        filter: VaultQueryFilter = VaultQueryFilter()
    ): VaultAnswer {
        val startNs = System.nanoTime()
        val trimmed = query.trim()
        if (trimmed.isEmpty()) {
            return VaultAnswer(
                query = query,
                answerText = "Enter a question or keyword to search your local vault.",
                citations = emptyList(),
                grounded = false,
                latencyMs = 0L
            )
        }

        val queryVec = embedder.embed(trimmed)
        val hits = repository.search(queryVec, filter)
        if (hits.isEmpty()) {
            return CitationQaVerifier.verifyAndGround(
                query = trimmed,
                rawAnswerText = "",
                retrievedCitations = emptyList(),
                latencyMs = elapsedMs(startNs)
            )
        }

        val rawSynthesis = tryLocalSynthesisOrDeterministic(trimmed, hits)
        return CitationQaVerifier.verifyAndGround(
            query = trimmed,
            rawAnswerText = rawSynthesis,
            retrievedCitations = hits,
            latencyMs = elapsedMs(startNs)
        )
    }

    private suspend fun tryLocalSynthesisOrDeterministic(
        query: String,
        hits: List<VaultCitation>
    ): String {
        val backend = localBackend
        if (backend != null && isLocalLoaded()) {
            val contextLines = hits.joinToString("\n") { c ->
                "[${c.sourceId}] (${c.senderLabel}) ${c.title}: ${c.snippet}"
            }
            val sys = """
                Answer the user's question using ONLY the provided local records.
                Every fact MUST end with its exact bracketed [sourceId]. Never invent IDs.
            """.trimIndent()
            val usr = "Records:\n$contextLines\n\nQuestion: $query"
            try {
                val reply = backend.generateJson(sys, usr).trim()
                if (reply.isNotBlank()) return reply
            } catch (_: Throwable) {
                // Fall back to deterministic grounded synthesis below
            }
        }

        return buildString {
            val top = hits.first()
            append("From ${top.senderLabel}: ${top.title} (${top.snippet}) [${top.sourceId}].")
            if (hits.size > 1) {
                val others = hits.drop(1).joinToString("; ") { "${it.title} [${it.sourceId}]" }
                append(" Related: $others.")
            }
        }
    }

    private fun elapsedMs(startNs: Long): Long = (System.nanoTime() - startNs) / 1_000_000L
}
