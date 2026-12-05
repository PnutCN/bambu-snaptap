/*
 * Copyright 2026 Bambu SnapTap Contributors
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at http://www.apache.org/licenses/LICENSE-2.0
 */
package com.bambusnaptap.domain

import com.bambusnaptap.data.CatalogRepository
import com.bambusnaptap.data.Data48Dump
import com.bambusnaptap.data.DumpEntry
import com.bambusnaptap.data.DumpStore
import com.bambusnaptap.data.FilamentVariant
import com.bambusnaptap.data.db.AllocationState
import com.bambusnaptap.data.db.SpoolLedgerDao
import com.bambusnaptap.data.db.SpoolRecordEntity
import com.bambusnaptap.data.db.SpoolStatus
import com.bambusnaptap.data.db.SpoolWithAllocations
import com.bambusnaptap.data.db.TagAllocationEntity
import com.bambusnaptap.data.db.UserImportedDumpDao
import com.bambusnaptap.data.db.UserImportedDumpEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import java.util.UUID

/**
 * Exact trayGroupId-aware capacity telemetry for a single filament variant (merging bundled +
 * locally user-imported genuine dumps).
 * - [freeNaturalPairs] (P): free distinct trayGroupIds with >= 2 free dumps (each yields 1 dual-tag spool).
 * - [freeSingletons] (S): free distinct trayGroupIds with == 1 free dump (every 2 yield 1 dual-tag spool).
 * - [maxNewDualTagSpools] = P + floor(S / 2).
 * - [maxNewSingleTagSpools] = P + S.
 */
data class VariantCapacity(
    val variantId: String,
    val totalDumps: Int,
    val freeDumps: Int,
    val freeNaturalPairs: Int,
    val freeSingletons: Int,
    val maxNewDualTagSpools: Int,
    val maxNewSingleTagSpools: Int,
    val preferredWeightAvailable: Boolean,
    val activeSpoolCount: Int,
    val isUpstreamSingleDump: Boolean,
    val importedDumps: Int = 0,
) {
    val isWritable: Boolean
        get() = totalDumps > 0
}

data class LedgerPrefetchSnapshot(
    val capacityByVariant: Map<String, VariantCapacity>,
    val factorySiblingSpoolIds: Set<String>,
)

data class PlannedTag(
    val side: Int,
    val dump: DumpEntry,
    val isMirroredSameUid: Boolean = false,
)

sealed class AllocationPlan {
    data class Ready(
        val spoolId: String,
        val variant: FilamentVariant,
        val tags: List<PlannedTag>,
        val isNaturalFactoryPair: Boolean,
        val weightTierG: Int,
        val isSampleWeightFallback: Boolean,
    ) : AllocationPlan()

    data class ScarceSingleDump(
        val variant: FilamentVariant,
        val onlyDump: DumpEntry,
        val isUpstreamOnlyOne: Boolean,
        val canMirrorSameSpool: Boolean,
    ) : AllocationPlan()

    data class Exhausted(
        val variant: FilamentVariant,
        val activeSpools: List<SpoolWithAllocations>,
        val oldestActiveSpool: SpoolWithAllocations?,
        val isUpstreamOnlyOne: Boolean,
    ) : AllocationPlan()
}

enum class ImportDumpErrorKind {
    STORAGE_NOT_INITIALIZED,
    INVALID_LENGTH,
    INVALID_BCC,
    INVALID_SAK,
    INVALID_ATQA,
    BLANK_CORE_BLOCK,
    BLANK_RSA_SIGNATURE,
}

sealed class ImportDumpResult {
    data class Imported(
        val uidHex: String,
        val variantId: String,
        val weightG: Int,
        val trayGroupId: Int,
    ) : ImportDumpResult()

    data class AlreadyExists(
        val uidHex: String,
        val source: String, // "BUNDLED" or "IMPORTED"
    ) : ImportDumpResult()

    data class Invalid(
        val reason: String,
        val errorKind: ImportDumpErrorKind = ImportDumpErrorKind.INVALID_LENGTH,
    ) : ImportDumpResult()
}

/**
 * Collision-free UID & Block 9 tray_uid allocator backed by Room [SpoolLedgerDao] and optional
 * [UserImportedDumpDao].
 * Guarantees that no two ACTIVE spools share a Card UID (uidHex) or Block 9 tray_uid (trayGroupId).
 */
class UidAllocator(
    private val catalogRepository: CatalogRepository,
    private val dao: SpoolLedgerDao,
    private val importedDumpDao: UserImportedDumpDao? = null,
    private val dumpStore: DumpStore? = null,
) {

    fun observeImportedDumpCount(): Flow<Int> =
        importedDumpDao?.observeCount() ?: flowOf(0)

    fun observeImportedDumps(): Flow<List<UserImportedDumpEntity>> =
        importedDumpDao?.observeAll() ?: flowOf(emptyList())

    suspend fun getImportedVariantIds(): Set<String> =
        importedDumpDao?.getAll()?.mapTo(HashSet()) { it.variantId } ?: emptySet()

    suspend fun isUidKnown(uidHex: String): Boolean {
        val norm = uidHex.trim().uppercase()
        if (catalogRepository.findByUid(norm) != null) return true
        return importedDumpDao?.getByUid(norm) != null
    }

    /**
     * Imports a user-scanned genuine Bambu 768-byte Data48 dump into Room so it immediately
     * unlocks cloning for official variants missing from the bundled community dump pool.
     */
    suspend fun importGenuineDump(
        rawData48: ByteArray,
        variantId: String,
        weightG: Int,
        nowMs: Long = System.currentTimeMillis(),
    ): ImportDumpResult {
        val importDao = importedDumpDao
            ?: return ImportDumpResult.Invalid(
                reason = "本地导入存储未初始化",
                errorKind = ImportDumpErrorKind.STORAGE_NOT_INITIALIZED,
            )
        val integrityError = DumpStore.validateRawData48Integrity(rawData48)
        if (integrityError != null) {
            return ImportDumpResult.Invalid(
                reason = integrityError,
                errorKind = classifyImportIntegrityError(rawData48),
            )
        }
        val dump = Data48Dump(dumpIndex = DumpStore.IMPORTED_DUMP_INDEX, rawBytes768 = rawData48.copyOf())
        val uidHex = dump.uidHex
        if (catalogRepository.findByUid(uidHex) != null) {
            return ImportDumpResult.AlreadyExists(uidHex = uidHex, source = "BUNDLED")
        }
        if (importDao.getByUid(uidHex) != null) {
            return ImportDumpResult.AlreadyExists(uidHex = uidHex, source = "IMPORTED")
        }
        val trayUidHex = dump.trayUidHex
        // 1) Reuse trayGroupId if opposite flange was already imported locally,
        // 2) Else check if opposite flange exists in bundled dumps for this variant (APP-P2-3),
        // 3) Else allocate a fresh negative trayGroupId (<= -1) disjoint from bundled groups (>= 1).
        val bundledGroupId = if (dumpStore != null) {
            catalogRepository.getVariantById(variantId)?.let { variant ->
                dumpStore.findBundledTrayGroupIdByTrayUid(variant, trayUidHex)
            }
        } else {
            null
        }
        val trayGroupId = importDao.findTrayGroupIdByTrayUid(trayUidHex)
            ?: bundledGroupId
            ?: ((importDao.getMinTrayGroupId() ?: 0).coerceAtMost(0) - 1)
        val safeWeight = if (weightG > 0) weightG else DEFAULT_WEIGHT_G

        importDao.insert(
            UserImportedDumpEntity(
                uidHex = uidHex,
                variantId = variantId,
                trayUidHex = trayUidHex,
                trayGroupId = trayGroupId,
                weightG = safeWeight,
                rawData48 = rawData48.copyOf(),
                importedAt = nowMs,
            )
        )
        return ImportDumpResult.Imported(
            uidHex = uidHex,
            variantId = variantId,
            weightG = safeWeight,
            trayGroupId = trayGroupId,
        )
    }

    /** Startup hygiene (Bug #4c + APP-P1-2): purges stale unwritten spools & orphaned side-2 RESERVED rows. */
    suspend fun purgeStaleUnwrittenReservedSpools(): Int =
        dao.purgeStaleReservationsAtomic()

    suspend fun computeCapacity(
        variant: FilamentVariant,
        preferredWeightG: Int = DEFAULT_WEIGHT_G,
    ): VariantCapacity {
        val activeAllocs = dao.getActiveAllocations()
        val activeSpools = dao.getActiveSpoolsForVariant(variant.id)
        val imported = importedDumpDao?.getByVariant(variant.id).orEmpty()
        return computeCapacityInternal(variant, imported, activeAllocs, activeSpools.size, preferredWeightG)
    }

    suspend fun computeCapacityMap(
        variants: List<FilamentVariant>,
        preferredWeightG: Int = DEFAULT_WEIGHT_G,
    ): Map<String, VariantCapacity> {
        val activeAllocs = dao.getActiveAllocations()
        val activeSpoolsByVariant = dao.getAllSpools()
            .filter { it.spool.status == SpoolStatus.ACTIVE }
            .groupingBy { it.spool.variantId }
            .eachCount()
        val importedByVariant = importedDumpDao?.getAll()
            ?.groupBy { it.variantId }
            ?: emptyMap()

        return variants.associate { v ->
            v.id to computeCapacityInternal(
                variant = v,
                importedForVariant = importedByVariant[v.id].orEmpty(),
                activeAllocs = activeAllocs,
                activeSpoolCount = activeSpoolsByVariant[v.id] ?: 0,
                preferredWeightG = preferredWeightG,
            )
        }
    }

    /**
     * Zero-N+1 batch prefetcher for LedgerViewModel (Bug #16):
     * Computes variant capacities and factory-sibling top-up eligibility for all spools in 2-3 queries total.
     */
    suspend fun prefetchLedgerSnapshot(
        spools: List<SpoolWithAllocations>,
        variantsById: Map<String, FilamentVariant>,
        preferredWeightG: Int = DEFAULT_WEIGHT_G,
    ): LedgerPrefetchSnapshot {
        val activeAllocs = dao.getActiveAllocations()
        val activeUids = activeAllocs.mapTo(HashSet()) { it.uidHex.uppercase() }
        val importedByVariant = importedDumpDao?.getAll()
            ?.groupBy { it.variantId }
            ?: emptyMap()
        val activeSpoolsByVariant = spools
            .filter { it.spool.status == SpoolStatus.ACTIVE }
            .groupingBy { it.spool.variantId }
            .eachCount()

        val capacityByVariant = HashMap<String, VariantCapacity>(variantsById.size)
        for (spoolVariantId in spools.map { it.spool.variantId }.distinct()) {
            val variant = variantsById[spoolVariantId] ?: continue
            capacityByVariant[spoolVariantId] = computeCapacityInternal(
                variant = variant,
                importedForVariant = importedByVariant[spoolVariantId].orEmpty(),
                activeAllocs = activeAllocs,
                activeSpoolCount = activeSpoolsByVariant[spoolVariantId] ?: 0,
                preferredWeightG = preferredWeightG,
            )
        }

        val factorySiblingIds = HashSet<String>()
        for (swa in spools) {
            if (swa.spool.status != SpoolStatus.ACTIVE) continue
            if (swa.allocations.any { it.side == 2 && it.state == AllocationState.WRITTEN }) continue
            val side1 = swa.allocations.firstOrNull { it.side == 1 } ?: continue
            val variant = variantsById[swa.spool.variantId] ?: continue
            val combined = mergeDumps(variant, importedByVariant[variant.id].orEmpty())
            val hasSibling = combined.any { d ->
                d.trayGroupId == side1.trayGroupId && d.uidHex.uppercase() !in activeUids
            }
            if (hasSibling) {
                factorySiblingIds += swa.spool.spoolId
            }
        }

        return LedgerPrefetchSnapshot(
            capacityByVariant = capacityByVariant,
            factorySiblingSpoolIds = factorySiblingIds,
        )
    }

    suspend fun planAndReserveSpool(
        variant: FilamentVariant,
        tagCount: Int,
        accessMode: String,
        preferredWeightG: Int = DEFAULT_WEIGHT_G,
        allowSameSpoolMirror: Boolean = false,
        forceMirrorOnSingleDump: Boolean = false,
        forceReuseOldestActive: Boolean = false,
        note: String? = null,
        nowMs: Long = System.currentTimeMillis(),
    ): AllocationPlan {
        val requestedTags = tagCount.coerceIn(1, 2)
        val activeAllocs = dao.getActiveAllocations()
        val activeUids = activeAllocs.mapTo(HashSet()) { it.uidHex.uppercase() }
        val activeGroups = activeAllocs.mapTo(HashSet()) { it.trayGroupId }
        val lastReclaimedMap = dao.getLastReclaimedAtByUid()
            .associate { it.uidHex.uppercase() to (it.lastReclaimedAt ?: 0L) }

        val combinedDumps = mergeDumps(variant, importedDumpDao?.getByVariant(variant.id).orEmpty())
        val isSingleTotalDump = combinedDumps.size == 1

        val freeDumps = combinedDumps.filter { d ->
            d.uidHex.uppercase() !in activeUids && d.trayGroupId !in activeGroups
        }

        // Order dumps: preferred weight tier -> never-used first -> LRU reclaimed -> dumpIndex
        val orderedFree = freeDumps.sortedWith(
            compareBy<DumpEntry> { weightTierRank(it.weightG, preferredWeightG) }
                .thenBy { if (it.uidHex.uppercase() in lastReclaimedMap) 1 else 0 }
                .thenBy { lastReclaimedMap[it.uidHex.uppercase()] ?: 0L }
                .thenBy { it.dumpIndex }
                .thenBy { it.uidHex }
        )

        if (orderedFree.isEmpty()) {
            val activeSpools = dao.getActiveSpoolsForVariant(variant.id)
            val oldest = activeSpools.firstOrNull()
            if (forceReuseOldestActive && oldest != null && oldest.allocations.isNotEmpty()) {
                val chosen = oldest.allocations.sortedBy { it.side }.take(requestedTags)
                val mappedDumps = chosen.mapNotNull { a ->
                    combinedDumps.firstOrNull { it.uidHex.equals(a.uidHex, ignoreCase = true) }
                }
                if (mappedDumps.isNotEmpty()) {
                    val tags = if (requestedTags == 2 && mappedDumps.size == 1) {
                        listOf(
                            PlannedTag(1, mappedDumps[0], isMirroredSameUid = true),
                            PlannedTag(2, mappedDumps[0], isMirroredSameUid = true),
                        )
                    } else {
                        mappedDumps.mapIndexed { idx, d -> PlannedTag(idx + 1, d, isMirroredSameUid = false) }
                    }
                    return commitReservation(
                        variant = variant,
                        tags = tags,
                        accessMode = accessMode,
                        isNaturalPair = tags.size == 2 && !tags[0].isMirroredSameUid &&
                            tags[0].dump.trayGroupId == tags[1].dump.trayGroupId,
                        preferredWeightG = preferredWeightG,
                        forceReuse = true,
                        note = note,
                        nowMs = nowMs,
                    )
                }
            }
            return AllocationPlan.Exhausted(
                variant = variant,
                activeSpools = activeSpools,
                oldestActiveSpool = oldest,
                isUpstreamOnlyOne = isSingleTotalDump,
            )
        }

        // Group free dumps by catalog-wide trayGroupId
        val byGroup: Map<Int, List<DumpEntry>> = orderedFree.groupBy { it.trayGroupId }

        if (requestedTags == 1) {
            // Single-Tag: prefer singletons (groupSize == 1) in best weight tier to preserve factory pairs!
            val bestSingleton = orderedFree.firstOrNull { (byGroup[it.trayGroupId]?.size ?: 0) == 1 }
            val chosen = bestSingleton ?: orderedFree.first()
            return commitReservation(
                variant = variant,
                tags = listOf(PlannedTag(side = 1, dump = chosen)),
                accessMode = accessMode,
                isNaturalPair = false,
                preferredWeightG = preferredWeightG,
                forceReuse = false,
                note = note,
                nowMs = nowMs,
            )
        }

        // Dual-Tag (requestedTags == 2):
        // Tier 1: Natural factory sibling pair (same trayGroupId, >= 2 free dumps), best weight tier first
        val naturalPairEntry = byGroup.values
            .filter { it.size >= 2 }
            .sortedWith(
                compareBy<List<DumpEntry>> { weightTierRank(it[0].weightG, preferredWeightG) }
                    .thenBy { if (it[0].uidHex.uppercase() in lastReclaimedMap) 1 else 0 }
                    .thenBy { lastReclaimedMap[it[0].uidHex.uppercase()] ?: 0L }
                    .thenBy { it[0].dumpIndex }
                    .thenBy { it[0].uidHex }
            )
            .firstOrNull()

        if (naturalPairEntry != null) {
            val d1 = naturalPairEntry[0]
            val d2 = naturalPairEntry[1]
            return commitReservation(
                variant = variant,
                tags = listOf(PlannedTag(1, d1), PlannedTag(2, d2)),
                accessMode = accessMode,
                isNaturalPair = true,
                preferredWeightG = preferredWeightG,
                forceReuse = false,
                note = note,
                nowMs = nowMs,
            )
        }

        // Tier 2: Disjoint pair from two distinct trayGroupIds (all remaining groups are singletons)
        val distinctGroupDumps = byGroup.values.map { it.first() }.sortedWith(
            compareBy<DumpEntry> { weightTierRank(it.weightG, preferredWeightG) }
                .thenBy { if (it.uidHex.uppercase() in lastReclaimedMap) 1 else 0 }
                .thenBy { lastReclaimedMap[it.uidHex.uppercase()] ?: 0L }
                .thenBy { it.dumpIndex }
                .thenBy { it.uidHex }
        )
        if (distinctGroupDumps.size >= 2) {
            return commitReservation(
                variant = variant,
                tags = listOf(PlannedTag(1, distinctGroupDumps[0]), PlannedTag(2, distinctGroupDumps[1])),
                accessMode = accessMode,
                isNaturalPair = false,
                preferredWeightG = preferredWeightG,
                forceReuse = false,
                note = note,
                nowMs = nowMs,
            )
        }

        // Tier 3: Only 1 free distinct trayGroupId with 1 dump remains
        val onlyDump = distinctGroupDumps.first()
        if (forceMirrorOnSingleDump && allowSameSpoolMirror) {
            return commitReservation(
                variant = variant,
                tags = listOf(
                    PlannedTag(1, onlyDump, isMirroredSameUid = true),
                    PlannedTag(2, onlyDump, isMirroredSameUid = true),
                ),
                accessMode = accessMode,
                isNaturalPair = false,
                preferredWeightG = preferredWeightG,
                forceReuse = false,
                note = note,
                nowMs = nowMs,
            )
        }
        return AllocationPlan.ScarceSingleDump(
            variant = variant,
            onlyDump = onlyDump,
            isUpstreamOnlyOne = isSingleTotalDump,
            canMirrorSameSpool = allowSameSpoolMirror,
        )
    }

    /**
     * Supports Ledger "补写第 2 片 (同原厂配对)" on an active 1-tag spool:
     * 1) First checks if the existing tag's trayGroupId has an unused factory sibling dump!
     * 2) Otherwise picks a free singleton dump from the same variant.
     */
    suspend fun planAndReserveSecondTagForSpool(
        spoolId: String,
        preferredWeightG: Int = DEFAULT_WEIGHT_G,
    ): PlannedTag? {
        val spoolWithAllocs = dao.getSpoolWithAllocations(spoolId) ?: return null
        if (spoolWithAllocs.spool.status != SpoolStatus.ACTIVE) return null
        if (spoolWithAllocs.allocations.any { it.side == 2 && it.state == AllocationState.WRITTEN }) {
            return null
        }
        val side1 = spoolWithAllocs.allocations.firstOrNull { it.side == 1 } ?: return null
        val variant = catalogRepository.getVariantById(spoolWithAllocs.spool.variantId) ?: return null
        val combinedDumps = mergeDumps(variant, importedDumpDao?.getByVariant(variant.id).orEmpty())

        val activeAllocs = dao.getActiveAllocations()
        val activeUids = activeAllocs.mapTo(HashSet()) { it.uidHex.uppercase() }
        val otherActiveGroups = activeAllocs
            .filter { it.spoolId != spoolId }
            .mapTo(HashSet()) { it.trayGroupId }

        // Priority 1: Exact factory sibling in the SAME trayGroupId!
        val factorySibling = combinedDumps.firstOrNull { d ->
            d.trayGroupId == side1.trayGroupId && d.uidHex.uppercase() !in activeUids
        }
        val chosen = factorySibling ?: combinedDumps
            .filter { d -> d.uidHex.uppercase() !in activeUids && d.trayGroupId !in otherActiveGroups }
            .minByOrNull { weightTierRank(it.weightG, preferredWeightG) }
            ?: return null

        val allocEntity = TagAllocationEntity(
            spoolId = spoolId,
            side = 2,
            dumpIndex = chosen.dumpIndex,
            uidHex = chosen.uidHex.uppercase(),
            trayGroupId = chosen.trayGroupId,
            weightG = chosen.weightG,
            state = AllocationState.RESERVED,
            isMirroredSameUid = false,
        )
        val ok = dao.reserveAdditionalSideAtomic(spoolId, allocEntity)
        return if (ok) PlannedTag(side = 2, dump = chosen) else null
    }

    /** True if an active 1-tag spool can add a 2nd tag via its natural factory sibling. */
    suspend fun hasFactorySiblingForSpool(spoolWithAllocs: SpoolWithAllocations): Boolean {
        if (spoolWithAllocs.spool.status != SpoolStatus.ACTIVE) return false
        if (spoolWithAllocs.allocations.any { it.side == 2 && it.state == AllocationState.WRITTEN }) return false
        val side1 = spoolWithAllocs.allocations.firstOrNull { it.side == 1 } ?: return false
        val variant = catalogRepository.getVariantById(spoolWithAllocs.spool.variantId) ?: return false
        val combinedDumps = mergeDumps(variant, importedDumpDao?.getByVariant(variant.id).orEmpty())
        val activeUids = dao.getActiveAllocations().mapTo(HashSet()) { it.uidHex.uppercase() }
        return combinedDumps.any { it.trayGroupId == side1.trayGroupId && it.uidHex.uppercase() !in activeUids }
    }

    suspend fun markTagWritten(
        spoolId: String,
        side: Int,
        nowMs: Long = System.currentTimeMillis(),
    ) {
        dao.updateAllocationState(spoolId, side, AllocationState.WRITTEN, nowMs)
    }

    suspend fun markTagFailed(spoolId: String, side: Int) {
        dao.updateAllocationState(spoolId, side, AllocationState.FAILED, writtenAt = null)
    }

    suspend fun finishEarlyAfterFirstTag(spoolId: String) {
        dao.finishEarlySingleTag(spoolId)
    }

    suspend fun cancelUnwrittenSpool(spoolId: String) {
        val current = dao.getSpoolWithAllocations(spoolId) ?: return
        val anyWritten = current.allocations.any { it.state == AllocationState.WRITTEN }
        if (!anyWritten) {
            dao.deleteSpool(spoolId)
        } else {
            dao.finishEarlySingleTag(spoolId)
        }
    }

    suspend fun markSpoolEmptyAndReclaim(
        spoolId: String,
        nowMs: Long = System.currentTimeMillis(),
    ) {
        dao.markSpoolEmptyAndReclaim(spoolId, nowMs)
    }

    suspend fun lookupUidInLedger(uidHex: String): Pair<SpoolRecordEntity, TagAllocationEntity>? {
        val norm = uidHex.trim().uppercase()
        val alloc = dao.findActiveAllocationByUid(norm)
            ?: dao.findLatestAllocationByUid(norm)
            ?: return null
        val spool = dao.getSpoolRecord(alloc.spoolId) ?: return null
        return spool to alloc
    }

    /** Called after Inspector wipes a reusable CUID tag; reclaims active allocation(s) for that UID across all spools. */
    suspend fun reclaimWipedCuidUid(
        uidHex: String,
        nowMs: Long = System.currentTimeMillis(),
    ): Boolean {
        val norm = uidHex.trim().uppercase()
        val affectedSpoolIds = dao.findActiveSpoolIdsByUid(norm)
        if (affectedSpoolIds.isEmpty()) return false
        val updated = dao.reclaimAllocationsByUid(norm, nowMs)
        for (spoolId in affectedSpoolIds) {
            val spool = dao.getSpoolWithAllocations(spoolId)
            if (spool != null && spool.allocations.none { it.state in listOf(AllocationState.RESERVED, AllocationState.WRITTEN) }) {
                dao.markSpoolEmpty(spoolId, nowMs)
            }
        }
        return updated > 0
    }

    private suspend fun commitReservation(
        variant: FilamentVariant,
        tags: List<PlannedTag>,
        accessMode: String,
        isNaturalPair: Boolean,
        preferredWeightG: Int,
        forceReuse: Boolean,
        note: String?,
        nowMs: Long,
    ): AllocationPlan {
        val spoolId = UUID.randomUUID().toString()
        val spool = SpoolRecordEntity(
            spoolId = spoolId,
            variantId = variant.id,
            status = SpoolStatus.ACTIVE,
            tagCount = tags.size,
            accessMode = accessMode,
            createdAt = nowMs,
            note = note,
        )
        val entities = tags.map { t ->
            TagAllocationEntity(
                spoolId = spoolId,
                side = t.side,
                dumpIndex = t.dump.dumpIndex,
                uidHex = t.dump.uidHex.uppercase(),
                trayGroupId = t.dump.trayGroupId,
                weightG = t.dump.weightG,
                state = AllocationState.RESERVED,
                isMirroredSameUid = t.isMirroredSameUid,
            )
        }
        val reserved = dao.reserveSpoolAtomic(spool, entities, forceReuse = forceReuse)
        check(reserved) { "Atomic spool reservation conflict for variant=${variant.id}" }
        val minWeight = tags.minOf { it.dump.weightG }
        return AllocationPlan.Ready(
            spoolId = spoolId,
            variant = variant,
            tags = tags,
            isNaturalFactoryPair = isNaturalPair,
            weightTierG = minWeight,
            isSampleWeightFallback = minWeight < preferredWeightG,
        )
    }

    private fun mergeDumps(
        variant: FilamentVariant,
        importedForVariant: List<UserImportedDumpEntity>,
    ): List<DumpEntry> {
        if (importedForVariant.isEmpty()) return variant.dumps
        val existingUids = variant.dumps.mapTo(HashSet()) { it.uidHex.uppercase() }
        val extra = importedForVariant.mapNotNull { imp ->
            val uid = imp.uidHex.uppercase()
            if (uid in existingUids) null
            else DumpEntry(
                dumpIndex = DumpStore.IMPORTED_DUMP_INDEX,
                uidHex = uid,
                trayGroupId = imp.trayGroupId,
                weightG = imp.weightG,
            )
        }
        return if (extra.isEmpty()) variant.dumps else variant.dumps + extra
    }

    private fun computeCapacityInternal(
        variant: FilamentVariant,
        importedForVariant: List<UserImportedDumpEntity>,
        activeAllocs: List<TagAllocationEntity>,
        activeSpoolCount: Int,
        preferredWeightG: Int,
    ): VariantCapacity {
        val combined = mergeDumps(variant, importedForVariant)
        val activeUids = activeAllocs.mapTo(HashSet()) { it.uidHex.uppercase() }
        val activeGroups = activeAllocs.mapTo(HashSet()) { it.trayGroupId }

        val freeDumps = combined.filter { d ->
            d.uidHex.uppercase() !in activeUids && d.trayGroupId !in activeGroups
        }
        val groupCounts = freeDumps.groupingBy { it.trayGroupId }.eachCount()
        val freeNaturalPairs = groupCounts.values.count { it >= 2 } // P
        val freeSingletons = groupCounts.values.count { it == 1 }   // S

        return VariantCapacity(
            variantId = variant.id,
            totalDumps = combined.size,
            freeDumps = freeDumps.size,
            freeNaturalPairs = freeNaturalPairs,
            freeSingletons = freeSingletons,
            maxNewDualTagSpools = freeNaturalPairs + (freeSingletons / 2),
            maxNewSingleTagSpools = freeNaturalPairs + freeSingletons,
            preferredWeightAvailable = freeDumps.any { it.weightG >= preferredWeightG },
            activeSpoolCount = activeSpoolCount,
            isUpstreamSingleDump = combined.size == 1,
            importedDumps = importedForVariant.size,
        )
    }

    private fun weightTierRank(weightG: Int, preferredWeightG: Int): Int = when {
        weightG == preferredWeightG -> 0
        weightG >= 500 -> 1
        else -> 2
    }

    private fun classifyImportIntegrityError(rawBytes: ByteArray): ImportDumpErrorKind {
        if (rawBytes.size != DumpStore.RECORD_STRIDE) return ImportDumpErrorKind.INVALID_LENGTH
        val expectedBcc = (rawBytes[0].toInt() xor
            rawBytes[1].toInt() xor
            rawBytes[2].toInt() xor
            rawBytes[3].toInt()).toByte()
        if (expectedBcc != rawBytes[4]) return ImportDumpErrorKind.INVALID_BCC
        val sak = rawBytes[5].toInt() and 0xFF
        if (sak != 0x08 && sak != 0x88) return ImportDumpErrorKind.INVALID_SAK
        val atqa0 = rawBytes[6].toInt() and 0xFF
        val atqa1 = rawBytes[7].toInt() and 0xFF
        if (atqa0 != 0x04 || atqa1 != 0x00) return ImportDumpErrorKind.INVALID_ATQA
        val requiredSlots = intArrayOf(1, 2, 4, 5, 7)
        for (slot in requiredSlots) {
            val start = slot * 16
            if ((0 until 16).all { rawBytes[start + it] == 0.toByte() }) {
                return ImportDumpErrorKind.BLANK_CORE_BLOCK
            }
        }
        return ImportDumpErrorKind.BLANK_RSA_SIGNATURE
    }

    companion object {
        const val DEFAULT_WEIGHT_G = 1000
    }
}
