package com.screensense.data

import android.content.Context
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
    var embedding: FloatArray = FloatArray(128)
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
        val existingId = box.query(VaultEntity_.sourceId.equal(document.sourceId)).build().use { q ->
            q.findFirst()?.id ?: 0L
        }
        val entity = VaultEntity(
            id = existingId,
            sourceId = document.sourceId,
            sourcePackage = document.sourcePackage,
            senderLabel = document.senderLabel,
            category = document.category,
            title = document.title,
            content = document.content,
            createdAtMs = document.createdAtMs,
            embedding = document.embedding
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

        filter.category?.takeIf { it.isNotBlank() }?.let { cat ->
            condition = condition.and(VaultEntity_.category.equal(cat))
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

        box.query(condition).build().use { query ->
            query.findWithScores()
                .take(limit)
                .map { scored ->
                    val entity = scored.get()
                    VaultCitation(
                        sourceId = entity.sourceId,
                        sourcePackage = entity.sourcePackage,
                        senderLabel = entity.senderLabel,
                        title = entity.title,
                        snippet = entity.content.take(180),
                        createdAtMs = entity.createdAtMs,
                        score = scored.score
                    )
                }
        }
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
