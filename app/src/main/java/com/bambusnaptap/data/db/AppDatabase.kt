/*
 * Copyright 2026 Bambu SnapTap Contributors
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at http://www.apache.org/licenses/LICENSE-2.0
 */
package com.bambusnaptap.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        SpoolRecordEntity::class,
        TagAllocationEntity::class,
        UserImportedDumpEntity::class,
    ],
    version = 2,
    exportSchema = false,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun spoolLedgerDao(): SpoolLedgerDao
    abstract fun userImportedDumpDao(): UserImportedDumpDao

    companion object {
        const val DB_NAME = "bambu_snaptap.db"

        val MIGRATION_1_2: Migration = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `user_imported_dumps` (
                        `uidHex` TEXT NOT NULL,
                        `variantId` TEXT NOT NULL,
                        `trayUidHex` TEXT NOT NULL,
                        `trayGroupId` INTEGER NOT NULL,
                        `weightG` INTEGER NOT NULL,
                        `rawData48` BLOB NOT NULL,
                        `importedAt` INTEGER NOT NULL,
                        PRIMARY KEY(`uidHex`)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_user_imported_dumps_variantId` ON `user_imported_dumps` (`variantId`)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_user_imported_dumps_trayUidHex` ON `user_imported_dumps` (`trayUidHex`)"
                )
            }
        }

        fun create(context: Context): AppDatabase =
            Room.databaseBuilder(
                context.applicationContext,
                AppDatabase::class.java,
                DB_NAME,
            )
                .addMigrations(MIGRATION_1_2)
                .build()
    }
}
