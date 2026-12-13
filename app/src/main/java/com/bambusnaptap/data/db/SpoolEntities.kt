/*
 * Copyright 2026 Bambu SnapTap Contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 * Licensed under the GNU General Public License v3.0 (see LICENSE).
 */
package com.bambusnaptap.data.db

import androidx.room.ColumnInfo
import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.Relation

object SpoolStatus {
    const val ACTIVE = "ACTIVE"
    const val EMPTY = "EMPTY"
}

object AllocationState {
    const val RESERVED = "RESERVED"
    const val WRITTEN = "WRITTEN"
    const val RECLAIMED = "RECLAIMED"
    const val FAILED = "FAILED"
}

@Entity(
    tableName = "spool_records",
    indices = [
        Index(value = ["variantId"]),
        Index(value = ["status"]),
    ],
)
data class SpoolRecordEntity(
    @PrimaryKey val spoolId: String,
    val variantId: String,
    val status: String,
    val tagCount: Int,
    val accessMode: String,
    val createdAt: Long,
    val emptiedAt: Long? = null,
    val note: String? = null,
    @ColumnInfo(defaultValue = "'AMS_COMPATIBLE'")
    val protocolId: String = "AMS_COMPATIBLE",
)

/**
 * Intentionally does NOT put a UNIQUE constraint on uidHex or trayGroupId:
 * - RECLAIMED/FAILED history rows reuse UIDs over time.
 * - Opt-in same-spool mirror (isMirroredSameUid = true) assigns one UID to sides 1 and 2 of one spool.
 * Cross-spool ACTIVE exclusivity is enforced atomically in [SpoolLedgerDao.reserveSpoolAtomic].
 */
@Entity(
    tableName = "tag_allocations",
    foreignKeys = [
        ForeignKey(
            entity = SpoolRecordEntity::class,
            parentColumns = ["spoolId"],
            childColumns = ["spoolId"],
            onDelete = ForeignKey.CASCADE,
        )
    ],
    indices = [
        Index(value = ["spoolId", "side"], unique = true),
        Index(value = ["uidHex", "state"]),
        Index(value = ["trayGroupId", "state"]),
    ],
)
data class TagAllocationEntity(
    @PrimaryKey(autoGenerate = true) val allocId: Long = 0L,
    val spoolId: String,
    val side: Int,
    val dumpIndex: Int,
    val uidHex: String,
    val trayGroupId: Int,
    val weightG: Int,
    val state: String,
    val isMirroredSameUid: Boolean = false,
    val writtenAt: Long? = null,
    val reclaimedAt: Long? = null,
)

/**
 * User-scanned genuine Bambu spool RFID dumps imported locally via Tag Inspector.
 * Unlocks cloning for any of the 67 official Bambu variants missing from the community dump pool.
 * Uses negative [trayGroupId] values (<= -1) to guarantee disjointness from bundled catalog groups (>= 1).
 */
@Entity(
    tableName = "user_imported_dumps",
    indices = [
        Index(value = ["variantId"]),
        Index(value = ["trayUidHex"]),
    ],
)
data class UserImportedDumpEntity(
    @PrimaryKey val uidHex: String,
    val variantId: String,
    val trayUidHex: String,
    val trayGroupId: Int,
    val weightG: Int,
    val rawData48: ByteArray,
    val importedAt: Long,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is UserImportedDumpEntity) return false
        return uidHex == other.uidHex &&
            variantId == other.variantId &&
            trayUidHex == other.trayUidHex &&
            trayGroupId == other.trayGroupId &&
            weightG == other.weightG &&
            importedAt == other.importedAt &&
            rawData48.contentEquals(other.rawData48)
    }

    override fun hashCode(): Int {
        var result = uidHex.hashCode()
        result = 31 * result + variantId.hashCode()
        result = 31 * result + trayUidHex.hashCode()
        result = 31 * result + trayGroupId
        result = 31 * result + weightG
        result = 31 * result + rawData48.contentHashCode()
        result = 31 * result + importedAt.hashCode()
        return result
    }
}

data class SpoolWithAllocations(
    @Embedded val spool: SpoolRecordEntity,
    @Relation(
        parentColumn = "spoolId",
        entityColumn = "spoolId",
    )
    val allocations: List<TagAllocationEntity>,
)

data class UidLastReclaimed(
    val uidHex: String,
    val lastReclaimedAt: Long?,
)
