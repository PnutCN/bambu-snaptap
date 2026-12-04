/*
 * Copyright 2026 Bambu SnapTap Contributors
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at http://www.apache.org/licenses/LICENSE-2.0
 */
package com.bambusnaptap.domain

import com.bambusnaptap.data.CatalogRepository
import com.bambusnaptap.data.DumpEntry
import com.bambusnaptap.data.FilamentVariant
import com.bambusnaptap.data.db.AllocationState
import com.bambusnaptap.data.db.SpoolLedgerDao
import com.bambusnaptap.data.db.SpoolRecordEntity
import com.bambusnaptap.data.db.SpoolStatus
import com.bambusnaptap.data.db.SpoolWithAllocations
import com.bambusnaptap.data.db.TagAllocationEntity
import java.util.UUID

/**
 * Exact trayGroupId-aware capacity telemetry for a single filament variant.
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

/**
 * Collision-free UID & Block 9 tray_uid allocator backed by Room [SpoolLedgerDao].
 * Guarantees that no two ACTIVE spools share a Card UID (uidHex) or Block 9 tray_uid (trayGroupId).
 */
class UidAllocator(
    private val catalogRepository: CatalogRepository,
    private val dao: SpoolLedgerDao,
) {

    suspend fun computeCapacity(
        variant: FilamentVariant,
        preferredWeightG: Int = DEFAULT_WEIGHT_G,
    ): VariantCapacity {
        val activeAllocs = dao.getActiveAllocations()
        val activeSpools = dao.getActiveSpoolsForVariant(variant.id)
        return computeCapacityInternal(variant, activeAllocs, activeSpools.size, preferredWeightG)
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

        return variants.associate { v ->
            v.id to computeCapacityInternal(
                variant = v,
                activeAllocs = activeAllocs,
                activeSpoolCount = activeSpoolsByVariant[v.id] ?: 0,
                preferredWeightG = preferredWeightG,
            )
        }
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

        val freeDumps = variant.dumps.filter { d ->
            d.uidHex.uppercase() !in activeUids && d.trayGroupId !in activeGroups
        }

        // Order dumps: preferred weight tier -> never-used first -> LRU reclaimed -> dumpIndex
        val orderedFree = freeDumps.sortedWith(
            compareBy<DumpEntry> { weightTierRank(it.weightG, preferredWeightG) }
                .thenBy { if (it.uidHex.uppercase() in lastReclaimedMap) 1 else 0 }
                .thenBy { lastReclaimedMap[it.uidHex.uppercase()] ?: 0L }
                .thenBy { it.dumpIndex }
        )

        if (orderedFree.isEmpty()) {
            val activeSpools = dao.getActiveSpoolsForVariant(variant.id)
            val oldest = activeSpools.firstOrNull()
            if (forceReuseOldestActive && oldest != null && oldest.allocations.isNotEmpty()) {
                val chosen = oldest.allocations.sortedBy { it.side }.take(requestedTags)
                val mappedDumps = chosen.mapNotNull { a ->
                    variant.dumps.firstOrNull { it.dumpIndex == a.dumpIndex }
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
                isUpstreamOnlyOne = variant.isSingleDumpOnly,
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

        // Tier 2: Disjoint pair from two distinct trayGroupIds (here all remaining groups are singletons)
        val distinctGroupDumps = byGroup.values.map { it.first() }.sortedWith(
            compareBy<DumpEntry> { weightTierRank(it.weightG, preferredWeightG) }
                .thenBy { if (it.uidHex.uppercase() in lastReclaimedMap) 1 else 0 }
                .thenBy { lastReclaimedMap[it.uidHex.uppercase()] ?: 0L }
                .thenBy { it.dumpIndex }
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

        // Tier 3: Only 1 free distinct trayGroupId with 1 dump remains (incl. 15 upstream 1-dump variants)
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
            isUpstreamOnlyOne = variant.isSingleDumpOnly,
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

        val activeAllocs = dao.getActiveAllocations()
        val activeUids = activeAllocs.mapTo(HashSet()) { it.uidHex.uppercase() }
        val otherActiveGroups = activeAllocs
            .filter { it.spoolId != spoolId }
            .mapTo(HashSet()) { it.trayGroupId }

        // Priority 1: Exact factory sibling in the SAME trayGroupId!
        val factorySibling = variant.dumps.firstOrNull { d ->
            d.trayGroupId == side1.trayGroupId && d.uidHex.uppercase() !in activeUids
        }
        val chosen = factorySibling ?: variant.dumps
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

    /** True if an active 1-tag spool can add a 2nd tag (especially via its natural factory sibling). */
    suspend fun hasFactorySiblingForSpool(spoolWithAllocs: SpoolWithAllocations): Boolean {
        if (spoolWithAllocs.spool.status != SpoolStatus.ACTIVE) return false
        if (spoolWithAllocs.allocations.any { it.side == 2 && it.state == AllocationState.WRITTEN }) return false
        val side1 = spoolWithAllocs.allocations.firstOrNull { it.side == 1 } ?: return false
        val variant = catalogRepository.getVariantById(spoolWithAllocs.spool.variantId) ?: return false
        val activeUids = dao.getActiveAllocations().mapTo(HashSet()) { it.uidHex.uppercase() }
        return variant.dumps.any { it.trayGroupId == side1.trayGroupId && it.uidHex.uppercase() !in activeUids }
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

    /** Called after Inspector wipes a reusable CUID tag; reclaims active allocation(s) for that UID. */
    suspend fun reclaimWipedCuidUid(
        uidHex: String,
        nowMs: Long = System.currentTimeMillis(),
    ): Boolean {
        val norm = uidHex.trim().uppercase()
        val active = dao.findActiveAllocationByUid(norm) ?: return false
        val updated = dao.reclaimAllocationsByUid(norm, nowMs)
        val spool = dao.getSpoolWithAllocations(active.spoolId)
        if (spool != null && spool.allocations.none { it.state in listOf(AllocationState.RESERVED, AllocationState.WRITTEN) }) {
            dao.markSpoolEmpty(active.spoolId, nowMs)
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

    private fun computeCapacityInternal(
        variant: FilamentVariant,
        activeAllocs: List<TagAllocationEntity>,
        activeSpoolCount: Int,
        preferredWeightG: Int,
    ): VariantCapacity {
        val activeUids = activeAllocs.mapTo(HashSet()) { it.uidHex.uppercase() }
        val activeGroups = activeAllocs.mapTo(HashSet()) { it.trayGroupId }

        val freeDumps = variant.dumps.filter { d ->
            d.uidHex.uppercase() !in activeUids && d.trayGroupId !in activeGroups
        }
        val groupCounts = freeDumps.groupingBy { it.trayGroupId }.eachCount()
        val freeNaturalPairs = groupCounts.values.count { it >= 2 } // P
        val freeSingletons = groupCounts.values.count { it == 1 }   // S

        return VariantCapacity(
            variantId = variant.id,
            totalDumps = variant.dumps.size,
            freeDumps = freeDumps.size,
            freeNaturalPairs = freeNaturalPairs,
            freeSingletons = freeSingletons,
            maxNewDualTagSpools = freeNaturalPairs + (freeSingletons / 2),
            maxNewSingleTagSpools = freeNaturalPairs + freeSingletons,
            preferredWeightAvailable = freeDumps.any { it.weightG >= preferredWeightG },
            activeSpoolCount = activeSpoolCount,
            isUpstreamSingleDump = variant.isSingleDumpOnly,
        )
    }

    private fun weightTierRank(weightG: Int, preferredWeightG: Int): Int = when {
        weightG == preferredWeightG -> 0
        weightG >= 500 -> 1
        else -> 2
    }

    companion object {
        const val DEFAULT_WEIGHT_G = 1000
    }
}
