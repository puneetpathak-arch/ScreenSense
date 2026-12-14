package com.screensense.data

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Update
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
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
    val createdAtMs: Long,
    val status: String = "PENDING", // PENDING | DONE | PAID
    val completedAtMs: Long? = null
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

@Entity(
    tableName = "trusted_upi_contacts",
    indices = [Index(value = ["sourcePackage", "senderLabel"], unique = true)]
)
data class TrustedUpiContactEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val sourcePackage: String,
    val senderLabel: String,
    val displayName: String,
    val phoneNumber: String? = null,
    val vpa: String? = null,
    val verifiedAtMs: Long
)

@Dao
interface ActionHistoryDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entry: ActionHistoryEntity): Long

    @Query("SELECT * FROM action_history ORDER BY createdAtMs DESC LIMIT 200")
    fun observeRecent(): Flow<List<ActionHistoryEntity>>

    @Query(
        """
        UPDATE action_history
        SET status = :status, completedAtMs = :completedAtMs
        WHERE signalId = :id OR CAST(id AS TEXT) = :id
        """
    )
    suspend fun updateCaptureStatus(id: String, status: String, completedAtMs: Long?): Int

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

@Dao
interface TrustedUpiContactDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(contact: TrustedUpiContactEntity): Long

    @Update
    suspend fun update(contact: TrustedUpiContactEntity): Int

    suspend fun insertValidated(contact: TrustedUpiContactEntity): Long {
        require(!contact.vpa.isNullOrBlank() || !contact.phoneNumber.isNullOrBlank()) {
            "Trusted UPI contact must have at least one of vpa or phoneNumber"
        }
        return insert(contact)
    }

    @Query("SELECT * FROM trusted_upi_contacts ORDER BY verifiedAtMs DESC")
    fun observeAll(): Flow<List<TrustedUpiContactEntity>>

    @Query(
        """
        SELECT * FROM trusted_upi_contacts
        WHERE sourcePackage = :sourcePackage AND senderLabel = :senderLabel
        LIMIT 1
        """
    )
    suspend fun findExact(sourcePackage: String, senderLabel: String): TrustedUpiContactEntity?

    @Query("DELETE FROM trusted_upi_contacts WHERE id = :id")
    suspend fun deleteById(id: Long)
}

@Database(
    entities = [
        ActionHistoryEntity::class,
        MuteRuleEntity::class,
        AuditLogEntity::class,
        TrustedUpiContactEntity::class
    ],
    version = 4,
    exportSchema = false
)
abstract class ScreenSenseDatabase : RoomDatabase() {
    abstract fun actionHistoryDao(): ActionHistoryDao
    abstract fun muteRuleDao(): MuteRuleDao
    abstract fun auditLogDao(): AuditLogDao
    abstract fun trustedUpiContactDao(): TrustedUpiContactDao

    companion object {
        const val DATABASE_NAME = "screensense.db"

        /**
         * Explicit non-destructive migration v1 -> v2 (Phase 8).
         * Preserves all existing `action_history` rows with `status = 'PENDING'` and `completedAtMs = NULL`.
         */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE action_history ADD COLUMN status TEXT NOT NULL DEFAULT 'PENDING'")
                db.execSQL("ALTER TABLE action_history ADD COLUMN completedAtMs INTEGER")
            }
        }

        /**
         * Explicit non-destructive migration v2 -> v3 (Phase 9).
         * Adds `trusted_upi_contacts` with unique index on `(sourcePackage, senderLabel)`.
         */
        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS trusted_upi_contacts (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        sourcePackage TEXT NOT NULL,
                        senderLabel TEXT NOT NULL,
                        vpa TEXT NOT NULL,
                        displayName TEXT NOT NULL,
                        verifiedAtMs INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE UNIQUE INDEX IF NOT EXISTS index_trusted_upi_contacts_sourcePackage_senderLabel
                    ON trusted_upi_contacts (sourcePackage, senderLabel)
                    """.trimIndent()
                )
            }
        }

        /**
         * Explicit non-destructive migration v3 -> v4 (Phase 9 Contact Import):
         * Makes `vpa` nullable and adds nullable `phoneNumber` (10-digit Indian mobile).
         */
        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS trusted_upi_contacts_new (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        sourcePackage TEXT NOT NULL,
                        senderLabel TEXT NOT NULL,
                        displayName TEXT NOT NULL,
                        phoneNumber TEXT,
                        vpa TEXT,
                        verifiedAtMs INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    INSERT INTO trusted_upi_contacts_new
                        (id, sourcePackage, senderLabel, displayName, phoneNumber, vpa, verifiedAtMs)
                    SELECT id, sourcePackage, senderLabel, displayName, NULL, vpa, verifiedAtMs
                    FROM trusted_upi_contacts
                    """.trimIndent()
                )
                db.execSQL("DROP TABLE trusted_upi_contacts")
                db.execSQL("ALTER TABLE trusted_upi_contacts_new RENAME TO trusted_upi_contacts")
                db.execSQL(
                    """
                    CREATE UNIQUE INDEX IF NOT EXISTS index_trusted_upi_contacts_sourcePackage_senderLabel
                    ON trusted_upi_contacts (sourcePackage, senderLabel)
                    """.trimIndent()
                )
            }
        }
    }
}
