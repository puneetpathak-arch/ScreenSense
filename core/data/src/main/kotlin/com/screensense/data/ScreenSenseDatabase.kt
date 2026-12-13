package com.screensense.data

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "action_history")
data class ActionHistoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val signalId: String,
    val sourcePackage: String,
    val senderLabel: String,
    val category: String,           // EVENT | BILL | TICKET | TASK | NEEDS_MANUAL_EDIT
    val title: String,
    val tier: String,               // ON_DEVICE | CLOUD
    val confidence: Float,
    val userFeedback: String,       // APPROVED | DISMISSED | MUTED | MANUAL_EDIT
    val createdAtMs: Long
)

@Entity(tableName = "mute_rules")
data class MuteRuleEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val sourcePackage: String,
    val senderLabel: String?,       // null means mute entire app
    val mutedUntilMs: Long          // Long.MAX_VALUE for permanent mute until user removes
)

@Entity(tableName = "audit_log")
data class AuditLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val timestampMs: Long,
    val tier: String,               // ON_DEVICE | CLOUD
    val outboundBytes: Long,
    val inboundBytes: Long,
    val statusCode: Int,
    val redactedPreview: String     // Exact JSON wire body preview sent to CloudEngine
)

@Dao
interface ActionHistoryDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entry: ActionHistoryEntity): Long

    @Query("SELECT * FROM action_history ORDER BY createdAtMs DESC LIMIT 200")
    fun observeRecent(): Flow<List<ActionHistoryEntity>>

    @Query("DELETE FROM action_history WHERE id = :id")
    suspend fun deleteById(id: Long)
}

@Dao
interface MuteRuleDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(rule: MuteRuleEntity): Long

    @Query("SELECT * FROM mute_rules ORDER BY id DESC")
    fun observeAll(): Flow<List<MuteRuleEntity>>

    @Query(
        """
        SELECT COUNT(*) FROM mute_rules
        WHERE sourcePackage = :pkg
          AND (senderLabel IS NULL OR LOWER(senderLabel) = LOWER(:sender))
          AND mutedUntilMs > :nowMs
        """
    )
    suspend fun countActiveRules(pkg: String, sender: String, nowMs: Long): Int

    @Query("DELETE FROM mute_rules WHERE id = :id")
    suspend fun deleteById(id: Long)
}

@Dao
interface AuditLogDao {
    @Insert
    suspend fun insert(entry: AuditLogEntity): Long

    @Query(
        """
        DELETE FROM audit_log WHERE id NOT IN (
            SELECT id FROM audit_log ORDER BY id DESC LIMIT :maxRows
        )
        """
    )
    suspend fun trimToRingSize(maxRows: Int = AUDIT_LOG_CAP)

    @Query("SELECT * FROM audit_log ORDER BY id DESC LIMIT 200")
    fun observeRecent(): Flow<List<AuditLogEntity>>

    @Query("SELECT * FROM audit_log ORDER BY id DESC LIMIT 1")
    suspend fun getLatest(): AuditLogEntity?

    suspend fun insertCapped(entry: AuditLogEntity, maxRows: Int = AUDIT_LOG_CAP) {
        insert(entry)
        trimToRingSize(maxRows)
    }

    companion object {
        const val AUDIT_LOG_CAP = 200
    }
}

@Database(
    entities = [
        ActionHistoryEntity::class,
        MuteRuleEntity::class,
        AuditLogEntity::class
    ],
    version = 1,
    exportSchema = false
)
abstract class ScreenSenseDatabase : RoomDatabase() {
    abstract fun actionHistoryDao(): ActionHistoryDao
    abstract fun muteRuleDao(): MuteRuleDao
    abstract fun auditLogDao(): AuditLogDao

    companion object {
        const val DATABASE_NAME = "screensense.db"
    }
}
