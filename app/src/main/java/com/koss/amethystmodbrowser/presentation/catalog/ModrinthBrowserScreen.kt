package com.koss.amethystmodbrowser.presentation.catalog

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.documentfile.provider.DocumentFile
import coil.compose.AsyncImage
import com.koss.amethystmodbrowser.data.journal.ProjectJournal
import com.koss.amethystmodbrowser.data.modrinth.ModrinthCatalogRepository
import com.koss.amethystmodbrowser.domain.model.ModLoader
import com.koss.amethystmodbrowser.domain.model.ModPlatform
import com.koss.amethystmodbrowser.domain.model.ModProject
import com.koss.amethystmodbrowser.domain.model.ModVersion
import com.koss.amethystmodbrowser.domain.repository.ModSearchQuery
import com.koss.amethystmodbrowser.integration.access.DiscoveredGameDirectory
import com.koss.amethystmodbrowser.integration.access.SafGameDirectoryScanner
import com.koss.amethystmodbrowser.integration.download.ModDownloadInstaller
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val ACCESS_PREFS = "launcher_access_diagnostics"
private const val TREE_URI_KEY = "last_tree_uri"
private val loaderOptions = listOf("Любой", "Fabric", "Forge", "NeoForge", "Quilt")

@Composable
fun ModrinthBrowserScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val catalog = remember { ModrinthCatalogRepository() }
    val installer = remember(context) { ModDownloadInstaller(context) }
    val prefs = remember(context) { context.getSharedPreferences(ACCESS_PREFS, Context.MODE_PRIVATE) }

    var treeUri by remember { mutableStateOf(prefs.getString(TREE_URI_KEY, null)?.let(Uri::parse)) }
    var gameDirectories by remember { mutableStateOf<List<DiscoveredGameDirectory>>(emptyList()) }
    var selectedDirectoryIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var searchText by remember { mutableStateOf("") }
    var gameVersion by remember { mutableStateOf("") }
    var loader by remember { mutableStateOf("Любой") }
    var gameVersionOptions by remember { mutableStateOf(listOf("Любая")) }
    var gameVersionMenu by remember { mutableStateOf(false) }
    var projects by remember { mutableStateOf<List<ModProject>>(emptyList()) }
    var selectedProject by remember { mutableStateOf<ModProject?>(null) }
    var projectBody by remember { mutableStateOf("") }
    var versions by remember { mutableStateOf<List<ModVersion>>(emptyList()) }
    var selectedVersion by remember { mutableStateOf<ModVersion?>(null) }
    var favorites by remember { mutableStateOf(prefs.getStringSet("favorite_projects", emptySet())?.toSet().orEmpty()) }
    var showFilters by remember { mutableStateOf(false) }
    var showInstallPicker by remember { mutableStateOf(false) }
    var pendingInstallVersion by remember { mutableStateOf<ModVersion?>(null) }
    var installSelection by remember { mutableStateOf<Set<String>>(emptySet()) }
    var showFolderSettings by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("Выбери папку Amethyst или начни поиск модов.") }
    var busy by remember { mutableStateOf(false) }
    var detailTab by remember { mutableStateOf("Описание") }

    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val uri = if (result.resultCode == Activity.RESULT_OK) result.data?.data else null
        if (uri == null) status = "Выбор папки отменён." else {
            val flags = result.data?.flags ?: 0
            val accessFlags = flags and (Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            val persisted = runCatching {
                if (accessFlags != 0) context.contentResolver.takePersistableUriPermission(uri, accessFlags)
                accessFlags != 0
            }.getOrDefault(false)
            treeUri = uri
            prefs.edit().putString(TREE_URI_KEY, uri.toString()).apply()
            status = if (persisted) "Доступ к общей папке сохранён." else "Папка выбрана, постоянный доступ не подтверждён."
            scanDirectories(context, uri, scope, { busy = it }) { found, message ->
                gameDirectories = found
                selectedDirectoryIds = emptySet()
                status = message
            }
        }
    }

    fun runSearch(popular: Boolean = false) {
        busy = true
        scope.launch {
            val result = catalog.search(
                ModSearchQuery(
                    text = if (popular) "" else searchText,
                    gameVersion = gameVersion.trim().ifBlank { null },
                    loader = loaderToApi(loader),
                    limit = 30
                )
            )
            projects = result.getOrElse {
                status = "Ошибка Modrinth: ${it.message}"
                emptyList()
            }
            status = if (result.isSuccess) "Найдено модов: ${projects.size}" else status
            ProjectJournal.append(context, "Поиск Modrinth", "Запрос='${searchText.ifBlank { "популярные моды" }}'; результатов=${projects.size}")
            busy = false
        }
    }

    fun openProject(project: ModProject) {
        selectedProject = project
        detailTab = "Описание"
        projectBody = project.description
        versions = emptyList()
        selectedVersion = null
        busy = true
        scope.launch {
            val descriptionResult = catalog.getProjectDescription(project)
            projectBody = descriptionResult.getOrElse { project.description }
            val versionResult = catalog.getVersions(project)
            versions = versionResult.getOrElse { emptyList() }
                .sortedByDescending { compatibility(it, gameVersion, loader, gameDirectories, selectedDirectoryIds) == true }
            status = if (versionResult.isSuccess) "Версий найдено: ${versions.size}" else "Ошибка загрузки версий: ${versionResult.exceptionOrNull()?.message}"
            busy = false
        }
    }

    LaunchedEffect(Unit) { catalog.getGameVersions().onSuccess { gameVersionOptions = listOf("Любая") + it } }

    val selectedDirectories = gameDirectories.filter { it.id in selectedDirectoryIds }
    val derivedVersions = selectedDirectories.mapNotNull { it.minecraftVersion }.distinct()
    val derivedLoaders = selectedDirectories.mapNotNull { it.loader }.distinct()
    val versionFieldValue = if (selectedDirectoryIds.isEmpty()) gameVersion else derivedVersions.singleOrNull() ?: if (derivedVersions.isEmpty()) "Не определена" else "Несколько версий"
    val loaderFieldValue = if (selectedDirectoryIds.isEmpty()) loader else derivedLoaders.singleOrNull()?.name?.lowercase()?.replaceFirstChar { it.uppercase() } ?: if (derivedLoaders.isEmpty()) "Не определён" else "Несколько загрузчиков"

    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (selectedProject == null) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                Text("Поиск модов", style = MaterialTheme.typography.headlineSmall)
                TextButton(onClick = { showFolderSettings = !showFolderSettings }) { Text("Сборки") }
            }
            if (showFolderSettings) {
                Card {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Папка Amethyst и сборки", style = MaterialTheme.typography.titleMedium)
                        Button(onClick = {
                            val intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or Intent.FLAG_GRANT_PREFIX_URI_PERMISSION)
                            }
                            folderPicker.launch(intent)
                        }) { Text(if (treeUri == null) "Выбрать папку Amethyst" else "Изменить папку") }
                        OutlinedButton(enabled = treeUri != null && !busy, onClick = {
                            treeUri?.let { uri -> scanDirectories(context, uri, scope, { busy = it }) { found, message ->
                                gameDirectories = found
                                selectedDirectoryIds = selectedDirectoryIds.intersect(found.map { it.id }.toSet())
                                status = message
                            } }
                        }) { Text("Найти сборки") }
                        if (gameDirectories.isEmpty()) Text("Сборки не найдены.")
                        gameDirectories.forEach { directory ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(
                                    checked = directory.id in selectedDirectoryIds,
                                    onCheckedChange = { checked ->
                                        selectedDirectoryIds = if (checked) selectedDirectoryIds + directory.id else selectedDirectoryIds - directory.id
                                        if (selectedDirectoryIds.isNotEmpty()) {
                                            gameVersion = ""
                                            loader = "Любой"
                                        }
                                    }
                                )
                                Column(Modifier.weight(1f)) {
                                    Text(directory.name)
                                    Text(directory.evidence, style = MaterialTheme.typography.bodySmall)
                                    Text(if (directory.modsDirectory == null) "mods будет создана при установке" else "mods найдена", style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                    }
                }
            }

            OutlinedTextField(
                value = searchText, onValueChange = { searchText = it },
                modifier = Modifier.fillMaxWidth(), singleLine = true,
                label = { Text("Название мода") }
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                Box(Modifier.weight(1f)) {
                    OutlinedButton(
                        enabled = selectedDirectoryIds.isEmpty(),
                        onClick = { gameVersionMenu = true },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Minecraft: $versionFieldValue") }
                    DropdownMenu(expanded = gameVersionMenu, onDismissRequest = { gameVersionMenu = false }) {
                        gameVersionOptions.take(60).forEach { option ->
                            DropdownMenuItem(text = { Text(option) }, onClick = {
                                gameVersion = if (option == "Любая") "" else option
                                gameVersionMenu = false
                            })
                        }
                    }
                }
                var loaderExpanded by remember { mutableStateOf(false) }
                Box {
                    OutlinedButton(enabled = selectedDirectoryIds.isEmpty(), onClick = { loaderExpanded = true }) { Text(loaderFieldValue) }
                    DropdownMenu(expanded = loaderExpanded, onDismissRequest = { loaderExpanded = false }) {
                        loaderOptions.forEach { option ->
                            DropdownMenuItem(text = { Text(option) }, onClick = { loader = option; loaderExpanded = false })
                        }
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(enabled = !busy, onClick = { runSearch() }) { Text("Найти") }
                OutlinedButton(enabled = !busy, onClick = { runSearch(popular = true) }) { Text("Популярные") }
                OutlinedButton(onClick = { showFilters = true }) { Text("Фильтры") }
            }
            Text("Совместимость со сборками: ${if (selectedDirectoryIds.isEmpty()) "не выбраны" else selectedDirectoryIds.size}", style = MaterialTheme.typography.bodySmall)
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            Text(status, style = MaterialTheme.typography.bodySmall)
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(projects, key = { it.platformProjectId }) { project ->
                    Card(onClick = { openProject(project) }) {
                        Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            if (project.iconUrl != null) AsyncImage(model = project.iconUrl, contentDescription = null, modifier = Modifier.size(52.dp))
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(project.title, style = MaterialTheme.typography.titleMedium)
                                Text(project.description, style = MaterialTheme.typography.bodySmall, maxLines = 2)
                                Text("Загрузки: ${project.downloads}", style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
            }
        } else {
            val project = selectedProject!!
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { selectedProject = null; selectedVersion = null }) { Text("← Назад к поиску") }
                Spacer(Modifier.weight(1f))
                TextButton(onClick = {
                    val id = project.platformProjectId
                    favorites = (if (id in favorites) favorites - id else favorites + id).also { prefs.edit().putStringSet("favorite_projects", it).apply() }
                }) { Text(if (project.platformProjectId in favorites) "★ В избранном" else "☆ Избранное") }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (project.iconUrl != null) AsyncImage(model = project.iconUrl, contentDescription = null, modifier = Modifier.size(76.dp))
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(project.title, style = MaterialTheme.typography.headlineSmall)
                    Text(project.description, style = MaterialTheme.typography.bodySmall)
                }
            }
            Button(
                enabled = !busy && gameDirectories.isNotEmpty() && versions.any { compatibility(it, gameVersion, loader, gameDirectories, if (selectedDirectoryIds.isEmpty()) emptySet() else selectedDirectoryIds) == true },
                onClick = {
                    val latest = versions.firstOrNull { compatibility(it, gameVersion, loader, gameDirectories, if (selectedDirectoryIds.isEmpty()) emptySet() else selectedDirectoryIds) == true }
                    if (latest != null) {
                        if (selectedDirectoryIds.isEmpty()) {
                            pendingInstallVersion = latest
                            installSelection = emptySet()
                            showInstallPicker = true
                        } else installVersion(context, scope, installer, latest, gameDirectories, selectedDirectoryIds, { busy = it }, { status = it })
                    }
                },
                modifier = Modifier.fillMaxWidth()
            ) { Text("Скачать последнюю подходящую") }
            TabRow(selectedTabIndex = if (detailTab == "Описание") 0 else 1) {
                listOf("Описание", "Версии").forEachIndexed { index, tab ->
                    Tab(selected = detailTab == tab, onClick = { detailTab = tab }, text = { Text(tab) })
                }
            }
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (detailTab == "Описание") {
                MarkdownDescription(projectBody.ifBlank { "Описание отсутствует." })
            } else {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(versions, key = { it.platformFileId }) { version ->
                        val compatible = compatibility(version, gameVersion, loader, gameDirectories, selectedDirectoryIds)
                        Card {
                            Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) {
                                        Text(version.versionName, style = MaterialTheme.typography.titleMedium)
                                        Text("${version.gameVersions.joinToString()} • ${version.loaders.joinToString { it.name.lowercase() }}", style = MaterialTheme.typography.bodySmall)
                                        Text(if (compatible == true) "Совместима" else "Несовместима или совместимость не подтверждена", style = MaterialTheme.typography.labelSmall)
                                    }
                                    Button(enabled = compatible == true && gameDirectories.isNotEmpty() && !busy, onClick = {
                                        if (selectedDirectoryIds.isEmpty()) {
                                            pendingInstallVersion = version
                                            installSelection = emptySet()
                                            showInstallPicker = true
                                        } else installVersion(context, scope, installer, version, gameDirectories, selectedDirectoryIds, { busy = it }, { status = it })
                                    }) { Text("Скачать") }
                                }
                                TextButton(onClick = { selectedVersion = version }) { Text("Подробнее о версии") }
                            }
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(2.dp))
        OutlinedButton(onClick = { ProjectJournal.share(context) }, modifier = Modifier.fillMaxWidth()) {
            Text("Экспортировать журнал текстом")
        }
    }

    if (showFilters) {
        AlertDialog(
            onDismissRequest = { showFilters = false },
            title = { Text("Фильтры") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Совместимость со сборками", style = MaterialTheme.typography.titleSmall)
                    gameDirectories.forEach { directory ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = directory.id in selectedDirectoryIds, onCheckedChange = { checked ->
                                selectedDirectoryIds = if (checked) selectedDirectoryIds + directory.id else selectedDirectoryIds - directory.id
                                if (selectedDirectoryIds.isNotEmpty()) { gameVersion = ""; loader = "Любой" }
                            })
                            Text(directory.name)
                        }
                    }
                    Text("Версия Minecraft и загрузчик доступны вручную, если сборки не выбраны.", style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = { TextButton(onClick = { showFilters = false }) { Text("Готово") } }
        )
    }


    if (showInstallPicker) {
        val candidate = pendingInstallVersion
        AlertDialog(
            onDismissRequest = { showInstallPicker = false; pendingInstallVersion = null },
            title = { Text("Выбери сборки для установки") },
            text = {
                Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                    Text("Выбранная версия будет проверена для каждой сборки. Установка доступна, только если она совместима со всеми отмеченными.")
                    gameDirectories.forEach { directory ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(
                                checked = directory.id in installSelection,
                                onCheckedChange = { checked ->
                                    installSelection = if (checked) installSelection + directory.id else installSelection - directory.id
                                }
                            )
                            Column {
                                Text(directory.name)
                                Text("${directory.minecraftVersion ?: "Версия неизвестна"} • ${directory.loader?.name ?: "Загрузчик неизвестен"}", style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                    if (candidate != null && installSelection.isNotEmpty()) {
                        Text(
                            if (compatibility(candidate, "", "Любой", gameDirectories, installSelection) == true) "Совместимость подтверждена для всех выбранных сборок."
                            else "Эта версия подходит не всем выбранным сборкам или данные сборки неизвестны.",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = candidate != null && installSelection.isNotEmpty() &&
                        compatibility(candidate, "", "Любой", gameDirectories, installSelection) == true && !busy,
                    onClick = {
                        val chosen = candidate ?: return@TextButton
                        val targets = installSelection
                        selectedDirectoryIds = targets
                        showInstallPicker = false
                        pendingInstallVersion = null
                        installVersion(context, scope, installer, chosen, gameDirectories, targets, { busy = it }, { status = it })
                    }
                ) { Text("Установить") }
            },
            dismissButton = { TextButton(onClick = { showInstallPicker = false; pendingInstallVersion = null }) { Text("Отмена") } }
        )
    }

    selectedVersion?.let { version ->
        AlertDialog(
            onDismissRequest = { selectedVersion = null },
            title = { Text(version.versionName) },
            text = {
                Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Версия мода: ${version.versionNumber}")
                    Text("Minecraft: ${version.gameVersions.joinToString().ifBlank { "не указана" }}")
                    Text("Загрузчики: ${version.loaders.joinToString { it.name }.ifBlank { "не указаны" }}")
                    Text("Тип: ${version.releaseType} • ${version.datePublished}")
                    HorizontalDivider()
                    Text("Изменения этой версии", style = MaterialTheme.typography.titleSmall)
                    Text(version.changelog.ifBlank { "Разработчик не добавил changelog." })
                }
            },
            confirmButton = {
                TextButton(
                    enabled = compatibility(version, gameVersion, loader, gameDirectories, selectedDirectoryIds) == true && gameDirectories.isNotEmpty() && !busy,
                    onClick = {
                        val chosen = version
                        selectedVersion = null
                        if (selectedDirectoryIds.isEmpty()) {
                            pendingInstallVersion = chosen
                            installSelection = emptySet()
                            showInstallPicker = true
                        } else installVersion(context, scope, installer, chosen, gameDirectories, selectedDirectoryIds, { busy = it }, { status = it })
                    }
                ) { Text("Скачать эту версию") }
            },
            dismissButton = { TextButton(onClick = { selectedVersion = null }) { Text("Закрыть") } }
        )
    }
}

private fun loaderToApi(value: String): String? = when (value.lowercase()) {
    "fabric" -> "fabric"
    "forge" -> "forge"
    "neoforge" -> "neoforge"
    "quilt" -> "quilt"
    else -> null
}

private fun compatibility(
    version: ModVersion,
    gameVersion: String,
    loader: String,
    directories: List<DiscoveredGameDirectory>,
    selectedIds: Set<String>
): Boolean? {
    if (version.gameVersions.isEmpty() || version.loaders.isEmpty()) return null
    if (selectedIds.isNotEmpty()) {
        val selected = directories.filter { it.id in selectedIds }
        if (selected.size != selectedIds.size || selected.isEmpty()) return null
        return selected.all { profile ->
            val mc = profile.minecraftVersion ?: return@all false
            val profileLoader = profile.loader ?: return@all false
            mc in version.gameVersions && profileLoader in version.loaders
        }
    }
    val gameOk = gameVersion.isBlank() || gameVersion in version.gameVersions
    val selectedLoader = loaderToApi(loader)?.uppercase()
    val loaderOk = selectedLoader == null || version.loaders.any { it.name == selectedLoader }
    return gameOk && loaderOk
}

private fun installVersion(
    context: Context,
    scope: kotlinx.coroutines.CoroutineScope,
    installer: ModDownloadInstaller,
    version: ModVersion,
    directories: List<DiscoveredGameDirectory>,
    selectedIds: Set<String>,
    setBusy: (Boolean) -> Unit,
    setStatus: (String) -> Unit
) {
    val targets = directories.filter { it.id in selectedIds }
    if (targets.isEmpty()) { setStatus("Сначала выбери сборку."); return }
    setBusy(true)
    scope.launch {
        var successCount = 0
        for (target in targets) {
            val result = withContext(Dispatchers.IO) { installer.downloadAndInstall(version, target.directory) }
            result.onSuccess {
                successCount++
                ProjectJournal.append(context, "Установка мода", "Версия='${version.versionName}'; файл='${it.fileName}'; папка='${target.directory.uri}'")
            }.onFailure {
                ProjectJournal.append(context, "Ошибка установки", "${version.fileName}: ${it.message}")
                setStatus("Ошибка установки в ${target.name}: ${it.message}")
            }
        }
        setStatus("Установлено в сборки: $successCount из ${targets.size}.")
        setBusy(false)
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
        val result = withContext(Dispatchers.IO) { runCatching { SafGameDirectoryScanner.scan(context, uri) } }
        val found = result.getOrElse { emptyList() }
        val message = result.fold(
            onSuccess = { "Сканирование завершено. Найдено игровых папок: ${it.size}." },
            onFailure = { "Ошибка сканирования: ${it.message}" }
        )
        if (found.isNotEmpty()) ProjectJournal.append(context, "Сканирование игровых папок", "Найдено=${found.size}; ${found.joinToString { it.name }}")
        onComplete(found, message)
        setBusy(false)
    }
}

@Composable
private fun MarkdownDescription(markdown: String) {
    val html = remember(markdown) { markdownToSafeHtml(markdown) }
    AndroidView(
        modifier = Modifier.fillMaxWidth().height(420.dp),
        factory = { context ->
            WebView(context).apply {
                settings.javaScriptEnabled = false
                settings.domStorageEnabled = false
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                webViewClient = WebViewClient()
                setBackgroundColor(android.graphics.Color.TRANSPARENT)
            }
        },
        update = { webView -> webView.loadDataWithBaseURL("https://modrinth.com/", html, "text/html", "UTF-8", null) }
    )
}

private fun markdownToSafeHtml(source: String): String {
    fun escape(value: String) = value
        .replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
        .replace("\"", "&quot;").replace("'", "&#39;")
    var text = escape(source)
    text = text.replace(Regex("!\\[([^]]*)]\\((https?://[^ )]+)(?:\\s+[^)]*)?\\)")) {
        "<img alt=\"${it.groupValues[1]}\" src=\"${it.groupValues[2]}\" style=\"max-width:100%;height:auto;border-radius:8px\"/>"
    }
    text = text.replace(Regex("\\[([^]]+)]\\((https?://[^ )]+)\\)")) {
        "<a href=\"${it.groupValues[2]}\">${it.groupValues[1]}</a>"
    }
    text = text.replace(Regex("(?m)^###### (.+)$"), "<h6>$1</h6>")
        .replace(Regex("(?m)^##### (.+)$"), "<h5>$1</h5>")
        .replace(Regex("(?m)^#### (.+)$"), "<h4>$1</h4>")
        .replace(Regex("(?m)^### (.+)$"), "<h3>$1</h3>")
        .replace(Regex("(?m)^## (.+)$"), "<h2>$1</h2>")
        .replace(Regex("(?m)^# (.+)$"), "<h1>$1</h1>")
        .replace(Regex("\\*\\*(.+?)\\*\\*"), "<strong>$1</strong>")
        .replace(Regex("(?<!\\*)\\*([^*]+)\\*(?!\\*)"), "<em>$1</em>")
        .replace(Regex("`([^`]+)`"), "<code>$1</code>")
    val paragraphs = text.split(Regex("\\n\\s*\\n")).joinToString("") { block ->
        val trimmed = block.trim()
        when {
            trimmed.startsWith("<h") || trimmed.startsWith("<img") -> trimmed
            trimmed.startsWith("- ") || trimmed.startsWith("* ") ->
                "<ul>" + trimmed.lines().joinToString("") { line -> "<li>${line.removePrefix("- ").removePrefix("* ")}</li>" } + "</ul>"
            trimmed.isBlank() -> ""
            else -> "<p>${trimmed.replace("\\n", "<br/>")}</p>"
        }
    }
    return """
        <!doctype html><html><head><meta name="viewport" content="width=device-width, initial-scale=1"/>
        <style>
        body{font-family:sans-serif;color:#e8e8e8;background:transparent;line-height:1.55;padding:4px}
        a{color:#8ab4f8} img{max-width:100%;height:auto} pre,code{white-space:pre-wrap;background:#252525;padding:3px;border-radius:4px}
        blockquote{border-left:3px solid #777;padding-left:12px;color:#bbb}
        </style></head><body>$paragraphs</body></html>
    """.trimIndent()
}
