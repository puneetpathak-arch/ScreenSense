package com.screensense.data

import android.content.ContentValues
import android.database.Cursor
import android.os.CancellationSignal
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteQuery
import androidx.sqlite.db.SupportSQLiteStatement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.lang.reflect.Proxy
import java.sql.Connection
import java.sql.DriverManager

/**
 * Verifies Room [ScreenSenseDatabase.MIGRATION_1_2] against a real SQLite engine:
 * existing pre-migration v1 rows survive with `status = "PENDING"` and `completedAtMs = null`.
 */
class Migration1To2Test {

    @Test
    fun migration1To2PreservesExistingRowsWithPendingStatusAndNullCompletedAt() {
        DriverManager.getConnection("jdbc:sqlite::memory:").use { conn ->
            // 1. Create exact v1 schema
            conn.createStatement().use { st ->
                st.execute(
                    """
                    CREATE TABLE action_history (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        signalId TEXT NOT NULL,
                        sourcePackage TEXT NOT NULL,
                        senderLabel TEXT NOT NULL,
                        category TEXT NOT NULL,
                        title TEXT NOT NULL,
                        tier TEXT NOT NULL,
                        confidence REAL NOT NULL,
                        userFeedback TEXT NOT NULL,
                        createdAtMs INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                st.execute(
                    """
                    INSERT INTO action_history
                    (signalId, sourcePackage, senderLabel, category, title, tier, confidence, userFeedback, createdAtMs)
                    VALUES
                    ('sig-bill-1', 'android.sharesheet.pdf', 'BESCOM', 'BILL', 'Electricity Bill 1450', 'ON_DEVICE', 0.91, 'APPROVED', 1765890000000),
                    ('sig-task-2', 'com.whatsapp', 'Amit', 'TASK', 'Submit PPT', 'CLOUD', 0.88, 'APPROVED', 1765891000000)
                    """.trimIndent()
                )
            }

            // 2. Run actual Room MIGRATION_1_2
            val supportDb = jdbcSupportDbProxy(conn)
            ScreenSenseDatabase.MIGRATION_1_2.migrate(supportDb)

            // 3. Assert all v1 rows survived with default PENDING and null completedAtMs
            conn.createStatement().use { st ->
                st.executeQuery(
                    "SELECT signalId, category, title, status, completedAtMs FROM action_history ORDER BY id ASC"
                ).use { rs ->
                    assertEquals(true, rs.next())
                    assertEquals("sig-bill-1", rs.getString("signalId"))
                    assertEquals("BILL", rs.getString("category"))
                    assertEquals("Electricity Bill 1450", rs.getString("title"))
                    assertEquals("PENDING", rs.getString("status"))
                    assertNull(rs.getObject("completedAtMs"))

                    assertEquals(true, rs.next())
                    assertEquals("sig-task-2", rs.getString("signalId"))
                    assertEquals("TASK", rs.getString("category"))
                    assertEquals("PENDING", rs.getString("status"))
                    assertNull(rs.getObject("completedAtMs"))

                    assertEquals(false, rs.next())
                }
            }

            // 4. Verify update query semantics match ActionHistoryDao.updateCaptureStatus
            conn.prepareStatement(
                "UPDATE action_history SET status = ?, completedAtMs = ? WHERE signalId = ? OR CAST(id AS TEXT) = ?"
            ).use { ps ->
                ps.setString(1, "PAID")
                ps.setLong(2, 1765900000000L)
                ps.setString(3, "sig-bill-1")
                ps.setString(4, "sig-bill-1")
                assertEquals(1, ps.executeUpdate())
            }

            conn.createStatement().use { st ->
                st.executeQuery("SELECT status, completedAtMs FROM action_history WHERE signalId = 'sig-bill-1'")
                    .use { rs ->
                        assertEquals(true, rs.next())
                        assertEquals("PAID", rs.getString("status"))
                        assertEquals(1765900000000L, rs.getLong("completedAtMs"))
                    }
            }
        }
    }

    @Test
    fun migration2To3CreatesTrustedUpiContactsAndUniqueIndex() {
        DriverManager.getConnection("jdbc:sqlite::memory:").use { conn ->
            conn.createStatement().use { st ->
                st.execute(
                    """
                    CREATE TABLE action_history (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        signalId TEXT NOT NULL,
                        sourcePackage TEXT NOT NULL,
                        senderLabel TEXT NOT NULL,
                        category TEXT NOT NULL,
                        title TEXT NOT NULL,
                        tier TEXT NOT NULL,
                        confidence REAL NOT NULL,
                        userFeedback TEXT NOT NULL,
                        createdAtMs INTEGER NOT NULL,
                        status TEXT NOT NULL DEFAULT 'PENDING',
                        completedAtMs INTEGER
                    )
                    """.trimIndent()
                )
            }

            val supportDb = jdbcSupportDbProxy(conn)
            ScreenSenseDatabase.MIGRATION_2_3.migrate(supportDb)

            conn.createStatement().use { st ->
                st.execute(
                    """
                    INSERT INTO trusted_upi_contacts
                    (sourcePackage, senderLabel, vpa, displayName, verifiedAtMs)
                    VALUES ('com.whatsapp', 'Rahul', 'rahul@okicici', 'Rahul', 1765900000000)
                    """.trimIndent()
                )
            }

            // Migrate v3 -> v4 and verify existing row survives cleanly with phoneNumber = NULL
            ScreenSenseDatabase.MIGRATION_3_4.migrate(supportDb)

            conn.createStatement().use { st ->
                st.executeQuery("SELECT vpa, phoneNumber, displayName FROM trusted_upi_contacts WHERE sourcePackage = 'com.whatsapp' AND senderLabel = 'Rahul'")
                    .use { rs ->
                        assertEquals(true, rs.next())
                        assertEquals("rahul@okicici", rs.getString("vpa"))
                        assertNull(rs.getObject("phoneNumber"))
                        assertEquals("Rahul", rs.getString("displayName"))
                    }

                // Phone-only row (vpa NULL) must also be supported cleanly in v4
                st.execute(
                    """
                    INSERT INTO trusted_upi_contacts
                    (sourcePackage, senderLabel, displayName, phoneNumber, vpa, verifiedAtMs)
                    VALUES ('com.whatsapp', 'Mom', 'Mom', '9876543210', NULL, 1765900002000)
                    """.trimIndent()
                )
                st.executeQuery("SELECT phoneNumber, vpa FROM trusted_upi_contacts WHERE sourcePackage = 'com.whatsapp' AND senderLabel = 'Mom'")
                    .use { rs ->
                        assertEquals(true, rs.next())
                        assertEquals("9876543210", rs.getString("phoneNumber"))
                        assertNull(rs.getObject("vpa"))
                    }
            }

            val duplicateFailed = runCatching {
                conn.createStatement().use { st ->
                    st.execute(
                        """
                        INSERT INTO trusted_upi_contacts
                        (sourcePackage, senderLabel, displayName, phoneNumber, vpa, verifiedAtMs)
                        VALUES ('com.whatsapp', 'Rahul', 'Other', NULL, 'other@ybl', 1765900001000)
                        """.trimIndent()
                    )
                }
            }.isFailure
            assertEquals(true, duplicateFailed)
        }
    }

    private fun jdbcSupportDbProxy(conn: Connection): SupportSQLiteDatabase {
        return Proxy.newProxyInstance(
            SupportSQLiteDatabase::class.java.classLoader,
            arrayOf(SupportSQLiteDatabase::class.java)
        ) { _, method, args ->
            when (method.name) {
                "execSQL" -> {
                    val sql = args[0] as String
                    conn.createStatement().use { it.execute(sql) }
                    null
                }
                "isOpen" -> !conn.isClosed
                "close" -> { conn.close(); null }
                else -> throw UnsupportedOperationException("Unimplemented in test proxy: ${method.name}")
            }
        } as SupportSQLiteDatabase
    }
}
