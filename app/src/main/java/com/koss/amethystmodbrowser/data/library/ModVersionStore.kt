package com.koss.amethystmodbrowser.data.library

import android.content.Context
import androidx.documentfile.provider.DocumentFile
import com.koss.amethystmodbrowser.domain.model.ModVersion
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.zip.ZipFile

data class StoredModArtifact(
    val sha256: String,
    val fileName: String,
    val sizeBytes: Long,
    val displayName: String,
    val modId: String?,
    val modVersion: String?,
    val source: String,
    val originBuildId: String?,
    val originBuildName: String?,
    val platform: String?,
    val projectId: String?,
    val platformFileId: String?,
    val versionName: String?,
    val importedAt: Long,
    val installedBuildIds: Set<String>
)

class ModVersionStore(context: Context) {
    private val appContext = context.applicationContext
    private val root = File(appContext.filesDir, "mod-library")
    private val objects = File(root, "objects")
    private val index = File(root, "index.json")

    init {
        check(objects.exists() || objects.mkdirs()) { "Не удалось создать каталог библиотеки модов" }
    }

    @Synchronized
    fun list(): List<StoredModArtifact> = readIndex().values.sortedByDescending { it.importedAt }

    @Synchronized
    fun importFromBuild(file: DocumentFile, buildId: String, buildName: String): StoredModArtifact {
        require(file.isFile && file.name?.endsWith(".jar", ignoreCase = true) == true) {
            "Можно импортировать только JAR-файлы модов"
        }
        val name = safeFileName(file.name ?: "mod.jar")
        val temp = File(root, "import-${System.nanoTime()}.part")
        try {
            val input = appContext.contentResolver.openInputStream(file.uri)
                ?: error("Не удалось открыть ${file.name}")
            input.use { source -> FileOutputStream(temp).use { source.copyTo(it) } }
            return register(
                sourceFile = temp,
                fileName = name,
                source = "build",
                originBuildId = buildId,
                originBuildName = buildName,
                installedBuildId = buildId
            )
        } finally {
            temp.delete()
        }
    }

    @Synchronized
    fun saveDownloaded(version: ModVersion, sourceFile: File): StoredModArtifact =
        register(
            sourceFile = sourceFile,
            fileName = safeFileName(version.fileName),
            source = "download",
            originBuildId = null,
            originBuildName = null,
            installedBuildId = null,
            version = version
        )

    @Synchronized
    fun markInstalled(sha256: String, buildId: String) {
        val entries = readIndex()
        val entry = entries[sha256] ?: return
        entries[sha256] = entry.copy(installedBuildIds = entry.installedBuildIds + buildId)
        writeIndex(entries)
    }

    @Synchronized
    fun installToBuild(artifact: StoredModArtifact, gameDirectory: DocumentFile, buildId: String): String {
        require(gameDirectory.isDirectory && gameDirectory.canWrite()) {
            "Нет доступа на запись в выбранную сборку"
        }
        val source = File(objects, "${artifact.sha256}.jar")
        check(source.isFile && sha256(source) == artifact.sha256) {
            "Оригинал в хранилище отсутствует или повреждён"
        }
        val mods = gameDirectory.findFile("mods")?.takeIf { it.isDirectory }
            ?: gameDirectory.createDirectory("mods")
            ?: error("Не удалось создать папку mods")
        val existing = mods.findFile(artifact.fileName)
        check(existing == null) {
            "Файл ${artifact.fileName} уже существует. Он не был перезаписан."
        }
        val destination = mods.createFile("application/java-archive", artifact.fileName)
            ?: error("Не удалось создать JAR в папке mods")
        try {
            appContext.contentResolver.openOutputStream(destination.uri, "wt")?.use { output ->
                source.inputStream().use { it.copyTo(output) }
            } ?: error("Не удалось открыть файл назначения")
            markInstalled(artifact.sha256, buildId)
            return artifact.fileName
        } catch (error: Exception) {
            destination.delete()
            throw error
        }
    }

    private fun register(
        sourceFile: File,
        fileName: String,
        source: String,
        originBuildId: String?,
        originBuildName: String?,
        installedBuildId: String?,
        version: ModVersion? = null
    ): StoredModArtifact {
        require(sourceFile.isFile && sourceFile.length() > 0L) { "JAR пустой или недоступен" }
        val hash = sha256(sourceFile)
        version?.sha256?.let { expected ->
            check(expected.equals(hash, ignoreCase = true)) { "SHA-256 файла не совпадает с каталогом модов" }
        }

        val destination = File(objects, "$hash.jar")
        if (destination.exists() && sha256(destination) != hash) {
            check(destination.delete()) { "Повреждённую копию оригинала не удалось заменить" }
        }
        if (!destination.exists()) {
            val staged = File(objects, "$hash.part")
            sourceFile.inputStream().use { input -> FileOutputStream(staged).use { input.copyTo(it) } }
            check(staged.renameTo(destination)) {
                staged.delete()
                "Не удалось сохранить оригинал мода в библиотеку"
            }
        }

        val metadata = inspectJar(destination)
        val entries = readIndex()
        val previous = entries[hash]
        val entry = StoredModArtifact(
            sha256 = hash,
            fileName = fileName,
            sizeBytes = destination.length(),
            displayName = metadata.displayName ?: version?.let { it.versionName }?.takeIf { it.isNotBlank() }
                ?: fileName.removeSuffix(".jar"),
            modId = metadata.modId,
            modVersion = metadata.version ?: version?.versionNumber,
            source = if (previous != null && previous.source != source) "multiple" else source,
            originBuildId = originBuildId ?: previous?.originBuildId,
            originBuildName = originBuildName ?: previous?.originBuildName,
            platform = version?.platform?.name ?: previous?.platform,
            projectId = version?.projectId ?: previous?.projectId,
            platformFileId = version?.platformFileId ?: previous?.platformFileId,
            versionName = version?.versionName ?: previous?.versionName,
            importedAt = previous?.importedAt ?: System.currentTimeMillis(),
            installedBuildIds = previous?.installedBuildIds.orEmpty() + listOfNotNull(installedBuildId)
        )
        entries[hash] = entry
        writeIndex(entries)
        return entry
    }

    private fun inspectJar(file: File): ModJarMetadata {
        return runCatching {
            ZipFile(file).use { zip ->
                val jsonEntries = listOf("fabric.mod.json", "quilt.mod.json")
                for (path in jsonEntries) {
                    val entry = zip.getEntry(path) ?: continue
                    val text = zip.getInputStream(entry).bufferedReader().use { it.readText().take(256 * 1024) }
                    return@use ModJarMetadataParser.parseJson(text, quilt = path == "quilt.mod.json")
                }
                val tomlEntries = listOf("META-INF/neoforge.mods.toml", "META-INF/mods.toml")
                for (path in tomlEntries) {
                    val entry = zip.getEntry(path) ?: continue
                    val text = zip.getInputStream(entry).bufferedReader().use { it.readText().take(256 * 1024) }
                    return@use ModJarMetadataParser.parseToml(text)
                }
                ModJarMetadata(null, null, null)
            }
        }.getOrDefault(ModJarMetadata(null, null, null))
    }

    private fun readIndex(): MutableMap<String, StoredModArtifact> {
        if (!index.isFile) return linkedMapOf()
        val array = runCatching {
            JSONObject(index.readText()).optJSONArray("artifacts") ?: JSONArray()
        }.getOrElse { JSONArray() }
        val result = linkedMapOf<String, StoredModArtifact>()
        for (i in 0 until array.length()) {
            val item = array.optJSONObject(i) ?: continue
            val hash = item.optString("sha256")
            if (hash.isBlank()) continue
            val installed = item.optJSONArray("installedBuildIds") ?: JSONArray()
            result[hash] = StoredModArtifact(
                sha256 = hash,
                fileName = item.optString("fileName"),
                sizeBytes = item.optLong("sizeBytes"),
                displayName = item.optString("displayName"),
                modId = item.optString("modId").takeIf(String::isNotBlank),
                modVersion = item.optString("modVersion").takeIf(String::isNotBlank),
                source = item.optString("source", "unknown"),
                originBuildId = item.optString("originBuildId").takeIf(String::isNotBlank),
                originBuildName = item.optString("originBuildName").takeIf(String::isNotBlank),
                platform = item.optString("platform").takeIf(String::isNotBlank),
                projectId = item.optString("projectId").takeIf(String::isNotBlank),
                platformFileId = item.optString("platformFileId").takeIf(String::isNotBlank),
                versionName = item.optString("versionName").takeIf(String::isNotBlank),
                importedAt = item.optLong("importedAt"),
                installedBuildIds = buildSet {
                    for (j in 0 until installed.length()) installed.optString(j).takeIf(String::isNotBlank)?.let(::add)
                }
            )
        }
        return result
    }

    private fun writeIndex(entries: Map<String, StoredModArtifact>) {
        val array = JSONArray()
        entries.values.forEach { item ->
            array.put(JSONObject().apply {
                put("sha256", item.sha256)
                put("fileName", item.fileName)
                put("sizeBytes", item.sizeBytes)
                put("displayName", item.displayName)
                put("modId", item.modId)
                put("modVersion", item.modVersion)
                put("source", item.source)
                put("originBuildId", item.originBuildId)
                put("originBuildName", item.originBuildName)
                put("platform", item.platform)
                put("projectId", item.projectId)
                put("platformFileId", item.platformFileId)
                put("versionName", item.versionName)
                put("importedAt", item.importedAt)
                put("installedBuildIds", JSONArray(item.installedBuildIds.toList()))
            })
        }
        val staged = File(root, "index.json.tmp")
        FileOutputStream(staged).use { output ->
            output.write(JSONObject().put("schemaVersion", 1).put("artifacts", array).toString().toByteArray())
            output.fd.sync()
        }
        check(staged.renameTo(index) || run {
            index.delete()
            staged.renameTo(index)
        }) { "Не удалось атомарно обновить индекс библиотеки" }
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun safeFileName(value: String): String =
        File(value.replace('\\', '/')).name
            .replace(Regex("""[^A-Za-z0-9._-]"""), "_")
            .ifBlank { "mod.jar" }
}
