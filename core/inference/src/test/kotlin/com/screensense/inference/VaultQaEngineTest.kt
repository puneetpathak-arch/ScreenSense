package com.screensense.inference

import com.screensense.domain.vault.CaptureStatus
import com.screensense.domain.vault.MemoryVaultRepository
import com.screensense.domain.vault.VaultCitation
import com.screensense.domain.vault.VaultDocument
import com.screensense.domain.vault.VaultQueryFilter
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.sqrt

class VaultQaEngineTest {

    private class InMemoryVectorVault : MemoryVaultRepository {
        private val docs = linkedMapOf<String, VaultDocument>()

        override suspend fun index(document: VaultDocument) {
            docs[document.sourceId] = document
        }

        override suspend fun search(queryEmbedding: FloatArray, filter: VaultQueryFilter): List<VaultCitation> {
            return docs.values
                .filter { doc ->
                    val senderFilter = filter.senderLabel
                    val fromFilter = filter.fromEpochMs
                    val toFilter = filter.toEpochMs
                    (filter.category == null || doc.category.equals(filter.category, ignoreCase = true)) &&
                        (filter.sourcePackage == null || doc.sourcePackage == filter.sourcePackage) &&
                        (senderFilter == null || doc.senderLabel.contains(senderFilter, ignoreCase = true)) &&
                        (fromFilter == null || doc.createdAtMs >= fromFilter) &&
                        (toFilter == null || doc.createdAtMs <= toFilter)
                }
                .map { doc ->
                    val sim = cosineSimilarity(queryEmbedding, doc.embedding)
                    val dist = 1.0 - sim
                    VaultCitation(
                        sourceId = doc.sourceId,
                        sourcePackage = doc.sourcePackage,
                        senderLabel = doc.senderLabel,
                        category = doc.category,
                        title = doc.title,
                        snippet = doc.content,
                        createdAtMs = doc.createdAtMs,
                        score = dist,
                        status = doc.status,
                        completedAtMs = doc.completedAtMs
                    )
                }
                .sortedBy { it.score }
                .take(filter.boundedTopK)
        }

        override suspend fun count(): Long = docs.size.toLong()
        override suspend fun close() {}

        private fun cosineSimilarity(a: FloatArray, b: FloatArray): Double {
            var dot = 0.0
            var na = 0.0
            var nb = 0.0
            for (i in a.indices) {
                dot += a[i] * b[i]
                na += a[i] * a[i]
                nb += b[i] * b[i]
            }
            return if (na > 0 && nb > 0) dot / (sqrt(na) * sqrt(nb)) else 0.0
        }
    }

    @Test
    fun vaultQaIndexesSearchesWithMetadataFilterAndRejectsFabricatedCitations() = runTest {
        val repo = InMemoryVectorVault()
        val fakeSlm = object : LocalRuntimeBackend {
            override suspend fun load(modelFile: File, preferredBackend: LocalBackendType, maxNumTokens: Int) {}
            override suspend fun generateJson(systemPrompt: String, userPrompt: String): String {
                // Inject one real citation and one fabricated citation
                return "Your design sync is tomorrow at 4 PM [doc-meeting-1] and check [hallucinated-999]."
            }
            override suspend fun close() {}
        }

        val qa = VaultQaEngine(
            repository = repo,
            embedder = HashingEmbedder(),
            localBackend = fakeSlm,
            isLocalLoaded = { true }
        )

        qa.indexCapture(
            sourceId = "doc-meeting-1",
            sourcePackage = "com.whatsapp",
            senderLabel = "Amit",
            category = "EVENT",
            title = "Design sync",
            content = "kal shaam 4 baje design sync",
            createdAtMs = 1765890000000L
        )
        qa.indexCapture(
            sourceId = "doc-bill-2",
            sourcePackage = "android.sharesheet.pdf",
            senderLabel = "BESCOM",
            category = "BILL",
            title = "Electricity bill INR 1450",
            content = "BESCOM electricity bill 1450 due Friday",
            createdAtMs = 1765895000000L
        )

        val ans = qa.ask("where did the design sync come from?", VaultQueryFilter(category = "EVENT"))
        assertTrue(ans.grounded)
        assertEquals(listOf("doc-meeting-1"), ans.citations.map { it.sourceId })
        assertEquals(listOf("hallucinated-999"), ans.rejectedFabricatedIds)
        assertFalse(ans.answerText.contains("hallucinated-999"))
    }
}
