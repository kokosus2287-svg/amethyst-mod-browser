package com.koss.amethystmodbrowser.integration.access

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import com.koss.amethystmodbrowser.domain.model.ModLoader
import com.koss.amethystmodbrowser.data.journal.ProjectJournal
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
        ProjectJournal.log(context, component = "Game scanner", event = "Scan started", details = "Root URI=$treeUri")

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
                            // Amethyst can leave the symbolic alias in launcher_profiles.json.
                            // Resolve it against Mojang's official manifest before inspecting metadata.
                            val aliasResolution = versionId?.let(MinecraftVersionResolver::resolveAlias)
                            val resolvedVersionId = aliasResolution?.id ?: versionId
                            val localMetadata = resolvedVersionId?.let {
                                readVersionMetadata(context, directory, it, gameDirectory)
                            }
                            val metadata = localMetadata ?: aliasResolution?.metadata
                            val minecraftVersion = detectMinecraftVersion(resolvedVersionId, metadata)
                            val detectedLoader = detectLoader(resolvedVersionId, metadata)
                            val profileName = profile.optString("name").trim().takeIf { it.isNotBlank() }
                            val displayName = resolveDisplayName(
                                profileName = profileName,
                                folderName = gameDirectory.name,
                                loader = detectedLoader,
                                minecraftVersion = minecraftVersion
                            )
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
                                    if (resolvedVersionId != versionId) {
                                        append(" • разрешённая версия: ")
                                        append(resolvedVersionId)
                                    }
                                    append(" • JSON версии: ")
                                    append(if (metadata != null) "прочитан" else "не найден")
                                    append(" • mainClass: ")
                                    append(metadata?.optString("mainClass")?.takeIf { it.isNotBlank() } ?: "не указан")
                                    append(" • inheritsFrom: ")
                                    append(metadata?.optString("inheritsFrom")?.takeIf { it.isNotBlank() } ?: "не указан")
                                    append(" • libraries: ")
                                    append(metadataLibraryNames(metadata).joinToString().ifBlank { "нет" })
                                },
                                minecraftVersion = minecraftVersion,
                                loader = detectedLoader
                            )
                            ProjectJournal.log(
                                context,
                                level = if (minecraftVersion == null || detectedLoader == null) "WARN" else "INFO",
                                component = "Game scanner",
                                event = "Profile inspected",
                                details = "name=$displayName; profileId=$profileId; gameDir=${gameDirectory.uri}; versionId=$versionId; resolvedVersionId=$resolvedVersionId; minecraft=$minecraftVersion; loader=$detectedLoader; metadata=${metadata != null}; metadataSource=${if (localMetadata != null) "local" else if (aliasResolution?.metadata != null) "mojang-manifest" else "missing"}; mainClass=${metadata?.optString("mainClass")}; libraries=${metadataLibraryNames(metadata)}"
                            )
                        }
                    }
                }.onFailure { error ->
                    ProjectJournal.log(context, "ERROR", "Game scanner", "launcher_profiles.json parse failed", "directory=$key", error)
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
        val discovered = results.values.sortedBy { it.name.lowercase() }
        ProjectJournal.log(
            context,
            component = "Game scanner",
            event = "Scan completed",
            details = "checkedDirectories=$checked; foundProfiles=${discovered.size}; root=$treeUri"
        )
        discovered.forEach { item ->
            ProjectJournal.log(
                context,
                level = if (item.minecraftVersion == null || item.loader == null) "WARN" else "INFO",
                component = "Game scanner",
                event = "Discovered game directory",
                details = "name=${item.name}; uri=${item.directory.uri}; minecraft=${item.minecraftVersion}; loader=${item.loader}; modsDir=${item.modsDirectory?.uri}; evidence=${item.evidence}"
            )
        }
        return discovered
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
                val versionDirectories = runCatching { versionsDirectory.listFiles().filter { it.isDirectory } }
                    .getOrDefault(emptyList())
                val exactDirectory = versionDirectories.firstOrNull {
                    it.name.equals(currentId, ignoreCase = true)
                }
                val candidates = listOfNotNull(exactDirectory) +
                    versionDirectories.filter { it.uri != exactDirectory?.uri }
                candidates.asSequence().flatMap { versionDirectory ->
                    runCatching { versionDirectory.listFiles().filter { it.isFile && it.name?.endsWith(".json", true) == true } }
                        .getOrDefault(emptyList()).asSequence()
                }.mapNotNull { metadataFile ->
                    runCatching {
                        context.contentResolver.openInputStream(metadataFile.uri)
                            ?.bufferedReader()?.use { JSONObject(it.readText()) }
                    }.getOrNull()
                }.firstOrNull { candidate ->
                    candidate.optString("id").equals(currentId, ignoreCase = true)
                } ?: exactDirectory?.findFile("$currentId.json")?.let { file ->
                    runCatching {
                        context.contentResolver.openInputStream(file.uri)?.bufferedReader()?.use { JSONObject(it.readText()) }
                    }.getOrNull()
                }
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

        val id = versionId?.lowercase() ?: return null
        if (exactMinecraftVersion.matches(id)) return id
        fabricOrQuiltVersion.find(id)?.groupValues?.getOrNull(1)?.let { return it }
        minecraftAtStart.find(id)?.groupValues?.getOrNull(1)?.let { return it }

        // Forge 26.x IDs: 26.3-66.0.13 -> Minecraft 26.3.
        Regex("""^(\d+\.\d+)-\d+\.""").find(id)?.groupValues?.getOrNull(1)?.let { return it }
        Regex("""^forge-(\d+\.\d+(?:\.\d+)?)(?:-|$)""")
            .find(id)?.groupValues?.getOrNull(1)?.let { return it }

        // NeoForge 26.x: 26.3.0.95 -> 26.3; legacy 21.4.0 -> Minecraft 1.21.4.
        val neo = Regex("""^(?:neoforge[- ])?(\d+)\.(\d+)\.(\d+)(?:\.(\d+))?(?:[-+].*)?$""")
            .matchEntire(id)
        if (neo != null) {
            val major = neo.groupValues[1].toIntOrNull() ?: return null
            val minor = neo.groupValues[2].toIntOrNull() ?: return null
            val patch = neo.groupValues[3].toIntOrNull() ?: return null
            if (major in 20..25) return "1.$major.$minor"
            if (major >= 26) return if (patch == 0) "$major.$minor" else "$major.$minor.$patch"
        }
        return null
    }

    internal fun detectLoader(versionId: String?, metadata: JSONObject?): ModLoader? {
        val evidence = buildString {
            append(versionId.orEmpty().lowercase())
            append(' ')
            append(metadata?.optString("mainClass").orEmpty().lowercase())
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
            "net.neoforged" in evidence || "neoforged.fml" in evidence || "neoforge" in evidence -> ModLoader.NEOFORGE
            "net.fabricmc:fabric-loader" in evidence || "net.fabricmc.loader" in evidence || "fabric-loader" in evidence -> ModLoader.FABRIC
            "org.quiltmc:quilt-loader" in evidence || "org.quiltmc.loader" in evidence || "quilt-loader" in evidence -> ModLoader.QUILT
            "net.minecraftforge:forge" in evidence || "net.minecraftforge.bootstrap" in evidence || "forge-" in evidence -> ModLoader.FORGE
            exactMinecraftVersion.matches(versionId.orEmpty()) && metadata != null -> ModLoader.VANILLA
            else -> null
        }
    }

    internal fun resolveDisplayName(
        profileName: String?,
        folderName: String?,
        loader: ModLoader?,
        minecraftVersion: String?
    ): String {
        val folder = folderName?.trim().orEmpty()
        val name = profileName?.trim().orEmpty()
        val loaderLabel = loader?.name?.lowercase()?.replaceFirstChar { it.uppercase() }.orEmpty()
        val genericLoaderName = name.isNotBlank() && loaderLabel.isNotBlank() &&
            name.equals(loaderLabel, ignoreCase = true)
        if (name.isNotBlank() && !genericLoaderName) return name
        if (folder.isNotBlank()) return folder
        return buildString {
            if (minecraftVersion != null) append(minecraftVersion)
            if (loader != null && loader != ModLoader.VANILLA) {
                if (isNotEmpty()) append(" • ")
                append(loaderLabel)
            }
        }.ifBlank { "Minecraft profile" }
    }

    private fun metadataLibraryNames(metadata: JSONObject?): List<String> {
        val libraries = metadata?.optJSONArray("libraries") ?: return emptyList()
        val names = (0 until libraries.length()).mapNotNull { index ->
            libraries.optJSONObject(index)?.optString("name")?.takeIf { it.isNotBlank() }
        }
        return if (names.size <= 3) names else names.take(3) + "+${names.size - 3} ещё"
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
