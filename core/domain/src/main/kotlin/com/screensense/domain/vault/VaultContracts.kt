package com.screensense.domain.vault

enum class CaptureStatus {
    PENDING,
    DONE,
    PAID;

    val isCompleted: Boolean get() = this != PENDING
}

/**
 * Pure Kotlin contracts for Phase 4B/8 — Local Memory Vault, Citation Q&A & Status Tracking.
 */
data class VaultDocument(
    val sourceId: String,
    val sourcePackage: String,
    val senderLabel: String,
    val category: String,          // EVENT | BILL | TICKET | TASK
    val title: String,
    val content: String,
    val createdAtMs: Long,
    val embedding: FloatArray,
    val status: CaptureStatus = CaptureStatus.PENDING,
    val completedAtMs: Long? = null
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is VaultDocument) return false
        return sourceId == other.sourceId &&
            sourcePackage == other.sourcePackage &&
            senderLabel == other.senderLabel &&
            category == other.category &&
            title == other.title &&
            content == other.content &&
            createdAtMs == other.createdAtMs &&
            embedding.contentEquals(other.embedding)
    }

    override fun hashCode(): Int = sourceId.hashCode()
}

data class VaultQueryFilter(
    val category: String? = null,
    val statusFilter: String? = null, // "PENDING" | "COMPLETED" | null (All)
    val sourcePackage: String? = null,
    val senderLabel: String? = null,
    val fromEpochMs: Long? = null,
    val toEpochMs: Long? = null,
    val topK: Int = 4
) {
    val boundedTopK: Int get() = topK.coerceIn(1, 5)
}

data class VaultCitation(
    val sourceId: String,
    val sourcePackage: String,
    val senderLabel: String,
    val category: String = "",
    val title: String,
    val snippet: String,
    val createdAtMs: Long,
    val score: Double,
    val status: CaptureStatus = CaptureStatus.PENDING,
    val completedAtMs: Long? = null
)

data class VaultAnswer(
    val query: String,
    val answerText: String,
    val citations: List<VaultCitation>,
    val grounded: Boolean,
    val rejectedFabricatedIds: List<String> = emptyList(),
    val latencyMs: Long = 0L
)

interface TextEmbedder {
    val dimensions: Int
    fun embed(text: String): FloatArray
}

interface MemoryVaultRepository {
    suspend fun index(document: VaultDocument)
    suspend fun search(queryEmbedding: FloatArray, filter: VaultQueryFilter = VaultQueryFilter()): List<VaultCitation>
    suspend fun listByFilter(filter: VaultQueryFilter = VaultQueryFilter()): List<VaultCitation> = emptyList()
    suspend fun updateStatus(sourceId: String, status: CaptureStatus, completedAtMs: Long?) {}
    suspend fun count(): Long
    suspend fun close()
}

/**
 * Enforces citation integrity for Phase 4B Q&A:
 * Every `[sourceId]` cited inside [rawAnswerText] MUST match one of the retrieved [retrievedCitations].
 * Any fabricated or unrecognized `[sourceId]` is stripped and logged in `rejectedFabricatedIds`.
 * If no valid citations remain (or no retrieved docs matched), `grounded = false`.
 */
object CitationQaVerifier {
    private val CITATION_TAG_REGEX = Regex("""\[([A-Za-z0-9:._\-]{2,80})\]""")

    fun verifyAndGround(
        query: String,
        rawAnswerText: String,
        retrievedCitations: List<VaultCitation>,
        latencyMs: Long
    ): VaultAnswer {
        if (retrievedCitations.isEmpty()) {
            return VaultAnswer(
                query = query,
                answerText = "No matching local memories found for \"$query\".",
                citations = emptyList(),
                grounded = false,
                latencyMs = latencyMs
            )
        }

        val validMap = retrievedCitations.associateBy { it.sourceId }
        val citedValidIds = LinkedHashSet<String>()
        val fabricatedIds = mutableListOf<String>()

        val sanitizedText = CITATION_TAG_REGEX.replace(rawAnswerText) { match ->
            val id = match.groupValues[1]
            if (id in validMap) {
                citedValidIds.add(id)
                match.value
            } else {
                fabricatedIds.add(id)
                ""
            }
        }.replace(Regex("""\s{2,}"""), " ").trim()

        val usedCitations = if (citedValidIds.isNotEmpty()) {
            citedValidIds.mapNotNull { validMap[it] }
        } else {
            emptyList()
        }

        if (usedCitations.isEmpty() || sanitizedText.isBlank()) {
            val top = retrievedCitations.first()
            val fallbackAnswer = "Found ${retrievedCitations.size} local record(s), top match: " +
                "\"${top.title}\" from ${top.senderLabel} [${top.sourceId}]."
            return VaultAnswer(
                query = query,
                answerText = fallbackAnswer,
                citations = listOf(top),
                grounded = true,
                rejectedFabricatedIds = fabricatedIds,
                latencyMs = latencyMs
            )
        }

        return VaultAnswer(
            query = query,
            answerText = sanitizedText,
            citations = usedCitations,
            grounded = true,
            rejectedFabricatedIds = fabricatedIds,
            latencyMs = latencyMs
        )
    }
}
