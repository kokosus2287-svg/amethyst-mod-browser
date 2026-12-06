package com.koss.amethystmodbrowser.data.curseforge

import com.koss.amethystmodbrowser.domain.model.ModLoader
import com.koss.amethystmodbrowser.domain.model.ModPlatform
import com.koss.amethystmodbrowser.domain.model.ModProject
import com.koss.amethystmodbrowser.domain.model.ModVersion
import com.koss.amethystmodbrowser.domain.repository.ModCatalogRepository
import com.koss.amethystmodbrowser.domain.repository.ModSearchQuery
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URLEncoder
import java.net.URL

/**
 * CurseForge Core API adapter for Minecraft mods (gameId=432, classId=6).
 * The API key is supplied at request time and is never compiled into the app.
 */
class CurseForgeCatalogRepository(
    private val apiKeyProvider: () -> String
) : ModCatalogRepository {
    private fun apiKey(): String = apiKeyProvider().trim().also {
        require(it.isNotBlank()) { "Добавь CurseForge API key в Настройки → CurseForge." }
    }

    override suspend fun search(query: ModSearchQuery): Result<List<ModProject>> = requestResult {
        val params = mutableListOf(
            "gameId=432",
            "classId=6",
            "pageSize=${query.limit.coerceIn(1, 50)}",
            "index=${query.offset.coerceAtLeast(0)}",
            "sortField=${when (query.sortOrder) {
                "downloads" -> 6
                "newest" -> 11
                "updated" -> 3
                else -> 2
            }}",
            "sortOrder=desc"
        )
        query.text.trim().takeIf { it.isNotBlank() }?.let {
            params += "searchFilter=${enc(it)}"
        }
        val versions = query.gameVersion?.takeIf { it.isNotBlank() }?.let(::listOf)
            ?: query.requiredGameVersions.toList()
        when (versions.size) {
            1 -> params += "gameVersion=${enc(versions.first())}"
            in 2..Int.MAX_VALUE -> params += "gameVersions=${enc(JSONArray(versions).toString())}"
        }
        if (query.categories.isNotEmpty()) {
            val categoryData = getJson("https://api.curseforge.com/v1/categories?gameId=432&classId=6")
                .optJSONArray("data") ?: JSONArray()
            val ids = buildList {
                for (i in 0 until categoryData.length()) {
                    val item = categoryData.optJSONObject(i) ?: continue
                    if (item.optString("name") in query.categories) add(item.optInt("id"))
                }
            }.distinct().take(10)
            if (ids.isNotEmpty()) params += "categoryIds=${enc(JSONArray(ids).toString())}"
        }
        val loaders = (query.loader?.takeIf { it.isNotBlank() && it != "UNKNOWN" }?.let(::listOf)
            ?: query.requiredLoaders.toList()).mapNotNull(::curseLoaderId).distinct()
        if (versions.isNotEmpty()) {
            when (loaders.size) {
                1 -> params += "modLoaderType=${loaders.first()}"
                in 2..Int.MAX_VALUE -> params += "modLoaderTypes=${enc(JSONArray(loaders).toString())}"
            }
        }
        val root = getJson("https://api.curseforge.com/v1/mods/search?${params.joinToString("&")}")
        val data = root.optJSONArray("data") ?: JSONArray()
        buildList {
            for (i in 0 until data.length()) {
                val item = data.optJSONObject(i) ?: continue
                val logo = item.optJSONObject("logo")
                add(
                    ModProject(
                        platform = ModPlatform.CURSEFORGE,
                        platformProjectId = item.optLong("id").toString(),
                        slug = item.optString("slug", item.optString("id")),
                        title = item.optString("name"),
                        description = item.optString("summary"),
                        downloads = item.optLong("downloadCount"),
                        iconUrl = logo?.optString("url")?.takeIf(String::isNotBlank)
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
        if (platform != ModPlatform.CURSEFORGE) return Result.failure(IllegalArgumentException("Неверная платформа"))
        return search(ModSearchQuery(platform = platform, gameVersion = gameVersion, loader = loader, offset = offset, limit = limit))
    }

    override suspend fun getVersions(project: ModProject): Result<List<ModVersion>> = requestResult {
        require(project.platform == ModPlatform.CURSEFORGE)
        val root = getJson("https://api.curseforge.com/v1/mods/${project.platformProjectId}/files?pageSize=50&index=0")
        val data = root.optJSONArray("data") ?: JSONArray()
        val modInfo = getJson("https://api.curseforge.com/v1/mods/${project.platformProjectId}").optJSONObject("data")
        val latestIndexes = modInfo?.optJSONArray("latestFilesIndexes") ?: JSONArray()
        val loaderByFileId = buildMap<Long, ModLoader> {
            for (index in 0 until latestIndexes.length()) {
                val entry = latestIndexes.optJSONObject(index) ?: continue
                val loader = curseLoader(entry.optInt("modLoader")) ?: continue
                put(entry.optLong("fileId"), loader)
            }
        }
        buildList {
            for (i in 0 until data.length()) {
                val file = data.optJSONObject(i) ?: continue
                if (!file.optBoolean("isAvailable", true)) continue
                val id = file.optLong("id").toString()
                val gameVersions = file.optJSONArray("gameVersions") ?: JSONArray()
                val loaders = loaderByFileId[id.toLongOrNull()]?.let { setOf(it) }.orEmpty()
                val hashes = file.optJSONArray("hashes") ?: JSONArray()
                val sha1 = (0 until hashes.length()).mapNotNull { hashes.optJSONObject(it) }
                    .firstOrNull { it.optInt("algo") == 1 }?.optString("value")?.takeIf(String::isNotBlank)
                val downloadUrl = file.optString("downloadUrl").takeIf(String::isNotBlank)
                    ?: getDownloadUrl(project.platformProjectId, id)
                val releaseType = when (file.optInt("releaseType", 1)) {
                    2 -> "beta"
                    3 -> "alpha"
                    else -> "release"
                }
                val date = file.optString("fileDate")
                val name = file.optString("displayName").ifBlank { file.optString("fileName") }
                add(
                    ModVersion(
                        platform = ModPlatform.CURSEFORGE,
                        platformFileId = id,
                        projectId = project.platformProjectId,
                        versionName = name,
                        versionNumber = name,
                        changelog = "",
                        datePublished = date,
                        releaseType = releaseType,
                        gameVersions = (0 until gameVersions.length()).map { gameVersions.optString(it) }.toSet(),
                        loaders = loaders,
                        fileName = file.optString("fileName").ifBlank { "curseforge-$id.jar" },
                        downloadUrl = downloadUrl,
                        sha256 = null,
                        sha1 = sha1
                    )
                )
            }
        }
    }

    override suspend fun getGameVersions(): Result<List<String>> = requestResult {
        val data = getJson("https://api.curseforge.com/v1/games/432/versions").optJSONArray("data") ?: JSONArray()
        buildList {
            for (i in 0 until data.length()) {
                val versions = data.optJSONObject(i)?.optJSONArray("versions") ?: continue
                for (j in 0 until versions.length()) versions.optString(j).takeIf(String::isNotBlank)?.let(::add)
            }
        }.distinct()
    }

    override suspend fun getCategories(): Result<List<String>> = requestResult {
        val data = getJson("https://api.curseforge.com/v1/categories?gameId=432&classId=6")
            .optJSONArray("data") ?: JSONArray()
        buildList {
            for (i in 0 until data.length()) data.optJSONObject(i)?.optString("name")
                ?.takeIf(String::isNotBlank)?.let(::add)
        }.distinct().sorted()
    }

    override suspend fun getLoaders(): Result<List<String>> =
        Result.success(listOf("Fabric", "Forge", "NeoForge", "Quilt"))

    override suspend fun getLicenses(): Result<List<Pair<String, String>>> = Result.success(emptyList())

    override suspend fun getProjectDescription(project: ModProject): Result<String> = requestResult {
        require(project.platform == ModPlatform.CURSEFORGE)
        val data = getJson("https://api.curseforge.com/v1/mods/${project.platformProjectId}/description")
        data.optString("data").ifBlank { project.description }
    }

    private fun getDownloadUrl(modId: String, fileId: String): String? =
        runCatching {
            getJson("https://api.curseforge.com/v1/mods/$modId/files/$fileId/download-url")
                .optString("data").takeIf(String::isNotBlank)
        }.getOrNull()

    private suspend fun <T> requestResult(block: () -> T): Result<T> =
        runCatching { withContext(Dispatchers.IO) { block() } }

    private fun getJson(address: String): JSONObject {
        val connection = (URL(address).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 15_000
            readTimeout = 25_000
            // CurseForge API terms prohibit caching API responses.
            useCaches = false
            setRequestProperty("Cache-Control", "no-cache, no-store")
            setRequestProperty("Pragma", "no-cache")
            setRequestProperty("User-Agent", "AmethystModBrowser/0.6.0 (Android)")
            setRequestProperty("Accept", "application/json")
            setRequestProperty("x-api-key", apiKey())
        }
        try {
            val code = connection.responseCode
            val body = (if (code in 200..299) connection.inputStream else connection.errorStream)
                ?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code !in 200..299) error("CurseForge HTTP $code: ${body.take(300)}")
            return JSONObject(body)
        } finally {
            connection.disconnect()
        }
    }

    private fun enc(value: String) = URLEncoder.encode(value, "UTF-8")

    private fun curseLoaderId(value: String): Int? = when (value.lowercase()) {
        "forge" -> 1
        "fabric" -> 4
        "quilt" -> 5
        "neoforge" -> 6
        else -> null
    }

    private fun curseLoader(id: Int): ModLoader? = when (id) {
        1 -> ModLoader.FORGE
        4 -> ModLoader.FABRIC
        5 -> ModLoader.QUILT
        6 -> ModLoader.NEOFORGE
        else -> null
    }
}
