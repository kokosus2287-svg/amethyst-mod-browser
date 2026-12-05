package com.koss.amethystmodbrowser

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Parcelable
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.mutableStateOf
import androidx.lifecycle.lifecycleScope
import com.koss.amethystmodbrowser.presentation.AppRoot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

class MainActivity : ComponentActivity() {
    private val shareStatus = mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        handleIncomingShare(intent)
        setContent {
            MaterialTheme {
                Surface {
                    AppRoot(
                        activity = this,
                        incomingShareMessage = shareStatus.value
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingShare(intent)
    }

    private fun handleIncomingShare(intent: Intent?) {
        if (intent == null) return
        val uris = extractSharedUris(intent)
        if (uris.isEmpty()) return

        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                val copied = mutableListOf<String>()
                val failures = mutableListOf<String>()
                uris.take(MAX_SHARED_FILES).forEachIndexed { index, uri ->
                    runCatching { copySharedFile(uri, index) }
                        .onSuccess { copied += it }
                        .onFailure { failures += (it.message ?: it.javaClass.simpleName) }
                }
                buildString {
                    if (copied.isNotEmpty()) {
                        appendLine("Получено файлов: ${copied.size}")
                        copied.forEach { appendLine("• $it") }
                        appendLine("Сохранено во внутренний inbox приложения, не в папку mods.")
                    }
                    if (failures.isNotEmpty()) {
                        appendLine("Ошибки: ${failures.joinToString()}")
                    }
                    if (uris.size > MAX_SHARED_FILES) {
                        append("Обработана только первая часть из ${uris.size} файлов.")
                    }
                }.trim()
            }
            shareStatus.value = result.ifBlank { "Не удалось импортировать переданные файлы" }
        }
    }

    @Suppress("DEPRECATION")
    private fun extractSharedUris(intent: Intent): List<Uri> {
        return when (intent.action) {
            Intent.ACTION_SEND -> {
                val uri = intent.getParcelableExtra(Intent.EXTRA_STREAM) as? Uri
                listOfNotNull(uri)
            }
            Intent.ACTION_SEND_MULTIPLE -> {
                val extras = intent.getParcelableArrayListExtra<Parcelable>(Intent.EXTRA_STREAM)
                extras.orEmpty().filterIsInstance<Uri>()
            }
            else -> emptyList()
        }
    }

    private fun copySharedFile(uri: Uri, index: Int): String {
        val displayName = contentResolver.query(
            uri,
            arrayOf(OpenableColumns.DISPLAY_NAME),
            null,
            null,
            null
        )?.use { cursor ->
            if (cursor.moveToFirst()) {
                val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (nameIndex >= 0) cursor.getString(nameIndex) else null
            } else {
                null
            }
        } ?: "shared-file-$index.jar"

        val safeName = File(displayName.replace('\\', '/')).name
            .replace(Regex("[^A-Za-z0-9._-]"), "_")
            .ifBlank { "shared-file-$index.jar" }
        val inbox = File(filesDir, "integration-inbox").apply { mkdirs() }
        val destination = File(inbox, "${System.currentTimeMillis()}-$index-$safeName")

        val input = contentResolver.openInputStream(uri)
            ?: throw IOException("Не удалось открыть переданный URI")
        input.use { source ->
            FileOutputStream(destination).use { output ->
                val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                var totalBytes = 0L
                while (true) {
                    val count = source.read(buffer)
                    if (count < 0) break
                    totalBytes += count
                    if (totalBytes > MAX_SHARED_FILE_BYTES) {
                        throw IOException("Файл превышает лимит тестового импорта 1 ГБ")
                    }
                    output.write(buffer, 0, count)
                }
                output.flush()
            }
        }
        return "${destination.name} (${destination.length()} bytes)"
    }

    companion object {
        private const val MAX_SHARED_FILES = 10
        private const val MAX_SHARED_FILE_BYTES = 1024L * 1024L * 1024L
    }
}
