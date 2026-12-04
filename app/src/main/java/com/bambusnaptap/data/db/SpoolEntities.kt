/*
 * Copyright 2026 Bambu SnapTap Contributors
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at http://www.apache.org/licenses/LICENSE-2.0
 */
package com.bambusnaptap.data.db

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
