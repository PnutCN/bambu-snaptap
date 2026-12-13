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
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

@Dao
interface SpoolLedgerDao {

    @Transaction
    @Query("SELECT * FROM spool_records ORDER BY createdAt DESC")
    fun observeAllSpools(): Flow<List<SpoolWithAllocations>>

    @Transaction
    @Query("SELECT * FROM spool_records WHERE status = 'ACTIVE' ORDER BY createdAt DESC")
    fun observeActiveSpools(): Flow<List<SpoolWithAllocations>>

    @Transaction
    @Query("SELECT * FROM spool_records ORDER BY createdAt DESC")
    suspend fun getAllSpools(): List<SpoolWithAllocations>

    // Only AMS records participate in the shared dump pool, UID reuse and wipe/reclaim.
    @Transaction
    @Query("SELECT * FROM spool_records WHERE variantId = :variantId AND protocolId = 'AMS_COMPATIBLE' AND status = 'ACTIVE' ORDER BY createdAt ASC")
    suspend fun getActiveSpoolsForVariant(variantId: String): List<SpoolWithAllocations>

    @Transaction
    @Query("SELECT * FROM spool_records WHERE spoolId = :spoolId")
    suspend fun getSpoolWithAllocations(spoolId: String): SpoolWithAllocations?

    @Query(
        """
        SELECT ta.* FROM tag_allocations ta
        INNER JOIN spool_records sr ON ta.spoolId = sr.spoolId
        WHERE sr.protocolId = 'AMS_COMPATIBLE' AND sr.status = 'ACTIVE' AND ta.state IN ('RESERVED', 'WRITTEN')
        """
    )
    suspend fun getActiveAllocations(): List<TagAllocationEntity>

    @Query(
        """
        SELECT uidHex AS uidHex, MAX(reclaimedAt) AS lastReclaimedAt
        FROM tag_allocations
        WHERE state = 'RECLAIMED' AND spoolId IN (SELECT spoolId FROM spool_records WHERE protocolId = 'AMS_COMPATIBLE')
        GROUP BY uidHex
        """
    )
    suspend fun getLastReclaimedAtByUid(): List<UidLastReclaimed>

    @Query(
        """
        SELECT ta.* FROM tag_allocations ta
        INNER JOIN spool_records sr ON ta.spoolId = sr.spoolId
        WHERE ta.uidHex = :uidHex AND sr.protocolId = 'AMS_COMPATIBLE' AND sr.status = 'ACTIVE' AND ta.state IN ('RESERVED', 'WRITTEN')
        ORDER BY ta.allocId DESC
        LIMIT 1
        """
    )
    suspend fun findActiveAllocationByUid(uidHex: String): TagAllocationEntity?

    @Query(
        """
        SELECT * FROM tag_allocations
        WHERE uidHex = :uidHex AND spoolId IN (SELECT spoolId FROM spool_records WHERE protocolId = 'AMS_COMPATIBLE')
        ORDER BY allocId DESC
        LIMIT 1
        """
    )
    suspend fun findLatestAllocationByUid(uidHex: String): TagAllocationEntity?

    @Query(
        """
        SELECT DISTINCT ta.spoolId FROM tag_allocations ta
        INNER JOIN spool_records sr ON ta.spoolId = sr.spoolId
        WHERE ta.uidHex = :uidHex AND sr.protocolId = 'AMS_COMPATIBLE' AND sr.status = 'ACTIVE' AND ta.state IN ('RESERVED', 'WRITTEN')
        """
    )
    suspend fun findActiveSpoolIdsByUid(uidHex: String): List<String>

    @Query("SELECT * FROM spool_records WHERE spoolId = :spoolId LIMIT 1")
    suspend fun getSpoolRecord(spoolId: String): SpoolRecordEntity?

    @Query(
        """
        SELECT COUNT(*) FROM tag_allocations ta
        INNER JOIN spool_records sr ON ta.spoolId = sr.spoolId
        WHERE sr.protocolId = 'AMS_COMPATIBLE' AND sr.status = 'ACTIVE'
          AND ta.state IN ('RESERVED', 'WRITTEN')
          AND ta.spoolId != :spoolId
          AND (ta.uidHex = :uidHex OR ta.trayGroupId = :trayGroupId)
        """
    )
    suspend fun countCrossSpoolConflicts(
        spoolId: String,
        uidHex: String,
        trayGroupId: Int,
    ): Int

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertSpool(spool: SpoolRecordEntity)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertAllocations(allocations: List<TagAllocationEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAllocation(allocation: TagAllocationEntity): Long

    @Query(
        """
        UPDATE tag_allocations
        SET state = :state, writtenAt = :writtenAt
        WHERE spoolId = :spoolId AND side = :side AND state = 'RESERVED'
        """
    )
    suspend fun updateAllocationState(
        spoolId: String,
        side: Int,
        state: String,
        writtenAt: Long?,
    )

    @Query("DELETE FROM tag_allocations WHERE spoolId = :spoolId AND side = :side AND state = 'RESERVED'")
    suspend fun deleteReservedAllocation(spoolId: String, side: Int)

    @Query("UPDATE spool_records SET tagCount = :tagCount WHERE spoolId = :spoolId")
    suspend fun updateSpoolTagCount(spoolId: String, tagCount: Int)

    @Query("UPDATE spool_records SET status = 'EMPTY', emptiedAt = :emptiedAt WHERE spoolId = :spoolId")
    suspend fun markSpoolEmpty(spoolId: String, emptiedAt: Long)

    @Query(
        """
        UPDATE tag_allocations
        SET state = 'RECLAIMED', reclaimedAt = :reclaimedAt
        WHERE spoolId = :spoolId AND state IN ('RESERVED', 'WRITTEN')
        """
    )
    suspend fun reclaimSpoolAllocations(spoolId: String, reclaimedAt: Long)

    @Query(
        """
        UPDATE tag_allocations
        SET state = 'RECLAIMED', reclaimedAt = :reclaimedAt
        WHERE uidHex = :uidHex AND state IN ('RESERVED', 'WRITTEN')
          AND spoolId IN (SELECT spoolId FROM spool_records WHERE protocolId = 'AMS_COMPATIBLE')
        """
    )
    suspend fun reclaimAllocationsByUid(uidHex: String, reclaimedAt: Long): Int

    @Query("UPDATE spool_records SET note = :note WHERE spoolId = :spoolId")
    suspend fun updateSpoolNote(spoolId: String, note: String?)

    @Query("DELETE FROM spool_records WHERE spoolId = :spoolId")
    suspend fun deleteSpool(spoolId: String)

    /**
     * Startup hygiene (Bug #4c): deletes stale ACTIVE spool records that have zero WRITTEN
     * allocations (left over from an interrupted/killed pre-write reservation).
     * ForeignKey.CASCADE cleans up child RESERVED rows automatically.
     */
    @Query(
        """
        DELETE FROM spool_records
        WHERE status = 'ACTIVE'
          AND spoolId NOT IN (
              SELECT DISTINCT spoolId FROM tag_allocations WHERE state = 'WRITTEN'
          )
        """
    )
    suspend fun deleteStaleUnwrittenReservedSpools(): Int

    /**
     * Cleans any orphaned RESERVED tag allocations (e.g. process death after writing Side 1
     * while Side 2 was still RESERVED, or mid-top-up crash — APP-P1-2).
     */
    @Query("DELETE FROM tag_allocations WHERE state = 'RESERVED'")
    suspend fun deleteOrphanedReservedAllocations(): Int

    /** Keeps ACTIVE spool tagCount synchronized with actual WRITTEN allocation count after orphan cleanup. */
    @Query(
        """
        UPDATE spool_records
        SET tagCount = (
            SELECT COUNT(*) FROM tag_allocations
            WHERE spoolId = spool_records.spoolId AND state = 'WRITTEN'
        )
        WHERE status = 'ACTIVE'
        """
    )
    suspend fun syncActiveSpoolTagCounts()

    @Transaction
    suspend fun purgeStaleReservationsAtomic(): Int {
        val deletedSpools = deleteStaleUnwrittenReservedSpools()
        val deletedOrphans = deleteOrphanedReservedAllocations()
        syncActiveSpoolTagCounts()
        return deletedSpools + deletedOrphans
    }

    /**
     * Atomically enforces cross-spool exclusivity on both uidHex and trayGroupId (unless
     * [forceReuse] is explicitly requested by the user) and disallows same-spool duplicate
     * uidHex unless [TagAllocationEntity.isMirroredSameUid] is true.
     */
    @Transaction
    suspend fun reserveSpoolAtomic(
        spool: SpoolRecordEntity,
        allocations: List<TagAllocationEntity>,
        forceReuse: Boolean = false,
    ): Boolean {
        val seenUidsInSpool = HashSet<String>()
        for (alloc in allocations) {
            if (!alloc.isMirroredSameUid && !seenUidsInSpool.add(alloc.uidHex)) {
                return false
            }
            if (!forceReuse) {
                val conflicts = countCrossSpoolConflicts(
                    spoolId = spool.spoolId,
                    uidHex = alloc.uidHex,
                    trayGroupId = alloc.trayGroupId,
                )
                if (conflicts > 0) return false
            }
        }
        insertSpool(spool)
        insertAllocations(allocations)
        return true
    }

    @Transaction
    suspend fun reserveAdditionalSideAtomic(
        spoolId: String,
        allocation: TagAllocationEntity,
    ): Boolean {
        val existing = getSpoolWithAllocations(spoolId) ?: return false
        if (existing.spool.status != SpoolStatus.ACTIVE) return false
        if (existing.allocations.any { it.side == allocation.side && it.state == AllocationState.WRITTEN }) {
            return false
        }
        if (!allocation.isMirroredSameUid &&
            existing.allocations.any { it.uidHex == allocation.uidHex && it.state in listOf(AllocationState.RESERVED, AllocationState.WRITTEN) }
        ) {
            return false
        }
        val conflicts = countCrossSpoolConflicts(
            spoolId = spoolId,
            uidHex = allocation.uidHex,
            trayGroupId = allocation.trayGroupId,
        )
        if (conflicts > 0) return false
        insertAllocation(allocation)
        updateSpoolTagCount(spoolId, maxOf(existing.spool.tagCount, allocation.side))
        return true
    }

    // A physical protocol tag may have older allocations in multiple formats. AMS UIDs
    // identify cloned dumps and must never be released by a physical-UID match here.
    @Transaction
    @Query(
        """
        SELECT * FROM spool_records
        WHERE status = 'ACTIVE' AND protocolId != 'AMS_COMPATIBLE'
          AND spoolId IN (
              SELECT spoolId FROM tag_allocations WHERE uidHex = :uidHex AND state = 'WRITTEN'
          )
        """
    )
    suspend fun findActiveProtocolSpoolsByUid(uidHex: String): List<SpoolWithAllocations>

    /** Record each verified physical tag immediately, preserving side one if the user stops early. */
    @Transaction
    suspend fun recordProtocolTag(spool: SpoolRecordEntity, allocation: TagAllocationEntity) {
        require(spool.protocolId != "AMS_COMPATIBLE" && spool.spoolId == allocation.spoolId)
        require(allocation.state == AllocationState.WRITTEN && allocation.side in 1..2)
        val now = requireNotNull(allocation.writtenAt)
        for ((previous, allocations) in findActiveProtocolSpoolsByUid(allocation.uidHex)) {
            check(previous.spoolId != spool.spoolId) { "Duplicate tag on the same spool" }
            val written = allocations.filter { it.state == AllocationState.WRITTEN }
            val replaced = written.filter { it.uidHex == allocation.uidHex }
            for (old in replaced) {
                insertAllocation(old.copy(state = AllocationState.RECLAIMED, reclaimedAt = now))
            }
            val remaining = written.size - replaced.size
            updateSpoolTagCount(previous.spoolId, remaining)
            if (remaining == 0) markSpoolEmpty(previous.spoolId, now)
        }
        if (allocation.side == 1) {
            insertSpool(spool.copy(tagCount = 1))
        } else {
            val current = checkNotNull(getSpoolWithAllocations(spool.spoolId))
            check(current.spool.protocolId == spool.protocolId && current.spool.status == SpoolStatus.ACTIVE)
            check(current.allocations.any { it.side == 1 && it.state == AllocationState.WRITTEN })
            updateSpoolTagCount(spool.spoolId, 2)
        }
        insertAllocations(listOf(allocation))
    }

    @Transaction
    suspend fun markSpoolEmptyAndReclaim(spoolId: String, nowMs: Long) {
        markSpoolEmpty(spoolId, nowMs)
        reclaimSpoolAllocations(spoolId, nowMs)
    }

    @Transaction
    suspend fun finishEarlySingleTag(spoolId: String) {
        deleteReservedAllocation(spoolId, side = 2)
        updateSpoolTagCount(spoolId, tagCount = 1)
    }
}
