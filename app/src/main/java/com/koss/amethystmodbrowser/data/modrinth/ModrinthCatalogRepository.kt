package com.koss.amethystmodbrowser.data.modrinth

import com.koss.amethystmodbrowser.domain.model.ModLoader
import com.koss.amethystmodbrowser.domain.model.ModPlatform
import com.koss.amethystmodbrowser.domain.model.ModProject
import com.koss.amethystmodbrowser.domain.model.ModVersion
import com.koss.amethystmodbrowser.domain.repository.ModCatalogRepository
import com.koss.amethystmodbrowser.domain.repository.ModSearchQuery
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URLEncoder
import java.net.URL

class ModrinthCatalogRepository : ModCatalogRepository {
    override suspend fun search(query: ModSearchQuery): Result<List<ModProject>> =
        requestResult {
            val params = buildString {
                append("facets=")
                val facets = mutableListOf<List<String>>()
                facets += listOf("project_type:mod")
                query.gameVersion?.takeIf { it.isNotBlank() }?.let { facets += listOf("versions:$it") }
                query.requiredGameVersions.forEach { facets += listOf("versions:$it") }
                query.loader?.takeIf { it.isNotBlank() && it != "UNKNOWN" }?.let { facets += listOf("categories:$it") }
                query.requiredLoaders.forEach { facets += listOf("categories:$it") }
                if (query.categories.isNotEmpty()) facets += query.categories.map { "categories:$it" }
                query.clientSide?.takeIf { it.isNotBlank() }?.let { facets += listOf("client_side:$it") }
                query.serverSide?.takeIf { it.isNotBlank() }?.let { facets += listOf("server_side:$it") }
                query.openSource?.let { facets += listOf("open_source:$it") }
                query.license?.takeIf { it.isNotBlank() }?.let { facets += listOf("license:$it") }
                append(URLEncoder.encode(
                    org.json.JSONArray().apply {
                        facets.forEach { facet -> put(org.json.JSONArray().apply { facet.forEach { put(it) } }) }
                    }.toString(), "UTF-8"
                ))
                append("&index=${query.sortOrder}&limit=${query.limit.coerceIn(1, 100)}&offset=${query.offset.coerceAtLeast(0)}")
            }
            val q = query.text.trim().takeIf { it.isNotEmpty() }?.let {
                "&query=${URLEncoder.encode(it, "UTF-8")}"
            }.orEmpty()
            val json = getJson("https://api.modrinth.com/v2/search?$params$q")
            val hits = json.optJSONArray("hits") ?: org.json.JSONArray()
            buildList {
                for (i in 0 until hits.length()) {
                    val item = hits.optJSONObject(i) ?: continue
                    add(
                        ModProject(
                            platform = ModPlatform.MODRINTH,
                            platformProjectId = item.optString("project_id"),
                            slug = item.optString("slug"),
                            title = item.optString("title"),
                            description = item.optString("description"),
                            downloads = item.optLong("downloads"),
                            iconUrl = item.optString("icon_url").takeIf(String::isNotBlank)
                        )
                    )
                }
            }
        }

    override suspend fun getPopular(
        platform: ModPlatform,
        gameVersion: String?,
        loader: String?,
        offset: Int,
        limit: Int
    ): Result<List<ModProject>> {
        if (platform != ModPlatform.MODRINTH) return Result.failure(
            UnsupportedOperationException("Пока подключён только Modrinth")
        )
        return search(ModSearchQuery(text = "", platform = platform, gameVersion = gameVersion, loader = loader, limit = limit, offset = offset))
    }

    override suspend fun getVersions(project: ModProject): Result<List<ModVersion>> =
        requestResult {
            require(project.platform == ModPlatform.MODRINTH) { "Пока подключён только Modrinth" }
            val json = getJsonArray("https://api.modrinth.com/v2/project/${project.platformProjectId}/version")
            buildList {
                for (i in 0 until json.length()) {
                    val version = json.optJSONObject(i) ?: continue
                    val files = version.optJSONArray("files") ?: continue
                    val file = (0 until files.length())
                        .mapNotNull { files.optJSONObject(it) }
                        .firstOrNull { it.optBoolean("primary") }
                        ?: files.optJSONObject(0)
                        ?: continue
                    val hashes = file.optJSONObject("hashes")
                    val loaders = version.optJSONArray("loaders") ?: org.json.JSONArray()
                    val loaderSet = buildSet {
                        for (j in 0 until loaders.length()) {
                            when (loaders.optString(j).lowercase()) {
                                "fabric" -> add(ModLoader.FABRIC)
                                "forge" -> add(ModLoader.FORGE)
                                "neoforge" -> add(ModLoader.NEOFORGE)
                                "quilt" -> add(ModLoader.QUILT)
                                "vanilla" -> add(ModLoader.VANILLA)
                            }
                        }
                    }
                    val gameVersions = version.optJSONArray("game_versions") ?: org.json.JSONArray()
                    add(
                        ModVersion(
                            platform = ModPlatform.MODRINTH,
                            platformFileId = file.optString("id", version.optString("id")),
                            projectId = project.platformProjectId,
                            versionName = version.optString("name", version.optString("version_number")),
                            versionNumber = version.optString("version_number"),
                            changelog = version.optString("changelog"),
                            datePublished = version.optString("date_published"),
                            releaseType = version.optString("version_type", "release"),
                            gameVersions = (0 until gameVersions.length()).map { gameVersions.optString(it) }.toSet(),
                            loaders = loaderSet,
                            fileName = file.optString("filename"),
                            downloadUrl = file.optString("url").takeIf(String::isNotBlank),
                            sha256 = hashes?.optString("sha256")?.takeIf(String::isNotBlank),
                            sha1 = hashes?.optString("sha1")?.takeIf(String::isNotBlank)
                        )
                    )
                }
            }
        }

    override suspend fun getGameVersions(): Result<List<String>> = requestResult {
        val json = getJsonArray("https://api.modrinth.com/v2/tag/game_version")
        buildList { for (i in 0 until json.length()) json.optJSONObject(i)?.optString("version")?.takeIf { it.isNotBlank() }?.let(::add) }
    }

    override suspend fun getCategories(): Result<List<String>> = requestResult {
        val json = getJsonArray("https://api.modrinth.com/v2/tag/category")
        buildList {
            for (i in 0 until json.length()) {
                val item = json.optJSONObject(i) ?: continue
                if (item.optString("project_type") == "mod") {
                    item.optString("name").takeIf { it.isNotBlank() }?.let(::add)
                }
            }
        }.distinct().sorted()
    }

    override suspend fun getLoaders(): Result<List<String>> = requestResult {
        parseModrinthLoaderNames(getJsonArray("https://api.modrinth.com/v2/tag/loader"))
    }

    override suspend fun getLicenses(): Result<List<Pair<String, String>>> = requestResult {
        val json = getJsonArray("https://api.modrinth.com/v2/tag/license")
        buildList {
            for (i in 0 until json.length()) {
                val item = json.optJSONObject(i) ?: continue
                val id = item.optString("short").ifBlank { item.optString("id") }
                val name = item.optString("name").ifBlank { id }
                if (id.isNotBlank()) add(id to name)
            }
        }.distinctBy { it.first }.sortedBy { it.second }
    }

    override suspend fun getProjectDescription(project: ModProject): Result<String> = requestResult {
        require(project.platform == ModPlatform.MODRINTH) { "Пока подключён только Modrinth" }
        getJson("https://api.modrinth.com/v2/project/${project.platformProjectId}").optString("body")
    }

    private suspend fun <T> requestResult(block: suspend () -> T): Result<T> =
        runCatching { withContext(Dispatchers.IO) { block() } }

    private fun getJson(address: String): JSONObject = JSONObject(getBody(address))

    private fun getJsonArray(address: String): org.json.JSONArray =
        org.json.JSONArray(getBody(address))

    private fun getBody(address: String): String {
        val connection = (URL(address).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 15_000
            readTimeout = 20_000
            setRequestProperty("User-Agent", "kokosus2287-svg/AmethystModBrowser/0.5.9 (Android)")
            setRequestProperty("Accept", "application/json")
        }
        try {
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val body = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code !in 200..299) error("Modrinth HTTP $code: ${body.take(300)}")
            return body
        } finally {
            connection.disconnect()
        }
    }
}


internal fun parseModrinthLoaderNames(json: org.json.JSONArray): List<String> =
    buildList {
        for (index in 0 until json.length()) {
            val item = json.optJSONObject(index) ?: continue
            val supportedTypes = item.optJSONArray("supported_project_types") ?: continue
            val supportsMods = (0 until supportedTypes.length())
                .any { supportedTypes.optString(it) == "mod" }
            if (!supportsMods) continue
            item.optString("name").takeIf { it.isNotBlank() }?.let(::add)
        }
    }.distinct().sorted()
