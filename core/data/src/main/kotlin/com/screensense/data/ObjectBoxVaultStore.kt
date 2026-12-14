package com.screensense.data

import android.content.Context
import com.screensense.domain.vault.CaptureStatus
import com.screensense.domain.vault.MemoryVaultRepository
import com.screensense.domain.vault.VaultCitation
import com.screensense.domain.vault.VaultDocument
import com.screensense.domain.vault.VaultQueryFilter
import io.objectbox.BoxStore
import io.objectbox.annotation.Entity
import io.objectbox.annotation.HnswIndex
import io.objectbox.annotation.Id
import io.objectbox.annotation.Index
import io.objectbox.annotation.Unique
import io.objectbox.annotation.VectorDistanceType
import io.objectbox.kotlin.boxFor
import io.objectbox.query.QueryCondition
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Entity
data class VaultEntity(
    @Id var id: Long = 0,
    @Unique var sourceId: String = "",
    @Index var sourcePackage: String = "",
    var senderLabel: String = "",
    @Index var category: String = "",
    var title: String = "",
    var content: String = "",
    @Index var createdAtMs: Long = 0L,
    @HnswIndex(dimensions = 128, distanceType = VectorDistanceType.COSINE)
    var embedding: FloatArray = FloatArray(128),
    @Index var status: String = "PENDING",
    var completedAtMs: Long = 0L
)

/**
 * Phase 4B local HNSW vector vault backed by ObjectBox (`io.objectbox:objectbox-kotlin:5.4.2`).
 * Kept separate from Room SQLite (`ScreenSenseDatabase`).
 */
class ObjectBoxVaultStore(
    context: Context
) : MemoryVaultRepository {

    private val boxStore: BoxStore = MyObjectBox.builder()
        .androidContext(context.applicationContext)
        .build()

    private val box = boxStore.boxFor<VaultEntity>()

    override suspend fun index(document: VaultDocument) = withContext(Dispatchers.IO) {
        val existing = box.query(VaultEntity_.sourceId.equal(document.sourceId)).build().use { q ->
            q.findFirst()
        }
        val entity = VaultEntity(
            id = existing?.id ?: 0L,
            sourceId = document.sourceId,
            sourcePackage = document.sourcePackage,
            senderLabel = document.senderLabel,
            category = document.category,
            title = document.title,
            content = document.content,
            createdAtMs = document.createdAtMs,
            embedding = document.embedding,
            status = existing?.status ?: document.status.name,
            completedAtMs = existing?.completedAtMs ?: (document.completedAtMs ?: 0L)
        )
        box.put(entity)
        Unit
    }

    override suspend fun search(
        queryEmbedding: FloatArray,
        filter: VaultQueryFilter
    ): List<VaultCitation> = withContext(Dispatchers.IO) {
        if (box.isEmpty) return@withContext emptyList()

        val limit = filter.boundedTopK
        // Fetch extra candidates when metadata filters are active so post-HNSW filtering retains up to topK
        val fetchCount = (limit * 4).coerceAtLeast(16)
        var condition: QueryCondition<VaultEntity> =
            VaultEntity_.embedding.nearestNeighbors(queryEmbedding, fetchCount)

        condition = applyMetadataFilters(condition, filter)

        box.query(condition).build().use { query ->
            query.findWithScores()
                .take(limit)
                .map { scored ->
                    scored.get().toCitation(score = scored.score)
                }
        }
    }

    override suspend fun listByFilter(filter: VaultQueryFilter): List<VaultCitation> = withContext(Dispatchers.IO) {
        if (box.isEmpty) return@withContext emptyList()

        var condition: QueryCondition<VaultEntity>? = null
        filter.category?.takeIf { it.isNotBlank() }?.let { cat ->
            val c = VaultEntity_.category.equal(cat)
            condition = condition?.and(c) ?: c
        }
        when (filter.statusFilter?.uppercase()) {
            "PENDING" -> {
                val c = VaultEntity_.status.equal(CaptureStatus.PENDING.name)
                condition = condition?.and(c) ?: c
            }
            "COMPLETED" -> {
                val c = VaultEntity_.status.notEqual(CaptureStatus.PENDING.name)
                condition = condition?.and(c) ?: c
            }
        }

        val builder = if (condition != null) box.query(condition!!) else box.query()
        builder.orderDesc(VaultEntity_.createdAtMs).build().use { query ->
            query.find(0L, 50L).map { it.toCitation(score = 0.0) }
        }
    }

    override suspend fun updateStatus(
        sourceId: String,
        status: CaptureStatus,
        completedAtMs: Long?
    ) = withContext(Dispatchers.IO) {
        val existing = box.query(VaultEntity_.sourceId.equal(sourceId)).build().use { q ->
            q.findFirst()
        } ?: return@withContext
        existing.status = status.name
        existing.completedAtMs = completedAtMs ?: 0L
        box.put(existing)
        Unit
    }

    private fun applyMetadataFilters(
        base: QueryCondition<VaultEntity>,
        filter: VaultQueryFilter
    ): QueryCondition<VaultEntity> {
        var condition = base
        filter.category?.takeIf { it.isNotBlank() }?.let { cat ->
            condition = condition.and(VaultEntity_.category.equal(cat))
        }
        when (filter.statusFilter?.uppercase()) {
            "PENDING" -> condition = condition.and(VaultEntity_.status.equal(CaptureStatus.PENDING.name))
            "COMPLETED" -> condition = condition.and(VaultEntity_.status.notEqual(CaptureStatus.PENDING.name))
        }
        filter.sourcePackage?.takeIf { it.isNotBlank() }?.let { pkg ->
            condition = condition.and(VaultEntity_.sourcePackage.equal(pkg))
        }
        filter.senderLabel?.takeIf { it.isNotBlank() }?.let { sender ->
            condition = condition.and(VaultEntity_.senderLabel.contains(sender))
        }
        filter.fromEpochMs?.let { from ->
            condition = condition.and(VaultEntity_.createdAtMs.greaterOrEqual(from))
        }
        filter.toEpochMs?.let { to ->
            condition = condition.and(VaultEntity_.createdAtMs.lessOrEqual(to))
        }
        return condition
    }

    private fun VaultEntity.toCitation(score: Double): VaultCitation {
        val parsedStatus = runCatching { CaptureStatus.valueOf(status) }.getOrDefault(CaptureStatus.PENDING)
        return VaultCitation(
            sourceId = sourceId,
            sourcePackage = sourcePackage,
            senderLabel = senderLabel,
            category = category,
            title = title,
            snippet = content.take(180),
            createdAtMs = createdAtMs,
            score = score,
            status = parsedStatus,
            completedAtMs = completedAtMs.takeIf { it > 0L }
        )
    }

    override suspend fun count(): Long = withContext(Dispatchers.IO) {
        box.count()
    }

    override suspend fun close() {
        try {
            boxStore.close()
        } catch (_: Throwable) {}
    }

    companion object {
        const val EMBEDDING_DIMENSIONS = 128
    }
}
