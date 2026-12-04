/*
 * Copyright 2026 Bambu SnapTap Contributors
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at http://www.apache.org/licenses/LICENSE-2.0
 */
package com.bambusnaptap.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.io.InputStream

class CatalogRepository(
    private val assetOpener: (String) -> InputStream,
) {
    constructor(context: Context) : this({ path -> context.assets.open(path) })

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = false
    }

    private val mutex = Mutex()
    private var cachedCatalog: CatalogData? = null
    private var variantById: Map<String, FilamentVariant> = emptyMap()
    private var byUid: Map<String, Pair<FilamentVariant, DumpEntry>> = emptyMap()

    suspend fun loadCatalog(): CatalogData {
        cachedCatalog?.let { return it }
        return mutex.withLock {
            cachedCatalog?.let { return it }
            val loaded = withContext(Dispatchers.IO) {
                assetOpener(CATALOG_ASSET_PATH).bufferedReader(Charsets.UTF_8).use { reader ->
                    json.decodeFromString(CatalogData.serializer(), reader.readText())
                }
            }
            require(loaded.schemaVersion == EXPECTED_SCHEMA_VERSION) {
                "Unsupported catalog schemaVersion=${loaded.schemaVersion}"
            }
            variantById = loaded.variants.associateBy { it.id }
            val uidMap = HashMap<String, Pair<FilamentVariant, DumpEntry>>(loaded.dumpCount)
            for (variant in loaded.variants) {
                for (dump in variant.dumps) {
                    uidMap[dump.uidHex.uppercase()] = variant to dump
                }
            }
            byUid = uidMap
            cachedCatalog = loaded
            loaded
        }
    }

    suspend fun getVariants(): List<FilamentVariant> = loadCatalog().variants

    suspend fun getVariantById(id: String): FilamentVariant? {
        loadCatalog()
        return variantById[id]
    }

    suspend fun findByUid(uidHex: String): Pair<FilamentVariant, DumpEntry>? {
        loadCatalog()
        return byUid[uidHex.trim().uppercase()]
    }

    /**
     * Fallback lookup for Tag Inspector when scanning a genuine Bambu spool whose UID
     * is not present in the upstream dump library.
     */
    suspend fun findByTagMetadata(
        materialId: String,
        variantId: String,
        primaryRgbaHex: String? = null,
    ): FilamentVariant? {
        val variants = getVariants()
        val normMat = materialId.trim().uppercase()
        val normVar = variantId.trim().uppercase()
        val normRgba = primaryRgbaHex?.removePrefix("#")?.trim()?.uppercase()

        val exactVarMatches = variants.filter { v ->
            v.variantIds.any { it.equals(normVar, ignoreCase = true) } &&
                (normMat.isEmpty() || v.materialIds.any { it.equals(normMat, ignoreCase = true) })
        }
        if (exactVarMatches.size == 1) return exactVarMatches.first()
        if (exactVarMatches.size > 1 && !normRgba.isNullOrEmpty()) {
            exactVarMatches.firstOrNull { it.primaryRgbaHex.equals(normRgba, ignoreCase = true) }
                ?.let { return it }
            return exactVarMatches.first()
        }

        if (!normRgba.isNullOrEmpty() && normMat.isNotEmpty()) {
            variants.firstOrNull { v ->
                v.materialIds.any { it.equals(normMat, ignoreCase = true) } &&
                    v.primaryRgbaHex.equals(normRgba, ignoreCase = true)
            }?.let { return it }
        }
        return null
    }

    suspend fun search(
        query: String,
        materialFilter: String? = null,
        categoryFilter: String? = null,
    ): List<FilamentVariant> {
        val variants = getVariants()
        val q = query.trim().lowercase()
        val tokens = if (q.isEmpty()) emptyList() else q.split(Regex("\\s+")).filter { it.isNotEmpty() }

        return variants.filter { v ->
            if (!categoryFilter.isNullOrBlank() && !v.category.equals(categoryFilter, ignoreCase = true)) {
                return@filter false
            }
            if (!materialFilter.isNullOrBlank() && !v.material.equals(materialFilter, ignoreCase = true)) {
                return@filter false
            }
            if (tokens.isEmpty()) return@filter true

            val haystack = buildString {
                append(v.nameZh).append(' ')
                append(v.nameEn).append(' ')
                append(v.material).append(' ')
                append(v.category).append(' ')
                append(v.finish.displayZh).append(' ')
                append(v.finish.displayEn).append(' ')
                v.filamentCode?.let { append(it).append(' ') }
                v.materialIds.forEach { append(it).append(' ') }
                v.variantIds.forEach { append(it).append(' ') }
                v.aliases.forEach { append(it).append(' ') }
            }.lowercase()

            tokens.all { haystack.contains(it) }
        }
    }

    suspend fun getCategories(): List<String> =
        getVariants().map { it.category }.distinct()

    suspend fun getMaterials(category: String? = null): List<String> =
        getVariants()
            .filter { category.isNullOrBlank() || it.category.equals(category, ignoreCase = true) }
            .map { it.material }
            .distinct()

    suspend fun getStats(): CatalogStats {
        val data = loadCatalog()
        return CatalogStats(
            variantCount = data.variants.size,
            dumpCount = data.dumpCount,
            materialCount = data.variants.map { it.material }.distinct().size,
            categoryCount = data.variants.map { it.category }.distinct().size,
            upstreamCommit = data.upstreamCommit,
            builtAt = data.builtAt,
            singleDumpVariantCount = data.variants.count { it.isSingleDumpOnly },
            totalNaturalPairs = data.variants.sumOf { it.naturalPairCount },
        )
    }

    suspend fun getUpstreamNotice(): String = withContext(Dispatchers.IO) {
        runCatching {
            assetOpener(NOTICE_ASSET_PATH).bufferedReader(Charsets.UTF_8).use { it.readText() }
        }.getOrDefault("Bambu-Lab-RFID-Library (GPLv3) — https://github.com/queengooborg/Bambu-Lab-RFID-Library")
    }

    suspend fun getRfidLibraryLicense(): String = withContext(Dispatchers.IO) {
        runCatching {
            assetOpener(LICENSE_ASSET_PATH).bufferedReader(Charsets.UTF_8).use { it.readText() }
        }.getOrDefault("GNU General Public License v3.0 (GPL-3.0)")
    }

    companion object {
        const val EXPECTED_SCHEMA_VERSION = 1
        const val CATALOG_ASSET_PATH = "rfid/catalog.json"
        const val DUMPS_ASSET_PATH = "rfid/dumps.bin"
        const val NOTICE_ASSET_PATH = "rfid/UPSTREAM_NOTICE.txt"
        const val LICENSE_ASSET_PATH = "rfid/LICENSE-RFID-LIBRARY-GPLv3.txt"
    }
}
