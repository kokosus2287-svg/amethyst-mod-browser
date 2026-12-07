package com.koss.amethystmodbrowser.integration.download

import android.content.Context
import androidx.documentfile.provider.DocumentFile
import com.koss.amethystmodbrowser.domain.model.ModLoader
import com.koss.amethystmodbrowser.domain.model.ModPlatform
import com.koss.amethystmodbrowser.domain.model.ModVersion
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

data class DependencyInstallReport(
    val downloaded: Int,
    val reused: Int,
    val alreadyPresent: Int,
    val unsupported: Int,
    val warnings: List<String>
)

private data class ModrinthDependency(val projectId: String?, val versionId: String?, val type: String)
private data class ModrinthVersionRecord(val version: ModVersion, val dependencies: List<ModrinthDependency>)

/** Resolves only required Modrinth dependencies recursively, in dependency-first order. */
class ModrinthDependencyInstaller(private val context: Context) {
    suspend fun installForBuild(
        build: DocumentFile,
        minecraftVersion: String?,
        loader: ModLoader?,
        knownBuilds: List<DocumentFile>,
        installer: ModDownloadInstaller
    ): Result<DependencyInstallReport> = withContext(Dispatchers.IO) {
        runCatching {
            val mods = build.findFile("mods")?.takeIf { it.isDirectory }
                ?: return@runCatching DependencyInstallReport(0, 0, 0, 0, listOf("В сборке нет папки mods."))
            val roots = mutableListOf<ModrinthVersionRecord>()
            val warnings = mutableListOf<String>()
            var unsupported = 0
            mods.listFiles().filter { it.isFile && it.name?.endsWith(".jar", true) == true }.forEach { jar ->
                val record = runCatching {
                    val hash = context.contentResolver.openInputStream(jar.uri)?.use(::sha1)
                        ?: error("Не удалось прочитать ${jar.name}")
                    getVersionByHash(hash)
                }.onFailure { warnings += "${jar.name}: ${it.message}" }.getOrNull()
                if (record == null) unsupported++ else roots += record
            }
            installResolved(roots, build, minecraftVersion.orEmpty(), loader ?: ModLoader.UNKNOWN,
                knownBuilds, installer, unsupported, warnings)
        }
    }

    suspend fun installForVersion(
        rootVersion: ModVersion,
        build: DocumentFile,
        minecraftVersion: String?,
        loader: ModLoader?,
        knownBuilds: List<DocumentFile>,
        installer: ModDownloadInstaller
    ): Result<DependencyInstallReport> = withContext(Dispatchers.IO) {
        runCatching {
            require(rootVersion.platform == ModPlatform.MODRINTH) {
                "Автоматические зависимости пока доступны только для Modrinth."
            }
            val root = getVersionById(rootVersion.platformFileId)
                ?: findVersionForProject(rootVersion)
                ?: error("Не удалось получить сведения о зависимостях этой версии Modrinth.")
            installResolved(listOf(root), build, minecraftVersion.orEmpty(), loader ?: ModLoader.UNKNOWN,
                knownBuilds, installer, 0, mutableListOf())
        }
    }

    private suspend fun installResolved(
        roots: List<ModrinthVersionRecord>,
        build: DocumentFile,
        gameVersion: String,
        loader: ModLoader,
        knownBuilds: List<DocumentFile>,
        installer: ModDownloadInstaller,
        unsupported: Int,
        warnings: MutableList<String>
    ): DependencyInstallReport {
        if (gameVersion.isBlank() || loader == ModLoader.UNKNOWN || loader == ModLoader.VANILLA) {
            warnings += "Не удалось надёжно определить версию Minecraft или загрузчик; зависимости не устанавливались."
            return DependencyInstallReport(0, 0, 0, unsupported, warnings.distinct())
        }
        val loaderName = when (loader) {
            ModLoader.FABRIC -> "fabric"
            ModLoader.FORGE -> "forge"
            ModLoader.NEOFORGE -> "neoforge"
            ModLoader.QUILT -> "quilt"
            else -> "unknown"
        }
        val ordered = linkedMapOf<String, ModrinthVersionRecord>()
        val visited = mutableSetOf<String>()

        suspend fun collect(record: ModrinthVersionRecord, depth: Int) {
            if (depth > 12) {
                warnings += "Превышена максимальная глубина цепочки зависимостей."
                return
            }
            if (!visited.add(record.version.platformFileId)) return
            record.dependencies.filter { it.type == "required" }.forEach { dep ->
                val resolved = runCatching { resolve(dep, gameVersion, loaderName) }
                    .onFailure { warnings += "Зависимость ${dep.projectId ?: dep.versionId}: ${it.message}" }
                    .getOrNull()
                if (resolved == null) {
                    warnings += "Не удалось разрешить обязательную зависимость ${dep.projectId ?: dep.versionId ?: "без ID"}."
                } else if (!compatible(resolved.version, gameVersion, loaderName)) {
                    warnings += "Зависимость ${resolved.version.fileName} несовместима с этой сборкой."
                } else {
                    collect(resolved, depth + 1)
                    ordered.putIfAbsent(resolved.version.platformFileId, resolved)
                }
            }
        }
        roots.forEach { collect(it, 0) }
        if (ordered.size > 100) error("Слишком много зависимостей (${ordered.size}); установка остановлена.")

        val mods = build.findFile("mods")?.takeIf { it.isDirectory }
        val hashes = mutableSetOf<String>()
        val installedProjects = mutableMapOf<String, String>()
        val rootByHash = roots.mapNotNull { it.version.sha1?.let { hash -> hash to it } }.toMap()
        mods?.listFiles()?.filter { it.isFile && it.name?.endsWith(".jar", true) == true }?.forEach { jar ->
            runCatching {
                val hash = context.contentResolver.openInputStream(jar.uri)?.use(::sha1)
                    ?: return@runCatching
                hashes += hash
                val metadata = rootByHash[hash] ?: getVersionByHash(hash)
                if (metadata != null) installedProjects[metadata.version.projectId] = metadata.version.platformFileId
            }.onFailure { warnings += "Не удалось проверить ${jar.name}: ${it.message}" }
        }

        var downloaded = 0
        var reused = 0
        var alreadyPresent = 0
        ordered.values.forEach { dependency ->
            val version = dependency.version
            if (version.sha1 != null && version.sha1 in hashes) {
                alreadyPresent++
                return@forEach
            }
            val existingVersion = installedProjects[version.projectId]
            if (existingVersion != null && existingVersion != version.platformFileId) {
                warnings += "В сборке уже установлена другая версия проекта ${version.projectId}; конфликт пропущен."
                return@forEach
            }
            installer.installOrReuse(version, build, knownBuilds).onSuccess { installed ->
                if (installed.reusedLocalCopy) reused++ else downloaded++
                version.sha1?.let(hashes::add)
                installedProjects[version.projectId] = version.platformFileId
            }.onFailure { warnings += "${version.fileName}: ${it.message}" }
        }
        return DependencyInstallReport(downloaded, reused, alreadyPresent, unsupported, warnings.distinct())
    }

    private suspend fun resolve(dep: ModrinthDependency, game: String, loader: String): ModrinthVersionRecord? {
        dep.versionId?.let { id ->
            val exact = getVersionById(id) ?: return null
            return exact.takeIf { compatible(it.version, game, loader) }
        }
        val projectId = dep.projectId ?: return null
        return getProjectVersions(projectId).filter { compatible(it.version, game, loader) }
            .sortedWith(compareBy<ModrinthVersionRecord> { it.version.releaseType != "release" }
                .thenByDescending { it.version.datePublished }).firstOrNull()
    }

    private suspend fun findVersionForProject(version: ModVersion): ModrinthVersionRecord? =
        getProjectVersions(version.projectId).firstOrNull {
            it.version.versionNumber == version.versionNumber ||
                it.version.fileName.equals(version.fileName, true)
        }

    private suspend fun getVersionByHash(hash: String) =
        getVersion("https://api.modrinth.com/v2/version_file/$hash?algorithm=sha1")

    private suspend fun getVersionById(id: String) =
        if (id.isBlank()) null else getVersion("https://api.modrinth.com/v2/version/$id")

    private suspend fun getProjectVersions(projectId: String): List<ModrinthVersionRecord> {
        val body = request("https://api.modrinth.com/v2/project/$projectId/version") ?: return emptyList()
        val array = JSONArray(body)
        return buildList {
            for (i in 0 until array.length()) array.optJSONObject(i)?.let(::parseVersion)?.let(::add)
        }
    }

    private suspend fun getVersion(url: String): ModrinthVersionRecord? =
        request(url)?.let { parseVersion(JSONObject(it)) }

    private fun parseVersion(json: JSONObject): ModrinthVersionRecord? {
        val files = json.optJSONArray("files") ?: return null
        val file = (0 until files.length()).mapNotNull { files.optJSONObject(it) }
            .firstOrNull { it.optBoolean("primary") } ?: files.optJSONObject(0) ?: return null
        val id = json.optString("id").takeIf { it.isNotBlank() } ?: return null
        val projectId = json.optString("project_id").takeIf { it.isNotBlank() } ?: return null
        val loaders = json.optJSONArray("loaders") ?: JSONArray()
        val loaderSet = buildSet {
            for (i in 0 until loaders.length()) when (loaders.optString(i).lowercase()) {
                "fabric" -> add(ModLoader.FABRIC)
                "forge" -> add(ModLoader.FORGE)
                "neoforge" -> add(ModLoader.NEOFORGE)
                "quilt" -> add(ModLoader.QUILT)
            }
        }
        val gameVersions = json.optJSONArray("game_versions") ?: JSONArray()
        val fileHashes = file.optJSONObject("hashes")
        val version = ModVersion(
            platform = ModPlatform.MODRINTH,
            platformFileId = id,
            projectId = projectId,
            versionName = json.optString("name", json.optString("version_number")),
            versionNumber = json.optString("version_number"),
            changelog = json.optString("changelog"),
            datePublished = json.optString("date_published"),
            releaseType = json.optString("version_type", "release"),
            gameVersions = (0 until gameVersions.length()).map { gameVersions.optString(it) }.toSet(),
            loaders = loaderSet,
            fileName = file.optString("filename").ifBlank { "mod-$id.jar" },
            downloadUrl = file.optString("url").takeIf { it.startsWith("https://") },
            sha256 = fileHashes?.optString("sha256")?.takeIf { it.isNotBlank() },
            sha1 = fileHashes?.optString("sha1")?.takeIf { it.isNotBlank() }
        )
        val dependencies = json.optJSONArray("dependencies") ?: JSONArray()
        val parsed = buildList {
            for (i in 0 until dependencies.length()) {
                val item = dependencies.optJSONObject(i) ?: continue
                add(ModrinthDependency(
                    projectId = item.optString("project_id").takeIf { it.isNotBlank() && it != "null" },
                    versionId = item.optString("version_id").takeIf { it.isNotBlank() && it != "null" },
                    type = item.optString("dependency_type")
                ))
            }
        }
        return ModrinthVersionRecord(version, parsed)
    }

    private fun compatible(version: ModVersion, game: String, loader: String): Boolean {
        val gameOk = version.gameVersions.isEmpty() || game in version.gameVersions
        val expectedLoader = when (loader) {
            "fabric" -> ModLoader.FABRIC
            "forge" -> ModLoader.FORGE
            "neoforge" -> ModLoader.NEOFORGE
            "quilt" -> ModLoader.QUILT
            else -> ModLoader.UNKNOWN
        }
        val loaderOk = version.loaders.isEmpty() || expectedLoader == ModLoader.UNKNOWN || expectedLoader in version.loaders
        return gameOk && loaderOk
    }

    private suspend fun request(address: String): String? = withContext(Dispatchers.IO) {
        val connection = (URL(address).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 30_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "kokosus2287-svg/AmethystModBrowser/0.5.9 (Android)")
            setRequestProperty("Accept", "application/json")
        }
        try {
            val code = connection.responseCode
            if (code == 404) return@withContext null
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val body = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            check(code in 200..299) { "Modrinth HTTP $code: ${body.take(250)}" }
            body
        } finally {
            connection.disconnect()
        }
    }

    private fun sha1(input: InputStream): String {
        val digest = MessageDigest.getInstance("SHA-1")
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            digest.update(buffer, 0, count)
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
