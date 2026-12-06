package com.koss.amethystmodbrowser.integration.download

import android.content.Context
import androidx.documentfile.provider.DocumentFile
import com.koss.amethystmodbrowser.data.library.ModVersionStore
import com.koss.amethystmodbrowser.domain.model.ModVersion
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

data class InstalledModResult(
    val fileName: String,
    val sha256: String,
    val bytes: Long,
    val destination: String,
    val reusedLocalCopy: Boolean = false
)

class ModDownloadInstaller(private val context: Context) {
    /**
     * Reuse a previously downloaded/imported version whenever possible.
     * Its original mods/ file is preferred; the private archive is the fallback.
     */
    suspend fun installOrReuse(
        version: ModVersion,
        gameDirectory: DocumentFile,
        knownBuilds: List<DocumentFile>
    ): Result<InstalledModResult> = withContext(Dispatchers.IO) {
        val store = ModVersionStore(context)
        var saved = store.findByPlatformVersion(version.platform, version.projectId, version.platformFileId)

        // If this version was installed manually, discover it in any already scanned mods/ folder
        // using the catalog SHA-256. This avoids downloading a file that is already on the device.
        if (saved == null && !version.sha256.isNullOrBlank()) {
            val expected = version.sha256.lowercase()
            val sourcePair = knownBuilds.distinctBy { it.uri.toString() }.firstNotNullOfOrNull { build ->
                val mods = build.findFile("mods")?.takeIf { it.isDirectory } ?: return@firstNotNullOfOrNull null
                val jars = mods.listFiles().filter {
                    it.isFile && it.name?.endsWith(".jar", ignoreCase = true) == true
                }.sortedByDescending { it.name.equals(version.fileName, ignoreCase = true) }
                val match = jars.firstOrNull { file ->
                    runCatching {
                        context.contentResolver.openInputStream(file.uri)?.use(::sha256) == expected
                    }.getOrDefault(false)
                }
                match?.let { build to it }
            }
            if (sourcePair != null) {
                val (sourceBuild, sourceJar) = sourcePair
                saved = store.importFromBuild(
                    sourceJar,
                    sourceBuild.uri.toString(),
                    sourceBuild.name ?: "Сборка",
                    version
                )
            }
        }

        if (saved == null) {
            downloadAndInstall(version, gameDirectory)
        } else {
            runCatching {
                val sourceBuild = saved.originBuildId?.let { uri ->
                    knownBuilds.firstOrNull { it.uri.toString() == uri }
                }
                val installedName = store.installToBuild(
                    artifact = saved,
                    gameDirectory = gameDirectory,
                    buildId = gameDirectory.uri.toString(),
                    sourceBuildDirectory = sourceBuild
                )
                InstalledModResult(
                    fileName = installedName,
                    sha256 = saved.sha256,
                    bytes = saved.sizeBytes,
                    destination = gameDirectory.uri.toString(),
                    reusedLocalCopy = true
                )
            }
        }
    }

    suspend fun downloadAndInstall(
        version: ModVersion,
        gameDirectory: DocumentFile
    ): Result<InstalledModResult> = withContext(Dispatchers.IO) { runCatching {
        require(version.downloadUrl != null) { "У этой версии нет ссылки на скачивание" }
        require(gameDirectory.isDirectory && gameDirectory.canRead() && gameDirectory.canWrite()) {
            "Нет прав на чтение/запись выбранной игровой папки"
        }

        val temp = File(context.cacheDir, "mod-${System.nanoTime()}.jar")
        try {
            val connection = (URL(version.downloadUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = 20_000
                readTimeout = 60_000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "AmethystModBrowser/0.5.8 (Android)")
            }
            try {
                val code = connection.responseCode
                check(code in 200..299) { "Ошибка загрузки: HTTP $code" }
                connection.inputStream.use { input -> temp.outputStream().use { output -> input.copyTo(output) } }
            } finally {
                connection.disconnect()
            }

            val hash = temp.inputStream().use(::sha256)
            version.sha256?.let { expected ->
                check(expected.equals(hash, ignoreCase = true)) {
                    "SHA-256 загруженного файла не совпал с каталогом модов"
                }
            }

            val mods = gameDirectory.findFile("mods")?.takeIf { it.isDirectory }
                ?: gameDirectory.createDirectory("mods")
                ?: error("Не удалось создать папку mods")
            val fileName = version.fileName.ifBlank { "mod-${version.platformFileId}.jar" }
                .replace("/", "_").replace("\\", "_")
            val existing = mods.findFile(fileName)
            if (existing != null) {
                val existingHash = context.contentResolver.openInputStream(existing.uri)?.use(::sha256)
                check(existingHash == hash) {
                    "Файл $fileName уже существует в выбранной сборке и содержит другую версию. Он не перезаписан."
                }
                val stored = ModVersionStore(context).importFromBuild(
                    existing, gameDirectory.uri.toString(), gameDirectory.name ?: "Сборка", version
                )
                return@runCatching InstalledModResult(
                    fileName, stored.sha256, stored.sizeBytes, existing.uri.toString(), reusedLocalCopy = true
                )
            }

            // The first persistent copy is installed directly into this build's mods/ folder.
            val destination = mods.createFile("application/java-archive", fileName)
                ?: error("Не удалось создать файл в папке mods")
            try {
                context.contentResolver.openOutputStream(destination.uri, "wt")?.use { output ->
                    temp.inputStream().use { it.copyTo(output) }
                } ?: error("Не удалось открыть файл назначения для записи")

                // Index/archive the exact file now present in mods/. Future installs are local copies.
                val stored = ModVersionStore(context).importFromBuild(
                    destination, gameDirectory.uri.toString(), gameDirectory.name ?: "Сборка", version, source = "download"
                )
                InstalledModResult(
                    fileName = fileName,
                    sha256 = stored.sha256,
                    bytes = stored.sizeBytes,
                    destination = destination.uri.toString()
                )
            } catch (error: Exception) {
                destination.delete()
                throw error
            }
        } finally {
            temp.delete()
        }
    } }

    private fun sha256(input: InputStream): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            digest.update(buffer, 0, count)
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
