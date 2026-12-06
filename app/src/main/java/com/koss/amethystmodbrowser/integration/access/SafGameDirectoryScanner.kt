package com.koss.amethystmodbrowser.integration.access

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import org.json.JSONObject
import java.io.InputStreamReader

data class DiscoveredGameDirectory(
    val id: String,
    val name: String,
    val directory: DocumentFile,
    val modsDirectory: DocumentFile?,
    val evidence: String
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
            val hasMods = names.contains("mods")
            val hasVersions = names.contains("versions")
            val hasGameData = names.any { it in setOf("config", "resourcepacks", "saves", "shaderpacks") }
            val folderName = directory.name.orEmpty()
            val looksLikeGameRoot = hasMods || hasVersions ||
                (hasGameData && folderName.lowercase() !in setOf("android", "data", "files", "custom_instances"))

            if (looksLikeGameRoot) {
                val mods = dirs.firstOrNull { it.name.equals("mods", ignoreCase = true) }
                val evidence = when {
                    hasMods -> "Найдена папка mods"
                    hasVersions -> "Найдена папка versions"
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
}
