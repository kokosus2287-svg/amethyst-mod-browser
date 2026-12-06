package com.koss.amethystmodbrowser.integration.access

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import org.json.JSONObject
import java.io.IOException
import java.io.InputStreamReader

data class DiscoveredGameDirectory(
    val id: String,
    val name: String,
    val directory: DocumentFile,
    val modsDirectory: DocumentFile?,
    val evidence: String,
    val minecraftVersion: String? = null,
    val loader: com.koss.amethystmodbrowser.domain.model.ModLoader? = null
)

object SafGameDirectoryScanner {
    private const val MAX_DEPTH = 10
    private const val MAX_DIRECTORIES = 4000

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

            // Amethyst profiles can point at custom gameDir paths outside .minecraft.
            // Resolve those paths relative to the user-granted SAF tree.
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
                        val profileKey = iterator.next()
                        val profile = profiles.optJSONObject(profileKey) ?: continue
                        val rawGameDir = profile.optString("gameDir").takeIf { it.isNotBlank() }
                        val gameDirectory = if (rawGameDir == null) directory
                            else resolveGameDirectory(root, rawGameDir)
                        if (gameDirectory != null && gameDirectory.isDirectory) {
                            val gameChildren = runCatching { gameDirectory.listFiles().toList() }
                                .getOrDefault(emptyList())
                            val mods = gameChildren.firstOrNull {
                                it.isDirectory && it.name.equals("mods", ignoreCase = true)
                            }
                            results[gameDirectory.uri.toString()] = DiscoveredGameDirectory(
                                id = gameDirectory.uri.toString(),
                                name = profile.optString("name").ifBlank {
                                    gameDirectory.name ?: "Minecraft profile"
                                },
                                directory = gameDirectory,
                                modsDirectory = mods,
                                evidence = "Путь сборки найден в launcher_profiles.json",
                                minecraftVersion = profile.optString("lastVersionId").let { id ->
                                    Regex("""\\d+\\.\\d+(?:\\.\\d+)?""").find(id)?.value
                                },
                                loader = profile.optString("lastVersionId").lowercase().let { id ->
                                    when {
                                        "fabric" in id -> com.koss.amethystmodbrowser.domain.model.ModLoader.FABRIC
                                        "neoforge" in id -> com.koss.amethystmodbrowser.domain.model.ModLoader.NEOFORGE
                                        "forge" in id -> com.koss.amethystmodbrowser.domain.model.ModLoader.FORGE
                                        "quilt" in id -> com.koss.amethystmodbrowser.domain.model.ModLoader.QUILT
                                        else -> null
                                    }
                                }
                            )
                        }
                    }
                }
            }
            val hasMods = names.contains("mods")
            val hasGameData = names.any { it in setOf("config", "resourcepacks", "saves", "shaderpacks") }
            val folderName = directory.name.orEmpty()
            val isLauncherRoot = launcherProfiles != null
            val looksLikeGameRoot = !isLauncherRoot && (hasMods ||
                (hasGameData && folderName.lowercase() !in setOf("android", "data", "files", "custom_instances")))

            if (looksLikeGameRoot) {
                val mods = dirs.firstOrNull { it.name.equals("mods", ignoreCase = true) }
                val evidence = when {
                    hasMods -> "Найдена папка mods"
                    else -> "Найдены игровые папки: ${names.filter { it in setOf("config", "resourcepacks", "saves", "shaderpacks") }.joinToString()}"
                }
                results[key] = DiscoveredGameDirectory(
                    id = key,
                    name = folderName.ifBlank { "Игровая папка" },
                    directory = directory,
                    modsDirectory = mods,
                    evidence = evidence
                )
            }

            dirs.forEach { child ->
                val name = child.name.orEmpty().lowercase()
                if (name !in setOf(".git", "cache", "caches", "logs", "libraries", "assets")) {
                    queue.add(child to depth + 1)
                }
            }
        }
        return results.values.sortedBy { it.name.lowercase() }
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
