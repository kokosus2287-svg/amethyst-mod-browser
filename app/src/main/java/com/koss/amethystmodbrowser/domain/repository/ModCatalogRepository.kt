package com.koss.amethystmodbrowser.domain.repository

import com.koss.amethystmodbrowser.domain.model.ModPlatform
import com.koss.amethystmodbrowser.domain.model.ModProject
import com.koss.amethystmodbrowser.domain.model.ModVersion

data class ModSearchQuery(
    val text: String = "",
    val platform: ModPlatform? = null,
    val gameVersion: String? = null,
    val loader: String? = null,
    val requiredGameVersions: Set<String> = emptySet(),
    val requiredLoaders: Set<String> = emptySet(),
    val categories: Set<String> = emptySet(),
    val clientSide: String? = null,
    val serverSide: String? = null,
    val openSource: Boolean? = null,
    val license: String? = null,
    val sortOrder: String = "relevance",
    val limit: Int = 20,
    val offset: Int = 0
)

interface ModCatalogRepository {
    suspend fun search(query: ModSearchQuery): Result<List<ModProject>>
    suspend fun getPopular(
        platform: ModPlatform,
        gameVersion: String? = null,
        loader: String? = null,
        offset: Int = 0,
        limit: Int = 20
    ): Result<List<ModProject>>
    suspend fun getVersions(project: ModProject): Result<List<ModVersion>>
    suspend fun getGameVersions(): Result<List<String>>
    suspend fun getCategories(): Result<List<String>>
    suspend fun getLoaders(): Result<List<String>>
    suspend fun getLicenses(): Result<List<Pair<String, String>>>
    suspend fun getProjectDescription(project: ModProject): Result<String>
}
