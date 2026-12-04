/*
 * Copyright 2026 Bambu SnapTap Contributors
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at http://www.apache.org/licenses/LICENSE-2.0
 */
package com.bambusnaptap.domain

import com.bambusnaptap.data.CatalogData
import com.bambusnaptap.data.CatalogRepository
import com.bambusnaptap.data.DumpEntry
import com.bambusnaptap.data.FilamentVariant
import com.bambusnaptap.data.db.AllocationState
import com.bambusnaptap.data.db.SpoolLedgerDao
import com.bambusnaptap.data.db.SpoolRecordEntity
import com.bambusnaptap.data.db.SpoolStatus
import com.bambusnaptap.data.db.SpoolWithAllocations
import com.bambusnaptap.data.db.TagAllocationEntity
import com.bambusnaptap.data.db.UidLastReclaimed
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream

class UidAllocatorTest {

    private class FakeSpoolLedgerDao : SpoolLedgerDao {
        private val spools = LinkedHashMap<String, SpoolRecordEntity>()
        private val allocs = ArrayList<TagAllocationEntity>()
        private var nextId = 1L
        private val changeTick = MutableStateFlow(0)

        private fun notifyChange() {
            changeTick.value += 1
        }

        private fun snapshotAll(): List<SpoolWithAllocations> =
            spools.values.sortedByDescending { it.createdAt }.map { s ->
                SpoolWithAllocations(s, allocs.filter { it.spoolId == s.spoolId })
            }

        override fun observeAllSpools(): Flow<List<SpoolWithAllocations>> =
            changeTick.map { snapshotAll() }

        override fun observeActiveSpools(): Flow<List<SpoolWithAllocations>> =
            changeTick.map { snapshotAll().filter { it.spool.status == SpoolStatus.ACTIVE } }

        override suspend fun getAllSpools(): List<SpoolWithAllocations> = snapshotAll()

        override suspend fun getActiveSpoolsForVariant(variantId: String): List<SpoolWithAllocations> =
            spools.values
                .filter { it.variantId == variantId && it.status == SpoolStatus.ACTIVE }
                .sortedBy { it.createdAt }
                .map { s -> SpoolWithAllocations(s, allocs.filter { it.spoolId == s.spoolId }) }

        override suspend fun getSpoolWithAllocations(spoolId: String): SpoolWithAllocations? =
            spools[spoolId]?.let { s -> SpoolWithAllocations(s, allocs.filter { it.spoolId == spoolId }) }

        override suspend fun getActiveAllocations(): List<TagAllocationEntity> =
            allocs.filter { a ->
                spools[a.spoolId]?.status == SpoolStatus.ACTIVE &&
                    a.state in listOf(AllocationState.RESERVED, AllocationState.WRITTEN)
            }

        override suspend fun getLastReclaimedAtByUid(): List<UidLastReclaimed> =
            allocs.filter { it.state == AllocationState.RECLAIMED }
                .groupBy { it.uidHex }
                .map { (uid, rows) -> UidLastReclaimed(uid, rows.mapNotNull { it.reclaimedAt }.maxOrNull()) }

        override suspend fun findActiveAllocationByUid(uidHex: String): TagAllocationEntity? =
            getActiveAllocations().lastOrNull { it.uidHex == uidHex }

        override suspend fun findLatestAllocationByUid(uidHex: String): TagAllocationEntity? =
            allocs.lastOrNull { it.uidHex == uidHex }

        override suspend fun getSpoolRecord(spoolId: String): SpoolRecordEntity? = spools[spoolId]

        override suspend fun countCrossSpoolConflicts(spoolId: String, uidHex: String, trayGroupId: Int): Int =
            getActiveAllocations().count { a ->
                a.spoolId != spoolId && (a.uidHex == uidHex || a.trayGroupId == trayGroupId)
            }

        override suspend fun insertSpool(spool: SpoolRecordEntity) {
            spools[spool.spoolId] = spool
            notifyChange()
        }

        override suspend fun insertAllocations(allocations: List<TagAllocationEntity>) {
            for (a in allocations) {
                allocs += a.copy(allocId = nextId++)
            }
            notifyChange()
        }

        override suspend fun insertAllocation(allocation: TagAllocationEntity): Long {
            allocs.removeAll { it.spoolId == allocation.spoolId && it.side == allocation.side }
            val id = nextId++
            allocs += allocation.copy(allocId = id)
            notifyChange()
            return id
        }

        override suspend fun updateAllocationState(spoolId: String, side: Int, state: String, writtenAt: Long?) {
            for (i in allocs.indices) {
                if (allocs[i].spoolId == spoolId && allocs[i].side == side) {
                    allocs[i] = allocs[i].copy(state = state, writtenAt = writtenAt)
                }
            }
            notifyChange()
        }

        override suspend fun deleteReservedAllocation(spoolId: String, side: Int) {
            allocs.removeAll { it.spoolId == spoolId && it.side == side && it.state == AllocationState.RESERVED }
            notifyChange()
        }

        override suspend fun updateSpoolTagCount(spoolId: String, tagCount: Int) {
            spools[spoolId]?.let { spools[spoolId] = it.copy(tagCount = tagCount) }
            notifyChange()
        }

        override suspend fun markSpoolEmpty(spoolId: String, emptiedAt: Long) {
            spools[spoolId]?.let { spools[spoolId] = it.copy(status = SpoolStatus.EMPTY, emptiedAt = emptiedAt) }
            notifyChange()
        }

        override suspend fun reclaimSpoolAllocations(spoolId: String, reclaimedAt: Long) {
            for (i in allocs.indices) {
                if (allocs[i].spoolId == spoolId && allocs[i].state in listOf(AllocationState.RESERVED, AllocationState.WRITTEN)) {
                    allocs[i] = allocs[i].copy(state = AllocationState.RECLAIMED, reclaimedAt = reclaimedAt)
                }
            }
            notifyChange()
        }

        override suspend fun reclaimAllocationsByUid(uidHex: String, reclaimedAt: Long): Int {
            var count = 0
            for (i in allocs.indices) {
                if (allocs[i].uidHex == uidHex && allocs[i].state in listOf(AllocationState.RESERVED, AllocationState.WRITTEN)) {
                    allocs[i] = allocs[i].copy(state = AllocationState.RECLAIMED, reclaimedAt = reclaimedAt)
                    count++
                }
            }
            notifyChange()
            return count
        }

        override suspend fun updateSpoolNote(spoolId: String, note: String?) {
            spools[spoolId]?.let { spools[spoolId] = it.copy(note = note) }
            notifyChange()
        }

        override suspend fun deleteSpool(spoolId: String) {
            spools.remove(spoolId)
            allocs.removeAll { it.spoolId == spoolId }
            notifyChange()
        }
    }

    private fun buildRepo(variants: List<FilamentVariant>): CatalogRepository {
        val data = CatalogData(
            schemaVersion = 1,
            upstreamCommit = "test1234",
            builtAt = "2026-12-04T00:00:00Z",
            dumpCount = variants.sumOf { it.dumps.size },
            variants = variants,
        )
        val bytes = Json.encodeToString(CatalogData.serializer(), data).toByteArray(Charsets.UTF_8)
        return CatalogRepository { ByteArrayInputStream(bytes) }
    }

    private val richVariant = FilamentVariant(
        id = "PLA/PLA Basic/Orange",
        category = "PLA",
        material = "PLA Basic",
        nameEn = "Orange",
        nameZh = "橙色",
        colorsRgba = listOf("FF6A13FF"),
        colorsLab = listOf(listOf(63.03, 53.39, 68.31)),
        naturalPairCount = 1,
        dumps = listOf(
            // Group 10: 3 dumps (1000g) -> P=1; 3rd dump MUST NOT count as a singleton!
            DumpEntry(0, "AA000001", trayGroupId = 10, weightG = 1000),
            DumpEntry(1, "AA000002", trayGroupId = 10, weightG = 1000),
            DumpEntry(2, "AA000003", trayGroupId = 10, weightG = 1000),
            // 3 distinct singletons -> S=3
            DumpEntry(3, "BB000001", trayGroupId = 11, weightG = 1000),
            DumpEntry(4, "BB000002", trayGroupId = 12, weightG = 1000),
            DumpEntry(5, "CC000001", trayGroupId = 13, weightG = 250),
        ),
    )

    private val singleDumpVariant = FilamentVariant(
        id = "PA/PA6-GF/Lime",
        category = "PA",
        material = "PA6-GF",
        nameEn = "Lime",
        nameZh = "青柠绿",
        colorsRgba = listOf("92C83EFF"),
        colorsLab = listOf(listOf(75.0, -35.0, 55.0)),
        naturalPairCount = 0,
        dumps = listOf(DumpEntry(10, "FA056BFE", trayGroupId = 99, weightG = 1000)),
    )

    @Test
    fun capacityFormula_countsDistinctTrayGroupSingletonsAccurately() = runTest {
        val dao = FakeSpoolLedgerDao()
        val allocator = UidAllocator(buildRepo(listOf(richVariant)), dao)

        val cap = allocator.computeCapacity(richVariant)
        // Group 10 has 3 dumps (P=1); Groups 11, 12, 13 have 1 dump each (S=3).
        // maxNewDualTagSpools = 1 + floor(3/2) = 2 (NOT 1 + floor(4/2) = 3!)
        // maxNewSingleTagSpools = 1 + 3 = 4
        assertEquals(1, cap.freeNaturalPairs)
        assertEquals(3, cap.freeSingletons)
        assertEquals(2, cap.maxNewDualTagSpools)
        assertEquals(4, cap.maxNewSingleTagSpools)
    }

    @Test
    fun dualTagAllocation_prefersFactoryPairThenDisjointPairWithZeroCrossSpoolCollision() = runTest {
        val dao = FakeSpoolLedgerDao()
        val allocator = UidAllocator(buildRepo(listOf(richVariant)), dao)

        // Spool #1: must receive natural factory sibling pair (group 10: AA000001 + AA000002)
        val p1 = allocator.planAndReserveSpool(richVariant, tagCount = 2, accessMode = "878787")
        assertTrue(p1 is AllocationPlan.Ready)
        val r1 = p1 as AllocationPlan.Ready
        assertTrue(r1.isNaturalFactoryPair)
        assertEquals(10, r1.tags[0].dump.trayGroupId)
        assertEquals(10, r1.tags[1].dump.trayGroupId)
        assertNotEquals(r1.tags[0].dump.uidHex, r1.tags[1].dump.uidHex)

        // Spool #2 (AMS Auto-Refill): must NOT touch group 10's 3rd dump (AA000003)!
        // Must receive disjoint 1000g singletons (groups 11 & 12: BB000001 + BB000002)
        val p2 = allocator.planAndReserveSpool(richVariant, tagCount = 2, accessMode = "878787")
        assertTrue(p2 is AllocationPlan.Ready)
        val r2 = p2 as AllocationPlan.Ready
        assertFalse(r2.isNaturalFactoryPair)
        assertEquals(setOf(11, 12), r2.tags.map { it.dump.trayGroupId }.toSet())
        assertFalse(r2.isSampleWeightFallback)

        // Spool #3: only 1 singleton (CC000001, group 13) left -> ScarceSingleDump
        val p3 = allocator.planAndReserveSpool(richVariant, tagCount = 2, accessMode = "878787")
        assertTrue(p3 is AllocationPlan.ScarceSingleDump)
        assertEquals("CC000001", (p3 as AllocationPlan.ScarceSingleDump).onlyDump.uidHex)
    }

    @Test
    fun singleDumpVariant_downgradesByDefaultAndBlocksSecondSpoolWhenMirrored() = runTest {
        val dao = FakeSpoolLedgerDao()
        val allocator = UidAllocator(buildRepo(listOf(singleDumpVariant)), dao)

        // Default dual-tag request on 1-dump variant -> ScarceSingleDump
        val scarce = allocator.planAndReserveSpool(singleDumpVariant, tagCount = 2, accessMode = "8F0787")
        assertTrue(scarce is AllocationPlan.ScarceSingleDump)
        assertTrue((scarce as AllocationPlan.ScarceSingleDump).isUpstreamOnlyOne)

        // Opt-in same-spool mirror succeeds for Spool #1
        val mirrored = allocator.planAndReserveSpool(
            singleDumpVariant,
            tagCount = 2,
            accessMode = "8F0787",
            allowSameSpoolMirror = true,
            forceMirrorOnSingleDump = true,
        )
        assertTrue(mirrored is AllocationPlan.Ready)
        val ready = mirrored as AllocationPlan.Ready
        assertEquals(2, ready.tags.size)
        assertTrue(ready.tags.all { it.isMirroredSameUid && it.dump.uidHex == "FA056BFE" })

        // Second active spool MUST be blocked (Exhausted)
        val second = allocator.planAndReserveSpool(
            singleDumpVariant,
            tagCount = 1,
            accessMode = "8F0787",
            allowSameSpoolMirror = true,
        )
        assertTrue(second is AllocationPlan.Exhausted)
    }

    @Test
    fun reclamationLruAndAddSecondFactorySiblingTag() = runTest {
        val dao = FakeSpoolLedgerDao()
        val allocator = UidAllocator(buildRepo(listOf(richVariant)), dao)

        // Single-tag picks singleton BB000001 first (preserving natural factory pair group 10!)
        val s1 = allocator.planAndReserveSpool(richVariant, tagCount = 1, accessMode = "8F0787", nowMs = 100L) as AllocationPlan.Ready
        assertEquals("BB000001", s1.tags[0].dump.uidHex)
        allocator.markTagWritten(s1.spoolId, side = 1, nowMs = 110L)

        // Reclaim s1 -> BB000001 goes to LRU tail; next single-tag must prefer never-used BB000002 over reclaimed BB000001
        allocator.markSpoolEmptyAndReclaim(s1.spoolId, nowMs = 200L)
        val s2 = allocator.planAndReserveSpool(richVariant, tagCount = 1, accessMode = "8F0787", nowMs = 300L) as AllocationPlan.Ready
        assertEquals("BB000002", s2.tags[0].dump.uidHex)

        // Reserve dual-tag (group 10), finish early after Tag 1 -> Tag 2 freed, then add 2nd tag grabs exact factory sibling!
        val dual = allocator.planAndReserveSpool(richVariant, tagCount = 2, accessMode = "8F0787", nowMs = 400L) as AllocationPlan.Ready
        allocator.markTagWritten(dual.spoolId, side = 1, nowMs = 410L)
        allocator.finishEarlyAfterFirstTag(dual.spoolId)
        assertTrue(allocator.hasFactorySiblingForSpool(dao.getSpoolWithAllocations(dual.spoolId)!!))

        val secondTag = allocator.planAndReserveSecondTagForSpool(dual.spoolId)
        assertNotNull(secondTag)
        assertEquals(10, secondTag!!.dump.trayGroupId)
        assertNotEquals(dual.tags[0].dump.uidHex, secondTag.dump.uidHex)

        // Inspector CUID wipe reclaims active UID
        assertTrue(allocator.reclaimWipedCuidUid(dual.tags[0].dump.uidHex, nowMs = 500L))
    }
}
