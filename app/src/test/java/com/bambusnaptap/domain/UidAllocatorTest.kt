/*
 * Copyright 2026 Bambu SnapTap Contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 * Licensed under the GNU General Public License v3.0 (see LICENSE).
 */
package com.bambusnaptap.domain

import com.bambusnaptap.data.CatalogData
import com.bambusnaptap.data.CatalogRepository
import com.bambusnaptap.data.DumpEntry
import com.bambusnaptap.data.DumpStore
import com.bambusnaptap.data.FilamentVariant
import com.bambusnaptap.data.db.AllocationState
import com.bambusnaptap.data.db.SpoolLedgerDao
import com.bambusnaptap.data.db.SpoolRecordEntity
import com.bambusnaptap.data.db.SpoolStatus
import com.bambusnaptap.data.db.SpoolWithAllocations
import com.bambusnaptap.data.db.TagAllocationEntity
import com.bambusnaptap.data.db.UidLastReclaimed
import com.bambusnaptap.data.db.UserImportedDumpDao
import com.bambusnaptap.data.db.UserImportedDumpEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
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

        override suspend fun findActiveProtocolSpoolsByUid(uidHex: String) = snapshotAll().filter { (spool, rows) ->
            spool.protocolId != "AMS_COMPATIBLE" && spool.status == SpoolStatus.ACTIVE &&
                rows.any { it.uidHex == uidHex && it.state == AllocationState.WRITTEN }
        }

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

        override suspend fun findActiveSpoolIdsByUid(uidHex: String): List<String> =
            getActiveAllocations().filter { it.uidHex == uidHex }.map { it.spoolId }.distinct()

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
                if (allocs[i].spoolId == spoolId && allocs[i].side == side && allocs[i].state == AllocationState.RESERVED) {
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

        override suspend fun deleteStaleUnwrittenReservedSpools(): Int {
            val staleIds = spools.values
                .filter { s ->
                    s.status == SpoolStatus.ACTIVE &&
                        allocs.none { it.spoolId == s.spoolId && it.state == AllocationState.WRITTEN }
                }
                .map { it.spoolId }
            for (id in staleIds) {
                spools.remove(id)
                allocs.removeAll { it.spoolId == id }
            }
            if (staleIds.isNotEmpty()) notifyChange()
            return staleIds.size
        }

        override suspend fun deleteOrphanedReservedAllocations(): Int {
            val before = allocs.size
            allocs.removeAll { it.state == AllocationState.RESERVED }
            val removed = before - allocs.size
            if (removed > 0) notifyChange()
            return removed
        }

        override suspend fun syncActiveSpoolTagCounts() {
            for ((id, spool) in spools) {
                if (spool.status == SpoolStatus.ACTIVE) {
                    val writtenCount = allocs.count { it.spoolId == id && it.state == AllocationState.WRITTEN }
                    spools[id] = spool.copy(tagCount = writtenCount)
                }
            }
            notifyChange()
        }
    }

    @Test fun protocolOverwriteRetiresOnlyTheMatchingPhysicalSideAndKeepsHistory() = runTest {
        val dao = FakeSpoolLedgerDao()
        val old = SpoolRecordEntity("old", "pla", SpoolStatus.ACTIVE, 1, "", 1, protocolId = "CREALITY_CFS")
        val first = TagAllocationEntity(spoolId = "old", side = 1, dumpIndex = -1, uidHex = "A1",
            trayGroupId = 0, weightG = 500, state = AllocationState.WRITTEN, writtenAt = 1)
        dao.insertSpool(old.copy(spoolId = "ams", protocolId = "AMS_COMPATIBLE"))
        dao.insertAllocation(first.copy(spoolId = "ams"))
        dao.recordProtocolTag(old, first)
        dao.recordProtocolTag(old, first.copy(side = 2, uidHex = "B2"))
        val next = old.copy(spoolId = "new", protocolId = "QIDI_BOX")
        dao.recordProtocolTag(next, first.copy(spoolId = "new", writtenAt = 2))
        val partial = checkNotNull(dao.getSpoolWithAllocations("old"))
        assertEquals(SpoolStatus.ACTIVE, partial.spool.status)
        assertEquals(1, partial.spool.tagCount)
        assertEquals(2L, partial.allocations.single { it.side == 1 }.reclaimedAt)
        assertEquals(AllocationState.WRITTEN, partial.allocations.single { it.side == 2 }.state)
        dao.recordProtocolTag(next.copy(spoolId = "third"), first.copy(spoolId = "third", uidHex = "B2", writtenAt = 3))
        val retired = checkNotNull(dao.getSpoolWithAllocations("old"))
        assertEquals(SpoolStatus.EMPTY, retired.spool.status)
        assertEquals(0, retired.spool.tagCount)
        assertEquals(3L, retired.spool.emptiedAt)
        assertTrue(retired.allocations.all { it.state == AllocationState.RECLAIMED })
        assertEquals("new", dao.findActiveProtocolSpoolsByUid("A1").single().spool.spoolId)
        assertEquals(AllocationState.WRITTEN, dao.getSpoolWithAllocations("ams")!!.allocations.single().state)
    }

    private class FakeUserImportedDumpDao : UserImportedDumpDao {
        private val rows = LinkedHashMap<String, UserImportedDumpEntity>()
        private val tick = MutableStateFlow(0)

        override fun observeAll(): Flow<List<UserImportedDumpEntity>> =
            tick.map { rows.values.sortedByDescending { it.importedAt } }

        override fun observeCount(): Flow<Int> = tick.map { rows.size }

        override suspend fun getAll(): List<UserImportedDumpEntity> =
            rows.values.sortedBy { it.importedAt }

        override suspend fun getByVariant(variantId: String): List<UserImportedDumpEntity> =
            rows.values.filter { it.variantId == variantId }.sortedBy { it.importedAt }

        override suspend fun getByUid(uidHex: String): UserImportedDumpEntity? =
            rows[uidHex.uppercase()]

        override suspend fun findTrayGroupIdByTrayUid(trayUidHex: String): Int? =
            rows.values.firstOrNull { it.trayUidHex == trayUidHex }?.trayGroupId

        override suspend fun getMinTrayGroupId(): Int? =
            rows.values.minOfOrNull { it.trayGroupId }

        override suspend fun insert(entity: UserImportedDumpEntity) {
            val key = entity.uidHex.uppercase()
            require(key !in rows) { "Duplicate uidHex=$key" }
            rows[key] = entity
            tick.value += 1
        }

        override suspend fun deleteByUid(uidHex: String): Int {
            val removed = rows.remove(uidHex.uppercase()) != null
            if (removed) tick.value += 1
            return if (removed) 1 else 0
        }
    }

    private fun buildValidData48(
        uidBytes: ByteArray,
        trayUidBytes: ByteArray,
        corruptBcc: Boolean = false,
        sak: Byte = 0x08,
        blankCoreSlot: Int = -1,
        blankRsa: Boolean = false,
    ): ByteArray {
        val raw = ByteArray(DumpStore.RECORD_STRIDE)
        uidBytes.copyInto(raw, 0)
        val bcc = (uidBytes[0].toInt() xor uidBytes[1].toInt() xor uidBytes[2].toInt() xor uidBytes[3].toInt()).toByte()
        raw[4] = if (corruptBcc) (bcc.toInt() xor 0xFF).toByte() else bcc
        raw[5] = sak
        raw[6] = 0x04
        raw[7] = 0x00
        // Populate required core blocks (slots 1,2,3,4,5,7,9)
        for (slot in intArrayOf(1, 2, 3, 4, 5, 9)) {
            raw[slot * 16] = 0x42
        }
        // Block 9 (sector 2, block 1) lives at Data48 slot 7 (offset 7 * 16 = 112)
        trayUidBytes.copyInto(raw, 7 * 16)
        if (blankCoreSlot >= 0) {
            raw.fill(0, blankCoreSlot * 16, (blankCoreSlot + 1) * 16)
        }
        if (!blankRsa) {
            raw[30 * 16] = 0x01
            raw[30 * 16 + 1] = 0xAA.toByte()
        }
        return raw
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

    @Test
    fun importGenuineDump_unlocksZeroDumpVariantAndPairsOppositeFlanges() = runTest {
        val officialZeroDump = FilamentVariant(
            id = "PETG/PETG Matte/Yellow",
            category = "PETG",
            material = "PETG Matte",
            nameEn = "Yellow",
            nameZh = "黄色",
            colorsRgba = listOf("FFD100FF"),
            colorsLab = listOf(listOf(85.0, 2.0, 84.0)),
            isOfficial = true,
            closestWritableVariantId = "PETG/PETG HF/Yellow",
            dumps = emptyList(),
        )
        val dao = FakeSpoolLedgerDao()
        val importDao = FakeUserImportedDumpDao()
        val allocator = UidAllocator(buildRepo(listOf(richVariant, officialZeroDump)), dao, importDao)

        // Initially 0-dump official variant is NOT writable
        val initialCap = allocator.computeCapacity(officialZeroDump)
        assertFalse(initialCap.isWritable)
        assertEquals(0, initialCap.totalDumps)
        assertEquals(0, initialCap.importedDumps)
        assertTrue(allocator.planAndReserveSpool(officialZeroDump, 1, "8F0787") is AllocationPlan.Exhausted)

        // Reject invalid length, invalid BCC, invalid SAK, blank core block, blank RSA signature, and uninitialized storage (APP-P1-7)
        val uninitAlloc = UidAllocator(buildRepo(listOf(richVariant, officialZeroDump)), dao, importedDumpDao = null)
        val uninitRes = uninitAlloc.importGenuineDump(ByteArray(768), officialZeroDump.id, 1000) as ImportDumpResult.Invalid
        assertEquals(ImportDumpErrorKind.STORAGE_NOT_INITIALIZED, uninitRes.errorKind)

        val badLenRes = allocator.importGenuineDump(ByteArray(100), officialZeroDump.id, 1000) as ImportDumpResult.Invalid
        assertEquals(ImportDumpErrorKind.INVALID_LENGTH, badLenRes.errorKind)
        val badBcc = buildValidData48(byteArrayOf(0x11, 0x22, 0x33, 0x44), ByteArray(16) { 0x5A }, corruptBcc = true)
        assertEquals(ImportDumpErrorKind.INVALID_BCC, (allocator.importGenuineDump(badBcc, officialZeroDump.id, 1000) as ImportDumpResult.Invalid).errorKind)
        val badSak = buildValidData48(byteArrayOf(0x11, 0x22, 0x33, 0x44), ByteArray(16) { 0x5A }, sak = 0x20)
        assertEquals(ImportDumpErrorKind.INVALID_SAK, (allocator.importGenuineDump(badSak, officialZeroDump.id, 1000) as ImportDumpResult.Invalid).errorKind)
        val blankBlock9 = buildValidData48(byteArrayOf(0x11, 0x22, 0x33, 0x44), ByteArray(16) { 0x5A }, blankCoreSlot = 7)
        assertEquals(ImportDumpErrorKind.BLANK_CORE_BLOCK, (allocator.importGenuineDump(blankBlock9, officialZeroDump.id, 1000) as ImportDumpResult.Invalid).errorKind)
        val blankRsa = buildValidData48(byteArrayOf(0x11, 0x22, 0x33, 0x44), ByteArray(16) { 0x5A }, blankRsa = true)
        assertEquals(ImportDumpErrorKind.BLANK_RSA_SIGNATURE, (allocator.importGenuineDump(blankRsa, officialZeroDump.id, 1000) as ImportDumpResult.Invalid).errorKind)

        // Reject bundled UID duplicate (AA000001 belongs to richVariant)
        val bundledDup = buildValidData48(byteArrayOf(0xAA.toByte(), 0x00, 0x00, 0x01), ByteArray(16) { 0x11 })
        val dupBundledRes = allocator.importGenuineDump(bundledDup, officialZeroDump.id, 1000)
        assertTrue(dupBundledRes is ImportDumpResult.AlreadyExists && dupBundledRes.source == "BUNDLED")

        // Import Side A of genuine spool -> negative trayGroupId = -1
        val sharedTray = ByteArray(16) { (0xC0 + it).toByte() }
        val sideA = buildValidData48(byteArrayOf(0x12, 0x34, 0x56, 0x78), sharedTray)
        val impA = allocator.importGenuineDump(sideA, officialZeroDump.id, 1000, nowMs = 1000L)
        assertTrue(impA is ImportDumpResult.Imported)
        assertEquals(-1, (impA as ImportDumpResult.Imported).trayGroupId)
        assertTrue(allocator.isUidKnown("12345678"))
        assertEquals(setOf(officialZeroDump.id), allocator.getImportedVariantIds())
        assertEquals(1, allocator.observeImportedDumpCount().first())

        // Duplicate import of Side A -> AlreadyExists(IMPORTED)
        val dupImp = allocator.importGenuineDump(sideA, officialZeroDump.id, 1000)
        assertTrue(dupImp is ImportDumpResult.AlreadyExists && dupImp.source == "IMPORTED")

        // Import opposite flange Side B sharing the SAME Block 9 tray_uid -> reuses trayGroupId = -1!
        val sideB = buildValidData48(byteArrayOf(0x87.toByte(), 0x65, 0x43, 0x21), sharedTray)
        val impB = allocator.importGenuineDump(sideB, officialZeroDump.id, 1000, nowMs = 2000L)
        assertTrue(impB is ImportDumpResult.Imported)
        assertEquals(-1, (impB as ImportDumpResult.Imported).trayGroupId)

        // Capacity now shows writable with 1 natural factory pair from local imports!
        val unlockedCap = allocator.computeCapacity(officialZeroDump)
        assertTrue(unlockedCap.isWritable)
        assertEquals(2, unlockedCap.totalDumps)
        assertEquals(2, unlockedCap.importedDumps)
        assertEquals(1, unlockedCap.freeNaturalPairs)
        assertEquals(1, unlockedCap.maxNewDualTagSpools)

        // Dual-tag allocation immediately uses the imported natural factory pair with dumpIndex = -1
        val plan = allocator.planAndReserveSpool(officialZeroDump, tagCount = 2, accessMode = "878787")
        assertTrue(plan is AllocationPlan.Ready)
        val ready = plan as AllocationPlan.Ready
        assertTrue(ready.isNaturalFactoryPair)
        assertEquals(2, ready.tags.size)
        assertTrue(ready.tags.all { it.dump.isUserImported && it.dump.dumpIndex == DumpStore.IMPORTED_DUMP_INDEX })
        assertTrue(ready.tags.all { it.dump.trayGroupId == -1 })
    }

    @Test
    fun purgeStaleUnwrittenReservedSpools_andPrefetchLedgerSnapshot_workAccurately() = runTest {
        val dao = FakeSpoolLedgerDao()
        val allocator = UidAllocator(buildRepo(listOf(richVariant)), dao)

        // Spool 1: reserved only (process killed before NFC write) -> stale orphan!
        val stale = allocator.planAndReserveSpool(richVariant, tagCount = 2, accessMode = "8F0787", nowMs = 100L) as AllocationPlan.Ready
        // Spool 2: reserved + side 1 written, side 2 early-finished -> has factory sibling available? (uses singletons BB000001+BB000002)
        val written = allocator.planAndReserveSpool(richVariant, tagCount = 1, accessMode = "8F0787", nowMs = 200L) as AllocationPlan.Ready
        allocator.markTagWritten(written.spoolId, side = 1, nowMs = 210L)

        // Bug #4c startup hygiene purges Spool 1 only, freeing group 10 back to the pool!
        val purged = allocator.purgeStaleUnwrittenReservedSpools()
        assertEquals(1, purged)
        assertEquals(null, dao.getSpoolWithAllocations(stale.spoolId))
        assertNotNull(dao.getSpoolWithAllocations(written.spoolId))

        // Reserve a factory-pair spool, write side 1, early-finish -> now group 10 has a live factory sibling!
        val factoryOneSide = allocator.planAndReserveSpool(richVariant, tagCount = 2, accessMode = "8F0787", nowMs = 300L) as AllocationPlan.Ready
        allocator.markTagWritten(factoryOneSide.spoolId, side = 1, nowMs = 310L)
        allocator.finishEarlyAfterFirstTag(factoryOneSide.spoolId)

        // Bug #16 zero-N+1 batch prefetcher reports exact capacity & factory-sibling eligibility
        val allSpools = dao.getAllSpools()
        val snap = allocator.prefetchLedgerSnapshot(
            spools = allSpools,
            variantsById = mapOf(richVariant.id to richVariant),
        )
        assertTrue(factoryOneSide.spoolId in snap.factorySiblingSpoolIds)
        assertFalse(written.spoolId in snap.factorySiblingSpoolIds)
        val cap = snap.capacityByVariant[richVariant.id]
        assertNotNull(cap)
        assertEquals(2, cap!!.activeSpoolCount)
        assertEquals(2, cap.freeDumps) // BB000002 (group 12) + CC000001 (group 13); group 10 & 11 are active
    }

    @Test
    fun appP1_1_and_P1_2_and_P2_3_orphanSide2Cleanup_noResurrection_andMultiSpoolCuidReclaim() = runTest {
        val dao = FakeSpoolLedgerDao()
        val allocator = UidAllocator(buildRepo(listOf(richVariant, singleDumpVariant)), dao)

        // APP-P1-2: Process death after writing Side 1 while Side 2 is still RESERVED
        val midWrite = allocator.planAndReserveSpool(richVariant, tagCount = 2, accessMode = "878787", nowMs = 100L) as AllocationPlan.Ready
        allocator.markTagWritten(midWrite.spoolId, side = 1, nowMs = 110L)
        // Simulate process restart startup cleanup: orphan Side 2 RESERVED must be deleted & tagCount synced to 1!
        val purged = allocator.purgeStaleUnwrittenReservedSpools()
        assertEquals(1, purged)
        val afterRestart = dao.getSpoolWithAllocations(midWrite.spoolId)!!
        assertEquals(1, afterRestart.spool.tagCount)
        assertEquals(1, afterRestart.allocations.size)
        assertEquals(AllocationState.WRITTEN, afterRestart.allocations.first().state)

        // APP-P1-1: Calling updateAllocationState on an already-RECLAIMED side MUST NOT resurrect it!
        allocator.markSpoolEmptyAndReclaim(midWrite.spoolId, nowMs = 200L)
        allocator.markTagWritten(midWrite.spoolId, side = 1, nowMs = 210L)
        assertEquals(AllocationState.RECLAIMED, dao.getSpoolWithAllocations(midWrite.spoolId)!!.allocations.first().state)

        // APP-P2-3: Multi-spool CUID wipe with forceReuse transitions ALL affected active spools to EMPTY!
        val sp1 = allocator.planAndReserveSpool(singleDumpVariant, tagCount = 1, accessMode = "8F0787", nowMs = 300L) as AllocationPlan.Ready
        allocator.markTagWritten(sp1.spoolId, side = 1, nowMs = 310L)
        val sp2 = allocator.planAndReserveSpool(
            singleDumpVariant, tagCount = 1, accessMode = "8F0787", forceReuseOldestActive = true, nowMs = 320L
        ) as AllocationPlan.Ready
        allocator.markTagWritten(sp2.spoolId, side = 1, nowMs = 330L)

        assertTrue(allocator.reclaimWipedCuidUid("FA056BFE", nowMs = 400L))
        assertEquals(SpoolStatus.EMPTY, dao.getSpoolRecord(sp1.spoolId)!!.status)
        assertEquals(SpoolStatus.EMPTY, dao.getSpoolRecord(sp2.spoolId)!!.status)
    }

    @Test
    fun appP2_3_importingSide2OfBundledSpool_reusesBundledPositiveTrayGroupId() = runTest {
        val sharedTray = ByteArray(16) { (0x50 + it).toByte() }
        val bundledSide1Bytes = buildValidData48(byteArrayOf(0xFA.toByte(), 0x05, 0x6B, 0xFE.toByte()), sharedTray)
        val header = java.nio.ByteBuffer.allocate(DumpStore.HEADER_SIZE).order(java.nio.ByteOrder.LITTLE_ENDIAN).apply {
            put("BSRF".toByteArray(Charsets.US_ASCII))
            putShort(1)
            putShort(768)
            putInt(1)
            putInt(0)
            put("test1234".toByteArray(Charsets.US_ASCII))
            putInt(0)
            putInt(0)
        }.array()
        val bin = header + bundledSide1Bytes
        val bundledVariant = singleDumpVariant.copy(
            dumps = listOf(DumpEntry(dumpIndex = 0, uidHex = "FA056BFE", trayGroupId = 99, weightG = 1000))
        )
        val dao = FakeSpoolLedgerDao()
        val importDao = FakeUserImportedDumpDao()
        val dumpStore = DumpStore({ ByteArrayInputStream(bin) }, importDao)
        val allocator = UidAllocator(buildRepo(listOf(bundledVariant)), dao, importDao, dumpStore)

        val side2Bytes = buildValidData48(byteArrayOf(0x11, 0x22, 0x33, 0x44), sharedTray)
        val res = allocator.importGenuineDump(side2Bytes, bundledVariant.id, 1000)
        assertTrue(res is ImportDumpResult.Imported)
        assertEquals("Side 2 sharing bundled Block 9 tray_uid must reuse bundled trayGroupId=99", 99, (res as ImportDumpResult.Imported).trayGroupId)

        val cap = allocator.computeCapacity(bundledVariant)
        assertEquals(1, cap.freeNaturalPairs)
        assertEquals(1, cap.maxNewDualTagSpools)
    }
}
