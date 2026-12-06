package com.koss.amethystmodbrowser.integration.download

import android.content.Context
import androidx.documentfile.provider.DocumentFile
import com.koss.amethystmodbrowser.data.library.ModVersionStore
import com.koss.amethystmodbrowser.domain.model.ModVersion
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

data class InstalledModResult(
    val fileName: String,
    val sha256: String,
    val bytes: Long,
    val destination: String
)

class ModDownloadInstaller(private val context: Context) {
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
                setRequestProperty("User-Agent", "AmethystModBrowser/0.5.6 (Android)")
            }
            try {
                val code = connection.responseCode
                check(code in 200..299) { "Ошибка загрузки: HTTP $code" }
                connection.inputStream.use { input -> temp.outputStream().use { output -> input.copyTo(output) } }
            } finally {
                connection.disconnect()
            }

            val digest = MessageDigest.getInstance("SHA-256")
            val hash = temp.inputStream().use { input ->
                val buffer = ByteArray(32 * 1024)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    digest.update(buffer, 0, count)
                }
                digest.digest().joinToString("") { "%02x".format(it) }
            }
            version.sha256?.let { expected ->
                check(expected.equals(hash, ignoreCase = true)) {
                    "SHA-256 загруженного файла не совпал с каталогом модов"
                }
            }

            val versionStore = ModVersionStore(context)
            // The archive is committed before the target build is modified.
            versionStore.saveDownloaded(version, temp)

            val mods = gameDirectory.findFile("mods")?.takeIf { it.isDirectory }
                ?: gameDirectory.createDirectory("mods")
                ?: error("Не удалось создать папку mods")
            val fileName = version.fileName.ifBlank { "mod-${version.platformFileId}.jar" }
                .replace("/", "_").replace("\\", "_")
            check(mods.findFile(fileName) == null) {
                "Файл $fileName уже существует в выбранной сборке. Существующий мод не перезаписан."
            }
            val destination = mods.createFile("application/java-archive", fileName)
                ?: error("Не удалось создать файл в папке mods")
            try {
                context.contentResolver.openOutputStream(destination.uri, "wt")?.use { output ->
                    temp.inputStream().use { it.copyTo(output) }
                } ?: error("Не удалось открыть файл назначения для записи")
                versionStore.markInstalled(hash, gameDirectory.uri.toString())
                InstalledModResult(fileName, hash, temp.length(), destination.uri.toString())
            } catch (error: Exception) {
                destination.delete()
                throw error
            }
        } finally {
            temp.delete()
        }
    } }
}
