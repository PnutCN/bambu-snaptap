// SPDX-License-Identifier: GPL-3.0-or-later
package com.bambusnaptap.data.db

import androidx.sqlite.db.SupportSQLiteDatabase
import com.bambusnaptap.nfc.protocols.PrinterEcosystem
import java.lang.reflect.Proxy
import java.sql.DriverManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SpoolMigrationTest {
    @Test
    fun migrateExistingLedgerAndCheckSqlAndEntityDefaults() {
        val migration = AppDatabase.MIGRATION_2_3
        assertEquals(2, migration.startVersion)
        assertEquals(3, migration.endVersion)
        val ams = PrinterEcosystem.AMS_COMPATIBLE.id
        assertEquals(ams, SpoolRecordEntity("s", "v", "ACTIVE", 1, "878787", 0L).protocolId)
        DriverManager.getConnection("jdbc:sqlite::memory:").use { connection ->
            connection.createStatement().use { sql ->
                sql.execute("PRAGMA foreign_keys = ON")
                sql.execute(
                    """CREATE TABLE spool_records (
                        spoolId TEXT NOT NULL PRIMARY KEY, variantId TEXT NOT NULL, status TEXT NOT NULL,
                        tagCount INTEGER NOT NULL, accessMode TEXT NOT NULL, createdAt INTEGER NOT NULL,
                        emptiedAt INTEGER, note TEXT)"""
                )
                sql.execute("CREATE INDEX index_spool_records_variantId ON spool_records (variantId)")
                sql.execute(
                    """CREATE TABLE tag_allocations (
                        spoolId TEXT NOT NULL REFERENCES spool_records(spoolId) ON DELETE CASCADE,
                        uidHex TEXT NOT NULL)"""
                )
                sql.execute("INSERT INTO spool_records VALUES ('s','v','ACTIVE',1,'878787',101,NULL,'原卷')")
                sql.execute("INSERT INTO tag_allocations VALUES ('s','AABBCCDD')")
                // Exercise the actual Room Migration against SQLite without an Android runtime.
                val db = Proxy.newProxyInstance(
                    javaClass.classLoader, arrayOf(SupportSQLiteDatabase::class.java),
                ) { _, method, args ->
                    check(method.name == "execSQL")
                    sql.execute(args.first() as String)
                    null
                } as SupportSQLiteDatabase
                migration.migrate(db)
                sql.executeQuery("SELECT * FROM spool_records JOIN tag_allocations USING(spoolId)").use {
                    assertTrue(it.next())
                    assertEquals(ams, it.getString("protocolId"))
                    assertEquals("原卷", it.getString("note"))
                    assertEquals("AABBCCDD", it.getString("uidHex"))
                    assertFalse(it.next())
                }
                sql.executeQuery("PRAGMA foreign_key_check").use { assertFalse(it.next()) }
                sql.executeQuery("PRAGMA index_list(spool_records)").use {
                    assertTrue(generateSequence { if (it.next()) it.getString("name") else null }
                        .contains("index_spool_records_variantId"))
                }
                sql.executeQuery("SELECT * FROM pragma_table_info('spool_records') WHERE name='protocolId'").use {
                    assertTrue(it.next())
                    assertEquals("TEXT", it.getString("type"))
                    assertEquals(1, it.getInt("notnull"))
                    assertEquals("'AMS_COMPATIBLE'", it.getString("dflt_value"))
                }
                sql.execute("INSERT INTO spool_records (spoolId,variantId,status,tagCount,accessMode,createdAt) VALUES ('n','v','ACTIVE',1,'',102)")
                sql.executeQuery("SELECT protocolId FROM spool_records WHERE spoolId='n'").use {
                    assertTrue(it.next())
                    assertEquals(ams, it.getString(1))
                }
                sql.execute("UPDATE spool_records SET protocolId = 'OPEN_PRINT_TAG' WHERE spoolId='n'")
                sql.executeQuery("SELECT COUNT(DISTINCT protocolId) FROM spool_records").use {
                    assertTrue(it.next())
                    assertEquals(2, it.getInt(1))
                }
            }
        }
    }
}
