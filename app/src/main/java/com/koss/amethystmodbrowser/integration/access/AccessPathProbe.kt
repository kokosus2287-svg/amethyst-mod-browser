package com.koss.amethystmodbrowser.integration.access

import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream

data class FileAccessSnapshot(
    val path: String,
    val exists: Boolean,
    val isDirectory: Boolean,
    val canRead: Boolean,
    val canWrite: Boolean,
    val listingSucceeded: Boolean,
    val childCount: Int?,
    val childNames: List<String>,
    val error: String? = null
)

data class WriteProbeResult(
    val success: Boolean,
    val details: String
)

enum class PathAccessStatus {
    NOT_FOUND,
    NOT_DIRECTORY,
    NOT_READABLE,
    READABLE,
    READ_WRITE
}

/**
 * Probes a path with the identity of the current process. The same code is also
 * called by the Shizuku UserService, so the two results are directly comparable.
 */
object AccessPathProbe {
    private val payload = "Amethyst Mod Browser access probe".toByteArray(Charsets.UTF_8)

    fun inspect(path: String): FileAccessSnapshot {
        return try {
            val target = File(path.trim())
            val exists = target.exists()
            val isDirectory = target.isDirectory
            val canRead = target.canRead()
            val canWrite = target.canWrite()
            val children = if (exists && isDirectory && canRead) target.list() else null

            FileAccessSnapshot(
                path = target.absolutePath,
                exists = exists,
                isDirectory = isDirectory,
                canRead = canRead,
                canWrite = canWrite,
                listingSucceeded = children != null,
                childCount = children?.size,
                childNames = children?.take(12).orEmpty()
            )
        } catch (error: SecurityException) {
            FileAccessSnapshot(
                path = path,
                exists = false,
                isDirectory = false,
                canRead = false,
                canWrite = false,
                listingSucceeded = false,
                childCount = null,
                childNames = emptyList(),
                error = error.message ?: "SecurityException"
            )
        } catch (error: Exception) {
            FileAccessSnapshot(
                path = path,
                exists = false,
                isDirectory = false,
                canRead = false,
                canWrite = false,
                listingSucceeded = false,
                childCount = null,
                childNames = emptyList(),
                error = error.message ?: error.javaClass.simpleName
            )
        }
    }

    fun testWrite(path: String): WriteProbeResult {
        val directory = File(path.trim())
        if (!directory.exists() || !directory.isDirectory) {
            return WriteProbeResult(false, "Путь не существует или не является папкой")
        }

        var probeFile: File? = null
        var result = try {
            probeFile = File.createTempFile(".amb-access-probe-", ".tmp", directory)
            FileOutputStream(probeFile).use { output ->
                output.write(payload)
                output.flush()
                output.fd.sync()
            }

            val matches = FileInputStream(probeFile).use { input ->
                input.readBytes().contentEquals(payload)
            }
            if (matches) {
                WriteProbeResult(true, "Временный файл создан, записан и прочитан")
            } else {
                WriteProbeResult(false, "Файл создался, но контрольное чтение не совпало")
            }
        } catch (error: Exception) {
            WriteProbeResult(false, error.message ?: error.javaClass.simpleName)
        }

        val cleanupSucceeded = probeFile?.let { file ->
            !file.exists() || file.delete()
        } ?: true
        if (!cleanupSucceeded) {
            result = WriteProbeResult(
                false,
                "${result.details}; не удалось удалить временный файл: ${probeFile?.name}"
            )
        }
        return result
    }

    fun classify(
        exists: Boolean,
        isDirectory: Boolean,
        canRead: Boolean,
        listingSucceeded: Boolean,
        writeTestPassed: Boolean?
    ): PathAccessStatus {
        if (!exists) return PathAccessStatus.NOT_FOUND
        if (!isDirectory) return PathAccessStatus.NOT_DIRECTORY
        if (!canRead || !listingSucceeded) return PathAccessStatus.NOT_READABLE
        return when (writeTestPassed) {
            true -> PathAccessStatus.READ_WRITE
            false, null -> PathAccessStatus.READABLE
        }
    }

    fun format(snapshot: FileAccessSnapshot, writeTestPassed: Boolean? = null): String {
        val status = classify(
            exists = snapshot.exists,
            isDirectory = snapshot.isDirectory,
            canRead = snapshot.canRead,
            listingSucceeded = snapshot.listingSucceeded,
            writeTestPassed = writeTestPassed
        )
        return buildString {
            appendLine("Путь: ${snapshot.path}")
            appendLine("Результат: $status")
            appendLine("Существует: ${snapshot.exists}; папка: ${snapshot.isDirectory}")
            appendLine("canRead: ${snapshot.canRead}; canWrite: ${snapshot.canWrite}")
            appendLine("Список содержимого получен: ${snapshot.listingSucceeded}")
            snapshot.childCount?.let { appendLine("Элементов в папке: $it") }
            if (snapshot.childNames.isNotEmpty()) {
                appendLine("Примеры: ${snapshot.childNames.joinToString()}")
            }
            snapshot.error?.let { appendLine("Ошибка: $it") }
        }.trim()
    }
}
