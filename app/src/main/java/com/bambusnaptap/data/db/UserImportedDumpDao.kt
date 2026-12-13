/*
 * Copyright 2026 Bambu SnapTap Contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 * Licensed under the GNU General Public License v3.0 (see LICENSE).
 */
package com.bambusnaptap.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface UserImportedDumpDao {

    @Query("SELECT * FROM user_imported_dumps ORDER BY importedAt DESC")
    fun observeAll(): Flow<List<UserImportedDumpEntity>>

    @Query("SELECT COUNT(*) FROM user_imported_dumps")
    fun observeCount(): Flow<Int>

    @Query("SELECT * FROM user_imported_dumps ORDER BY importedAt ASC")
    suspend fun getAll(): List<UserImportedDumpEntity>

    @Query("SELECT * FROM user_imported_dumps WHERE variantId = :variantId ORDER BY importedAt ASC")
    suspend fun getByVariant(variantId: String): List<UserImportedDumpEntity>

    @Query("SELECT * FROM user_imported_dumps WHERE uidHex = :uidHex LIMIT 1")
    suspend fun getByUid(uidHex: String): UserImportedDumpEntity?

    @Query("SELECT trayGroupId FROM user_imported_dumps WHERE trayUidHex = :trayUidHex LIMIT 1")
    suspend fun findTrayGroupIdByTrayUid(trayUidHex: String): Int?

    @Query("SELECT MIN(trayGroupId) FROM user_imported_dumps")
    suspend fun getMinTrayGroupId(): Int?

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(entity: UserImportedDumpEntity)

    @Query("DELETE FROM user_imported_dumps WHERE uidHex = :uidHex")
    suspend fun deleteByUid(uidHex: String): Int
}
