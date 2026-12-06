package com.koss.amethystmodbrowser.presentation.catalog

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.documentfile.provider.DocumentFile
import com.koss.amethystmodbrowser.data.journal.ProjectJournal
import com.koss.amethystmodbrowser.data.modrinth.ModrinthCatalogRepository
import com.koss.amethystmodbrowser.domain.model.ModLoader
import com.koss.amethystmodbrowser.domain.model.ModProject
import com.koss.amethystmodbrowser.domain.repository.ModSearchQuery
import com.koss.amethystmodbrowser.integration.access.DiscoveredGameDirectory
import com.koss.amethystmodbrowser.integration.access.SafGameDirectoryScanner
import com.koss.amethystmodbrowser.integration.download.ModDownloadInstaller
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val ACCESS_PREFS = "launcher_access_diagnostics"
private const val TREE_URI_KEY = "last_tree_uri"

@Composable
fun ModrinthBrowserScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val catalog = remember { ModrinthCatalogRepository() }
    val installer = remember(context) { ModDownloadInstaller(context) }
    val prefs = remember(context) { context.getSharedPreferences(ACCESS_PREFS, Context.MODE_PRIVATE) }

    var treeUri by remember { mutableStateOf(prefs.getString(TREE_URI_KEY, null)?.let(Uri::parse)) }
    var gameDirectories by remember { mutableStateOf<List<DiscoveredGameDirectory>>(emptyList()) }
    var selectedDirectoryId by remember { mutableStateOf<String?>(null) }
    var searchText by remember { mutableStateOf("") }
    var gameVersion by remember { mutableStateOf("") }
    var loader by remember { mutableStateOf("Любой") }
    var projects by remember { mutableStateOf<List<ModProject>>(emptyList()) }
    var status by remember { mutableStateOf("Выбери общую папку Amethyst, затем найди сборки.") }
    var busy by remember { mutableStateOf(false) }

    val folderPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val uri = if (result.resultCode == Activity.RESULT_OK) result.data?.data else null
        if (uri == null) {
            status = "Выбор папки отменён."
        } else {
            val flags = result.data?.flags ?: 0
            val accessFlags = flags and (
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )
            val persisted = runCatching {
                if (accessFlags != 0) {
                    context.contentResolver.takePersistableUriPermission(uri, accessFlags)
                    true
                } else false
            }.getOrDefault(false)
            treeUri = uri
            prefs.edit().putString(TREE_URI_KEY, uri.toString()).apply()
            status = if (persisted) "Доступ к общей папке сохранён." else
                "Папка выбрана, но постоянное разрешение не подтверждено."
            scanDirectories(context, uri, scope, { busy = it }, { found, message ->
                gameDirectories = found
                selectedDirectoryId = found.firstOrNull()?.id
                status = message
            })
        }
    }

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("Modrinth", style = MaterialTheme.typography.headlineSmall)
        Text(
            "Пока подключён только каталог Modrinth. Установка выполняется в выбранную игровую папку через выданный SAF-доступ.",
            style = MaterialTheme.typography.bodyMedium
        )

        Card {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("1. Общая папка Amethyst", style = MaterialTheme.typography.titleMedium)
                Button(onClick = {
                    val intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
                        addFlags(
                            Intent.FLAG_GRANT_READ_URI_PERMISSION or
                                Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                                Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or
                                Intent.FLAG_GRANT_PREFIX_URI_PERMISSION
                        )
                    }
                    folderPicker.launch(intent)
                }) { Text(if (treeUri == null) "Выбрать папку Amethyst" else "Изменить доступную папку") }
                Text(
                    treeUri?.toString() ?: "Папка ещё не выбрана",
                    style = MaterialTheme.typography.bodySmall
                )
                OutlinedButton(
                    enabled = treeUri != null && !busy,
                    onClick = {
                        val uri = treeUri ?: return@OutlinedButton
                        scanDirectories(context, uri, scope, { busy = it }, { found, message ->
                            gameDirectories = found
                            if (selectedDirectoryId !in found.map { it.id }) {
                                selectedDirectoryId = found.firstOrNull()?.id
                            }
                            status = message
                        })
                    }
                ) { Text("Повторно найти сборки") }

                if (gameDirectories.isEmpty()) {
                    Text("Сборки пока не обнаружены. Поиск проверяет вложенные игровые папки, а не только .minecraft.")
                } else {
                    Text("Найдено игровых папок: ${gameDirectories.size}")
                    gameDirectories.forEach { item ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(
                                selected = selectedDirectoryId == item.id,
                                onClick = { selectedDirectoryId = item.id }
                            )
                            Column(Modifier.weight(1f)) {
                                Text(item.name, style = MaterialTheme.typography.bodyLarge)
                                Text(item.evidence, style = MaterialTheme.typography.bodySmall)
                                Text(
                                    if (item.modsDirectory == null) "Папки mods пока нет — будет создана при установке"
                                    else "Папка mods найдена",
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                        }
                    }
                }
            }
        }

        Card {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("2. Поиск модов", style = MaterialTheme.typography.titleMedium)
                OutlinedTextField(
                    value = searchText,
                    onValueChange = { searchText = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Название мода") },
                    singleLine = true
                )
                OutlinedTextField(
                    value = gameVersion,
                    onValueChange = { gameVersion = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Версия Minecraft (например, 1.21.1)") },
                    singleLine = true
                )
                OutlinedTextField(
                    value = loader,
                    onValueChange = { loader = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Загрузчик: Любой / fabric / forge / neoforge / quilt") },
                    singleLine = true
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(enabled = !busy, onClick = {
                        busy = true
                        scope.launch {
                            val selectedLoader = loader.trim().lowercase().takeIf {
                                it in setOf("fabric", "forge", "neoforge", "quilt")
                            }
                            val result = catalog.search(
                                ModSearchQuery(
                                    text = searchText,
                                    gameVersion = gameVersion.trim().ifBlank { null },
                                    loader = selectedLoader,
                                    limit = 30
                                )
                            )
                            projects = result.getOrElse {
                                status = "Ошибка Modrinth: ${it.message}"
                                emptyList()
                            }
                            if (projects.isNotEmpty()) {
                                status = "Найдено модов: ${projects.size}"
                                ProjectJournal.append(
                                    context,
                                    "Поиск Modrinth",
                                    "Запрос='${searchText.ifBlank { "популярные моды" }}'; результатов=${projects.size}; проекты=" +
                                        projects.joinToString { "${it.title} (${it.platformProjectId})" }
                                )
                            } else if (result.isSuccess) {
                                status = "Ничего не найдено."
                                ProjectJournal.append(context, "Поиск Modrinth", "Запрос='$searchText'; результатов=0")
                            }
                            busy = false
                        }
                    }) { Text("Найти") }
                    OutlinedButton(enabled = !busy, onClick = {
                        searchText = ""
                        busy = true
                        scope.launch {
                            val result = catalog.getPopular(
                                com.koss.amethystmodbrowser.domain.model.ModPlatform.MODRINTH,
                                gameVersion.trim().ifBlank { null },
                                loader.trim().lowercase().takeIf { it in setOf("fabric", "forge", "neoforge", "quilt") },
                                limit = 30
                            )
                            projects = result.getOrElse {
                                status = "Ошибка Modrinth: ${it.message}"
                                emptyList()
                            }
                            status = if (result.isSuccess) "Популярные моды: ${projects.size}" else status
                            busy = false
                        }
                    }) { Text("Популярные") }
                }
            }
        }

        if (busy) Row(verticalAlignment = Alignment.CenterVertically) {
            CircularProgressIndicator()
            Text("Выполняется операция…", Modifier.padding(start = 12.dp))
        }
        Text(status, style = MaterialTheme.typography.bodyMedium)

        projects.forEach { project ->
            Card {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(project.title, style = MaterialTheme.typography.titleMedium)
                    Text(project.description, style = MaterialTheme.typography.bodySmall)
                    Text("Загрузки: ${project.downloads}", style = MaterialTheme.typography.labelMedium)
                    HorizontalDivider()
                    Button(
                        enabled = !busy && selectedDirectoryId != null,
                        onClick = {
                            val target = gameDirectories.firstOrNull { it.id == selectedDirectoryId }?.directory
                            if (target == null) {
                                status = "Сначала выбери игровую папку."
                                return@Button
                            }
                            busy = true
                            scope.launch {
                                status = "Получаю версии ${project.title}…"
                                val versionsResult = catalog.getVersions(project)
                                val versions = versionsResult.getOrElse {
                                    status = "Не удалось получить версии: ${it.message}"
                                    busy = false
                                    return@launch
                                }
                                val requestedLoader = when (loader.trim().lowercase()) {
                                    "fabric" -> ModLoader.FABRIC
                                    "forge" -> ModLoader.FORGE
                                    "neoforge" -> ModLoader.NEOFORGE
                                    "quilt" -> ModLoader.QUILT
                                    else -> null
                                }
                                val requestedGame = gameVersion.trim()
                                val compatible = versions.filter { version ->
                                    (requestedGame.isBlank() || requestedGame in version.gameVersions) &&
                                        (requestedLoader == null || requestedLoader in version.loaders)
                                }
                                val chosen = compatible.firstOrNull()
                                if (chosen == null) {
                                    status = "Подходящая версия не найдена. Проверь версию Minecraft и загрузчик."
                                    busy = false
                                    return@launch
                                }
                                status = "Скачиваю ${chosen.fileName}…"
                                val installed = installer.downloadAndInstall(chosen, target)
                                installed.onSuccess { result ->
                                    status = "Установлено: ${result.fileName} (${result.bytes} байт)"
                                    ProjectJournal.append(
                                        context,
                                        "Установка мода",
                                        "Проект='${project.title}' id=${project.platformProjectId}; версия='${chosen.versionName}'; файл='${result.fileName}'; SHA-256=${result.sha256}; папка='${target.uri}'"
                                    )
                                }.onFailure {
                                    status = "Ошибка установки: ${it.message}"
                                    ProjectJournal.append(context, "Ошибка установки", "${project.title}: ${it.message}")
                                }
                                busy = false
                            }
                        }
                    ) { Text("Установить последнюю подходящую") }
                }
            }
        }

        OutlinedButton(onClick = { ProjectJournal.share(context) }) {
            Text("Экспортировать журнал текстом")
        }
    }
}

private fun scanDirectories(
    context: Context,
    uri: Uri,
    scope: kotlinx.coroutines.CoroutineScope,
    setBusy: (Boolean) -> Unit,
    onComplete: (List<DiscoveredGameDirectory>, String) -> Unit
) {
    setBusy(true)
    scope.launch {
        val result = withContext(Dispatchers.IO) {
            runCatching { SafGameDirectoryScanner.scan(context, uri) }
        }
        val found = result.getOrElse { emptyList() }
        val message = result.fold(
            onSuccess = { "Сканирование завершено. Найдено игровых папок: ${it.size}." },
            onFailure = { "Ошибка сканирования: ${it.message}" }
        )
        if (found.isNotEmpty()) {
            ProjectJournal.append(
                context,
                "Сканирование игровых папок",
                "Найдено=${found.size}; ${found.joinToString { it.name + " (" + it.directory.uri + ")" }}"
            )
        }
        onComplete(found, message)
        setBusy(false)
    }
}
