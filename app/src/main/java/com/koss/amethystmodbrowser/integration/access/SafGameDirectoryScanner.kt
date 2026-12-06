package com.koss.amethystmodbrowser.integration.access

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import com.koss.amethystmodbrowser.domain.model.ModLoader
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException

data class DiscoveredGameDirectory(
    val id: String,
    val name: String,
    val directory: DocumentFile,
    val modsDirectory: DocumentFile?,
    val evidence: String,
    val minecraftVersion: String? = null,
    val loader: ModLoader? = null
)

object SafGameDirectoryScanner {
    private const val MAX_DEPTH = 10
    private const val MAX_DIRECTORIES = 4000
    private val exactMinecraftVersion = Regex("""^\d+\.\d+(?:\.\d+)?$""")
    private val minecraftAtStart = Regex("""^(\d+\.\d+(?:\.\d+)?)(?:-|$)""")
    private val fabricOrQuiltVersion = Regex("""(?:fabric|quilt)-loader-[^-]+-(\d+\.\d+(?:\.\d+)?)""")

    fun scan(context: Context, treeUri: Uri): List<DiscoveredGameDirectory> {
        val root = DocumentFile.fromTreeUri(context, treeUri)
            ?: throw IllegalStateException("Не удалось открыть выбранную папку")
        require(root.canRead()) { "Нет разрешения на чтение выбранной папки" }

        val queue = ArrayDeque<Pair<DocumentFile, Int>>()
        queue.add(root to 0)
        val visited = HashSet<String>()
        val results = linkedMapOf<String, DiscoveredGameDirectory>()
        var checked = 0

        while (queue.isNotEmpty() && checked < MAX_DIRECTORIES) {
            val (directory, depth) = queue.removeFirst()
            if (!directory.isDirectory || depth > MAX_DEPTH) continue
            val key = directory.uri.toString()
            if (!visited.add(key)) continue
            checked++

            val children = runCatching { directory.listFiles().toList() }.getOrDefault(emptyList())
            val dirs = children.filter { it.isDirectory }
            val names = dirs.mapNotNull { it.name?.lowercase() }.toSet()
            val launcherProfiles = children.firstOrNull {
                it.isFile && it.name.equals("launcher_profiles.json", ignoreCase = true)
            }

            if (launcherProfiles != null) {
                runCatching {
                    val json = context.contentResolver.openInputStream(launcherProfiles.uri)
                        ?.bufferedReader()?.use { JSONObject(it.readText()) }
                        ?: throw IOException("Не удалось прочитать launcher_profiles.json")
                    val profiles = json.optJSONObject("profiles") ?: JSONObject()
                    val iterator = profiles.keys()
                    while (iterator.hasNext()) {
                        val profileId = iterator.next()
                        val profile = profiles.optJSONObject(profileId) ?: continue
                        val rawGameDir = profile.optString("gameDir").takeIf { it.isNotBlank() }
                        val gameDirectory = if (rawGameDir == null) directory
                            else resolveGameDirectory(root, rawGameDir)
                        if (gameDirectory != null && gameDirectory.isDirectory) {
                            val gameChildren = runCatching { gameDirectory.listFiles().toList() }
                                .getOrDefault(emptyList())
                            val mods = gameChildren.firstOrNull {
                                it.isDirectory && it.name.equals("mods", ignoreCase = true)
                            }
                            val versionId = profile.optString("lastVersionId").takeIf { it.isNotBlank() }
                            val metadata = versionId?.let {
                                readVersionMetadata(context, directory, it, gameDirectory)
                            }
                            val minecraftVersion = detectMinecraftVersion(versionId, metadata)
                            val detectedLoader = detectLoader(versionId, metadata)
                            val profileName = profile.optString("name").trim().takeIf { it.isNotBlank() }
                            val displayName = profileName ?: buildString {
                                if (minecraftVersion != null) append(minecraftVersion)
                                if (detectedLoader != null && detectedLoader != ModLoader.VANILLA) {
                                    if (isNotEmpty()) append(" • ")
                                    append(detectedLoader.name.lowercase().replaceFirstChar { it.uppercase() })
                                }
                            }.ifBlank { gameDirectory.name ?: "Minecraft profile" }
                            // Launcher profile data is authoritative: remove any heuristic entry
                            // for this physical folder, regardless of scan order.
                            results.entries.removeAll { (resultId, result) ->
                                resultId == gameDirectory.uri.toString() &&
                                    result.directory.uri.toString() == gameDirectory.uri.toString()
                            }
                            val profileDirectoryId = "${profileId}:${gameDirectory.uri}"
                            results[profileDirectoryId] = DiscoveredGameDirectory(
                                id = profileDirectoryId,
                                name = displayName,
                                directory = gameDirectory,
                                modsDirectory = mods,
                                evidence = buildString {
                                    append("Профиль из launcher_profiles.json: ")
                                    append(profileId)
                                    append(" • Minecraft: ")
                                    append(minecraftVersion ?: "не удалось определить")
                                    append(" • Загрузчик: ")
                                    append(detectedLoader?.name?.lowercase() ?: "не удалось определить")
                                    append(" • lastVersionId: ")
                                    append(versionId ?: "не указан")
                                    append(" • JSON версии: ")
                                    append(if (metadata != null) "прочитан" else "не найден")
                                },
                                minecraftVersion = minecraftVersion,
                                loader = detectedLoader
                            )
                        }
                    }
                }
            }

            // Do not treat .minecraft/versions as a profile: it only contains version JARs.
            val hasMods = names.contains("mods")
            val gameDataNames = setOf("config", "resourcepacks", "saves", "shaderpacks")
            val matchingGameData = names.intersect(gameDataNames)
            val folderName = directory.name.orEmpty()
            val isLauncherRoot = launcherProfiles != null
            val looksLikeGameRoot = !isLauncherRoot && (
                hasMods || matchingGameData.size >= 2
            ) && folderName.lowercase() !in setOf(
                "android", "data", "files", "custom_instances", "versions"
            )

            if (looksLikeGameRoot && results.values.none {
                    it.directory.uri.toString() == directory.uri.toString()
                }) {
                val mods = dirs.firstOrNull { it.name.equals("mods", ignoreCase = true) }
                val versionIds = runCatching {
                    directory.findFile("versions")
                        ?.takeIf { it.isDirectory }
                        ?.listFiles()
                        ?.filter { it.isDirectory }
                        ?.mapNotNull { it.name }
                        .orEmpty()
                }.getOrDefault(emptyList())
                val inferredVersionId = selectUnambiguousVersionId(versionIds, folderName)
                val inferredMetadata = inferredVersionId?.let {
                    readVersionMetadata(context, directory, it, directory)
                }
                val inferredMinecraftVersion = detectMinecraftVersion(inferredVersionId, inferredMetadata)
                val inferredLoader = detectLoader(inferredVersionId, inferredMetadata)
                results[key] = DiscoveredGameDirectory(
                    id = key,
                    name = folderName.ifBlank { "Игровая папка" },
                    directory = directory,
                    modsDirectory = mods,
                    evidence = buildString {
                        append(if (hasMods) "Найдена папка mods" else
                            "Найдены игровые папки: ${matchingGameData.joinToString()}")
                        append(" • lastVersionId: ")
                        append(inferredVersionId ?: "неоднозначно / не найден")
                        append(" • Minecraft JSON: ")
                        append(if (inferredMetadata != null) "прочитан" else "не найден")
                        append(" • Minecraft: ")
                        append(inferredMinecraftVersion ?: "не удалось определить")
                        append(" • Загрузчик: ")
                        append(inferredLoader?.name?.lowercase() ?: "не удалось определить")
                    },
                    minecraftVersion = inferredMinecraftVersion,
                    loader = inferredLoader
                )
            }

            dirs.forEach { child ->
                val name = child.name.orEmpty().lowercase()
                if (name !in setOf(".git", "cache", "caches", "logs", "libraries", "assets", "versions")) {
                    queue.add(child to depth + 1)
                }
            }
        }
        return results.values.sortedBy { it.name.lowercase() }
    }

    private fun readVersionMetadata(
        context: Context,
        launcherRoot: DocumentFile,
        versionId: String,
        gameDirectory: DocumentFile
    ): JSONObject? {
        // Most launchers keep version metadata in the shared launcher root. Some
        // custom installations also keep a versions directory inside gameDir.
        val roots = listOf(launcherRoot, gameDirectory).distinctBy { it.uri.toString() }
        val visited = mutableSetOf<String>()
        val mergedLibraries = JSONArray()
        var primary: JSONObject? = null
        var resolvedBaseVersion: String? = null
        var currentId = versionId

        while (currentId.isNotBlank() && visited.add(currentId) && visited.size <= 8) {
            val metadata = roots.firstNotNullOfOrNull { root ->
                val versionsDirectory = root.findFile("versions")?.takeIf { it.isDirectory }
                    ?: return@firstNotNullOfOrNull null
                val versionDirectory = versionsDirectory.findFile(currentId)?.takeIf { it.isDirectory }
                    ?: return@firstNotNullOfOrNull null
                val metadataFile = versionDirectory.findFile("$currentId.json")?.takeIf { it.isFile }
                    ?: return@firstNotNullOfOrNull null
                runCatching {
                    context.contentResolver.openInputStream(metadataFile.uri)
                        ?.bufferedReader()?.use { JSONObject(it.readText()) }
                }.getOrNull()
            } ?: break

            if (primary == null) primary = metadata
            val libraries = metadata.optJSONArray("libraries")
            if (libraries != null) {
                for (index in 0 until libraries.length()) {
                    libraries.optJSONObject(index)?.let { mergedLibraries.put(it) }
                }
            }

            val parentId = metadata.optString("inheritsFrom").takeIf { it.isNotBlank() }
                ?: break
            if (exactMinecraftVersion.matches(parentId)) {
                resolvedBaseVersion = parentId
                break
            }
            currentId = parentId
        }

        return primary?.apply {
            put("libraries", mergedLibraries)
            resolvedBaseVersion?.let { put("resolvedBaseVersion", it) }
        }
    }

    internal fun selectUnambiguousVersionId(versionIds: List<String>, gameDirectoryName: String?): String? {
        val uniqueIds = versionIds.filter { it.isNotBlank() }.distinct()
        val exactNameMatches = uniqueIds.filter {
            it.equals(gameDirectoryName?.trim(), ignoreCase = true)
        }
        return exactNameMatches.singleOrNull() ?: uniqueIds.singleOrNull()
    }

    internal fun detectMinecraftVersion(versionId: String?, metadata: JSONObject?): String? {
        val resolvedBase = metadata?.optString("resolvedBaseVersion")?.takeIf { it.isNotBlank() }
        if (resolvedBase != null && exactMinecraftVersion.matches(resolvedBase)) return resolvedBase

        val inherited = metadata?.optString("inheritsFrom")?.takeIf { it.isNotBlank() }
        if (inherited != null && exactMinecraftVersion.matches(inherited)) return inherited

        val metadataId = metadata?.optString("id")?.takeIf { it.isNotBlank() }
        if (metadataId != null && exactMinecraftVersion.matches(metadataId)) return metadataId

        if (versionId == null) return null
        if (exactMinecraftVersion.matches(versionId)) return versionId

        fabricOrQuiltVersion.find(versionId.lowercase())?.groupValues?.getOrNull(1)?.let { return it }
        minecraftAtStart.find(versionId)?.groupValues?.getOrNull(1)?.let { return it }
        Regex("""^forge-(\d+\.\d+(?:\.\d+)?)(?:-|$)""")
            .find(versionId.lowercase())?.groupValues?.getOrNull(1)?.let { return it }

        // NeoForge version 21.4.x corresponds to Minecraft 1.21.4; older
        // NeoForge 20.4.x corresponds to Minecraft 1.20.4.
        val neo = Regex("""^neoforge-(\d+)\.(\d+)(?:\.\d+)?$""")
            .matchEntire(versionId.lowercase())
        if (neo != null) {
            val major = neo.groupValues[1].toIntOrNull()
            val minor = neo.groupValues[2].toIntOrNull()
            if (major != null && minor != null && major in 20..99) {
                // Legacy NeoForge numbering 20.4.x maps to MC 1.20.4.
                // New date-based Minecraft versions (26.1+) retain their 26.x form.
                return if (major >= 26) "$major.$minor" else "1.$major.$minor"
            }
        }
        return null
    }

    internal fun detectLoader(versionId: String?, metadata: JSONObject?): ModLoader? {
        val evidence = buildString {
            append(versionId.orEmpty().lowercase())
            append(' ')
            val libraries = metadata?.optJSONArray("libraries")
            if (libraries != null) {
                for (i in 0 until libraries.length()) {
                    append(libraries.optJSONObject(i)?.optString("name").orEmpty().lowercase())
                    append(' ')
                }
            }
        }
        return when {
            "net.neoforged" in evidence || "neoforge" in evidence -> ModLoader.NEOFORGE
            "net.fabricmc:fabric-loader" in evidence || "fabric-loader" in evidence -> ModLoader.FABRIC
            "org.quiltmc:quilt-loader" in evidence || "quilt-loader" in evidence -> ModLoader.QUILT
            "net.minecraftforge:forge" in evidence || "forge-" in evidence -> ModLoader.FORGE
            exactMinecraftVersion.matches(versionId.orEmpty()) && metadata != null -> ModLoader.VANILLA
            else -> null
        }
    }

    private fun resolveGameDirectory(root: DocumentFile, rawPath: String): DocumentFile? {
        var relative = rawPath.replace('\\', '/')
        val filesMarker = "/files/"
        if (relative.contains(filesMarker)) {
            relative = relative.substringAfter(filesMarker)
        } else {
            relative = relative.trimStart('/')
            val androidDataMarker = "Android/data/"
            if (relative.startsWith(androidDataMarker)) {
                val parts = relative.split('/')
                val filesIndex = parts.indexOf("files")
                if (filesIndex >= 0 && filesIndex + 1 < parts.size) {
                    relative = parts.drop(filesIndex + 1).joinToString("/")
                }
            }
        }
        var current = root
        for (segment in relative.split('/').filter { it.isNotBlank() && it != "." }) {
            if (segment == "..") return null
            current = current.findFile(segment)?.takeIf { it.isDirectory } ?: return null
        }
        return current
    }
}
