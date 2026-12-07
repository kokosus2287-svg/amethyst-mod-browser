package com.koss.amethystmodbrowser.presentation.catalog

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.documentfile.provider.DocumentFile
import coil.ImageLoader
import coil.disk.DiskCache
import coil.memory.MemoryCache
import coil.compose.AsyncImage
import java.io.File
import com.koss.amethystmodbrowser.data.journal.ProjectJournal
import com.koss.amethystmodbrowser.data.library.ModVersionStore
import com.koss.amethystmodbrowser.data.library.StoredModArtifact
import com.koss.amethystmodbrowser.data.modrinth.ModrinthCatalogRepository
import com.koss.amethystmodbrowser.domain.model.ModLoader
import com.koss.amethystmodbrowser.domain.model.ModPlatform
import com.koss.amethystmodbrowser.domain.model.ModProject
import com.koss.amethystmodbrowser.domain.model.ModVersion
import com.koss.amethystmodbrowser.domain.repository.ModSearchQuery
import com.koss.amethystmodbrowser.integration.access.DiscoveredGameDirectory
import com.koss.amethystmodbrowser.presentation.GameProfilesSession
import com.koss.amethystmodbrowser.integration.download.ModDownloadInstaller
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val ACCESS_PREFS = "launcher_access_diagnostics"
private const val TREE_URI_KEY = "last_tree_uri"
private const val SEARCH_PAGE_SIZE = 30

@Composable
fun ModrinthBrowserScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val catalog = remember { ModrinthCatalogRepository() }
    val installer = remember(context) { ModDownloadInstaller(context) }
    val versionStore = remember(context) { ModVersionStore(context) }
    val prefs = remember(context) { context.getSharedPreferences(ACCESS_PREFS, Context.MODE_PRIVATE) }
    val modImageLoader = remember(context) {
        ImageLoader.Builder(context)
            .memoryCache { MemoryCache.Builder(context).maxSizePercent(0.12).build() }
            .diskCache {
                DiskCache.Builder()
                    .directory(File(context.cacheDir, "modrinth-image-cache"))
                    .maxSizeBytes(24L * 1024L * 1024L)
                    .build()
            }
            .build()
    }

    val gameDirectories = GameProfilesSession.directories
    val selectedDirectoryIds = GameProfilesSession.selectedIds
    var searchText by remember { mutableStateOf("") }
    var gameVersion by remember { mutableStateOf("") }
    var loader by remember { mutableStateOf("Любой") }
    var gameVersionOptions by remember { mutableStateOf(listOf("Любая")) }
    var loaderOptions by remember { mutableStateOf(listOf("Любой", "Fabric", "Forge", "NeoForge", "Quilt")) }
    var categoryOptions by remember { mutableStateOf(emptyList<String>()) }
    var licenseOptions by remember { mutableStateOf(emptyList<Pair<String, String>>()) }
    var selectedCategories by remember { mutableStateOf<Set<String>>(emptySet()) }
    var clientSide by remember { mutableStateOf("Любой") }
    var serverSide by remember { mutableStateOf("Любой") }
    var openSourceOnly by remember { mutableStateOf(false) }
    var selectedLicense by remember { mutableStateOf("") }
    var sortOrder by remember { mutableStateOf("relevance") }
    var gameVersionMenu by remember { mutableStateOf(false) }
    var loaderExpanded by remember { mutableStateOf(false) }
    var clientExpanded by remember { mutableStateOf(false) }
    var serverExpanded by remember { mutableStateOf(false) }
    var licenseExpanded by remember { mutableStateOf(false) }
    var sortExpanded by remember { mutableStateOf(false) }
    var projects by remember { mutableStateOf<List<ModProject>>(emptyList()) }
    var nextOffset by remember { mutableIntStateOf(0) }
    var hasMore by remember { mutableStateOf(false) }
    var loadingMore by remember { mutableStateOf(false) }
    var popularSearch by remember { mutableStateOf(false) }
    var selectedProject by remember { mutableStateOf<ModProject?>(null) }
    var projectBody by remember { mutableStateOf("") }
    var versions by remember { mutableStateOf<List<ModVersion>>(emptyList()) }
    var selectedVersion by remember { mutableStateOf<ModVersion?>(null) }
    var favorites by remember { mutableStateOf(prefs.getStringSet("favorite_projects", emptySet())?.toSet().orEmpty()) }
    var showFilters by remember { mutableStateOf(false) }
    var installTargetId by remember { mutableStateOf(GameProfilesSession.installTargetId) }
    var installTargetMenuExpanded by remember { mutableStateOf(false) }
    var showInstalledVersionPicker by remember { mutableStateOf(false) }
    var storedProjectVersions by remember { mutableStateOf<List<StoredModArtifact>>(emptyList()) }
    var status by remember { mutableStateOf("Введи название или открой популярные моды.") }
    var busy by remember { mutableStateOf(false) }
    var detailTab by remember { mutableStateOf("Описание") }

    BackHandler(
        enabled = selectedProject != null || showFilters ||
            showInstalledVersionPicker || installTargetMenuExpanded
    ) {
        when {
            selectedVersion != null -> selectedVersion = null
            showInstalledVersionPicker -> showInstalledVersionPicker = false
            selectedProject != null -> selectedProject = null
            showFilters -> showFilters = false
            installTargetMenuExpanded -> installTargetMenuExpanded = false
        }
    }

    LaunchedEffect(gameDirectories) {
        if (installTargetId == null || gameDirectories.none { it.id == installTargetId }) {
            installTargetId = gameDirectories.firstOrNull()?.id
        }
    }
    LaunchedEffect(installTargetId) {
        GameProfilesSession.installTargetId = installTargetId
    }

    val installTarget = gameDirectories.firstOrNull { it.id == installTargetId }
    val selectedDirectories = gameDirectories.filter { it.id in selectedDirectoryIds }
    val searchListState = rememberLazyListState()

    fun buildSearchQuery(popular: Boolean, offset: Int) = ModSearchQuery(
        text = if (popular) "" else searchText,
        gameVersion = if (selectedDirectoryIds.isEmpty()) gameVersion.trim().ifBlank { null } else null,
        loader = if (selectedDirectoryIds.isEmpty()) loaderToApi(loader) else null,
        requiredGameVersions = selectedDirectories.mapNotNull { it.minecraftVersion }.toSet()
            .takeIf { selectedDirectoryIds.isNotEmpty() }.orEmpty(),
        requiredLoaders = selectedDirectories.mapNotNull { profile ->
            profile.loader?.takeIf { it != ModLoader.VANILLA }?.name?.lowercase()
        }.toSet().takeIf { selectedDirectoryIds.isNotEmpty() }.orEmpty(),
        categories = selectedCategories,
        clientSide = clientSide.toModrinthSide(),
        serverSide = serverSide.toModrinthSide(),
        openSource = if (openSourceOnly) true else null,
        license = selectedLicense.ifBlank { null },
        sortOrder = sortOrder,
        limit = SEARCH_PAGE_SIZE,
        offset = offset
    )

    fun runSearch(popular: Boolean = false) {
        popularSearch = popular
        busy = true
        loadingMore = false
        hasMore = false
        nextOffset = 0
        ProjectJournal.log(
            context, component = "Modrinth", event = "Search started",
            details = "query='${searchText.ifBlank { "popular mods" }}'; popular=$popular; version=$gameVersion; loader=$loader; selectedBuilds=$selectedDirectoryIds"
        )
        scope.launch {
            searchListState.scrollToItem(0)
            val result = catalog.search(buildSearchQuery(popular, 0))
            projects = result.getOrElse {
                status = "Ошибка Modrinth: ${it.message}"
                emptyList()
            }
            nextOffset = projects.size
            hasMore = result.isSuccess && projects.size == SEARCH_PAGE_SIZE
            status = if (result.isSuccess) "Показано модов: ${projects.size}. Прокрути вниз для продолжения." else status
            ProjectJournal.log(
                context,
                level = if (result.isSuccess) "INFO" else "ERROR",
                component = "Modrinth",
                event = "Search completed",
                details = "query='${searchText.ifBlank { "popular mods" }}'; popular=$popular; resultCount=${projects.size}; filters=version:$gameVersion,loader:$loader,categories:$selectedCategories; status=$status",
                error = result.exceptionOrNull()
            )
            busy = false
        }
    }

    fun loadNextPage() {
        if (busy || loadingMore || !hasMore || selectedProject != null) return
        loadingMore = true
        scope.launch {
            val offset = nextOffset
            val result = catalog.search(buildSearchQuery(popularSearch, offset))
            if (result.isSuccess) {
                val page = result.getOrDefault(emptyList())
                projects = (projects + page).distinctBy { it.platformProjectId }
                nextOffset = offset + page.size
                hasMore = page.size == SEARCH_PAGE_SIZE
                status = "Показано модов: ${projects.size}"
            } else {
                hasMore = false
                status = "Не удалось загрузить следующую страницу: ${result.exceptionOrNull()?.message}"
                ProjectJournal.log(
                    context, "ERROR", "Modrinth", "Next page failed",
                    "offset=$offset; message=${result.exceptionOrNull()?.message}",
                    result.exceptionOrNull()
                )
            }
            if (result.isSuccess) {
                ProjectJournal.log(context, component = "Modrinth", event = "Next page loaded", details = "offset=$offset; received=${result.getOrDefault(emptyList()).size}; total=${projects.size}")
            }
            loadingMore = false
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
            ProjectJournal.log(
                context,
                level = if (versionResult.isSuccess && descriptionResult.isSuccess) "INFO" else "WARN",
                component = "Modrinth",
                event = "Project opened",
                details = "project=${project.title}; slug=${project.slug}; descriptionOk=${descriptionResult.isSuccess}; versionsOk=${versionResult.isSuccess}; versions=${versions.size}",
                error = versionResult.exceptionOrNull() ?: descriptionResult.exceptionOrNull()
            )
            busy = false
        }
    }

    LaunchedEffect(
        searchListState.layoutInfo.visibleItemsInfo.lastOrNull()?.index,
        projects.size, hasMore, loadingMore, selectedProject, busy
    ) {
        val lastVisibleIndex = searchListState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1
        if (selectedProject == null && projects.isNotEmpty() && hasMore &&
            !busy && !loadingMore && lastVisibleIndex >= projects.size - 3
        ) {
            loadNextPage()
        }
    }

    LaunchedEffect(Unit) {
        catalog.getGameVersions().onSuccess { gameVersionOptions = listOf("Любая") + it }
        catalog.getCategories().onSuccess { categoryOptions = it }
        catalog.getLoaders().onSuccess { loaderOptions = listOf("Любой") + it }
        catalog.getLicenses().onSuccess { licenseOptions = it }
    }


    Box(Modifier.fillMaxSize()) {
        if (selectedProject == null) {
            LazyColumn(
                state = searchListState,
                modifier = Modifier.fillMaxSize().padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                item(key = "search-controls") {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                "Поиск модов",
                                modifier = Modifier.weight(1f),
                                style = MaterialTheme.typography.headlineSmall
                            )
                            Box {
                                OutlinedButton(
                                    enabled = gameDirectories.isNotEmpty(),
                                    onClick = { installTargetMenuExpanded = true }
                                ) {
                                    Text(installTarget?.name ?: "Сборка")
                                }
                                DropdownMenu(
                                    expanded = installTargetMenuExpanded,
                                    onDismissRequest = { installTargetMenuExpanded = false }
                                ) {
                                    gameDirectories.forEach { directory ->
                                        DropdownMenuItem(
                                            text = {
                                                Column {
                                                    Text(directory.name)
                                                    Text(
                                                        "${directory.minecraftVersion ?: "Minecraft ?"} • ${directory.loader?.name ?: "loader ?"}",
                                                        style = MaterialTheme.typography.labelSmall
                                                    )
                                                }
                                            },
                                            onClick = {
                                                installTargetId = directory.id
                                                installTargetMenuExpanded = false
                                            }
                                        )
                                    }
                                }
                            }
                        }
                        OutlinedTextField(
                            value = searchText, onValueChange = { searchText = it },
                            modifier = Modifier.fillMaxWidth(), singleLine = true,
                            label = { Text("Название мода") }
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(enabled = !busy, onClick = { runSearch() }) { Text("Найти") }
                            OutlinedButton(enabled = !busy, onClick = { runSearch(popular = true) }) { Text("Популярные") }
                            OutlinedButton(onClick = { showFilters = true }) { Text("Фильтры") }
                        }
                        Text(
                            "Совместимость со сборками: ${if (selectedDirectoryIds.isEmpty()) "не выбраны" else selectedDirectoryIds.size}",
                            style = MaterialTheme.typography.bodySmall
                        )
                        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                        Text(status, style = MaterialTheme.typography.bodySmall)
                    }
                }
                items(projects, key = { it.platformProjectId }) { project ->
                    Card(onClick = { openProject(project) }) {
                        Row(
                            Modifier.fillMaxWidth().padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (project.iconUrl != null) {
                                AsyncImage(
                                    model = project.iconUrl,
                                    contentDescription = null,
                                    modifier = Modifier.size(52.dp),
                                    imageLoader = modImageLoader
                                )
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(project.title, style = MaterialTheme.typography.titleMedium)
                                Text(project.description, style = MaterialTheme.typography.bodySmall, maxLines = 2)
                                Text("Загрузки: ${project.downloads}", style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
                item(key = "search-footer") {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (loadingMore) {
                            LinearProgressIndicator(Modifier.fillMaxWidth())
                            Text("Загружаю следующую страницу…", style = MaterialTheme.typography.labelSmall)
                        } else if (hasMore && projects.isNotEmpty()) {
                            Text("Прокрути вниз — загрузятся следующие моды", style = MaterialTheme.typography.labelSmall)
                        }
                        OutlinedButton(
                            onClick = { ProjectJournal.share(context) },
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("Экспортировать журнал текстом") }
                    }
                }
            }
            if (searchListState.firstVisibleItemIndex > 0) {
                FloatingActionButton(
                    onClick = { scope.launch { searchListState.animateScrollToItem(0) } },
                    modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp)
                ) { Text("↑") }
            }
        } else {
            val project = selectedProject!!
            Column(
                Modifier.fillMaxSize().padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { selectedProject = null; selectedVersion = null }) {
                        Text("← Назад к поиску")
                    }
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = {
                        val id = project.platformProjectId
                        favorites = (if (id in favorites) favorites - id else favorites + id)
                            .also { prefs.edit().putStringSet("favorite_projects", it).apply() }
                    }) { Text(if (project.platformProjectId in favorites) "★ В избранном" else "☆ Избранное") }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (project.iconUrl != null) {
                        AsyncImage(
                            model = project.iconUrl,
                            contentDescription = null,
                            modifier = Modifier.size(64.dp),
                            imageLoader = modImageLoader
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(project.title, style = MaterialTheme.typography.titleLarge)
                        Text(project.description, style = MaterialTheme.typography.bodySmall, maxLines = 3)
                    }
                }
                Button(
                    enabled = !busy && installTarget != null && versions.any {
                        compatibility(it, "", "Любой", gameDirectories, setOf(installTarget.id)) == true
                    },
                    onClick = {
                        val target = installTarget ?: return@Button
                        val latest = versions.firstOrNull {
                            compatibility(it, "", "Любой", gameDirectories, setOf(target.id)) == true
                        }
                        if (latest != null) {
                            installVersion(
                                context, scope, installer, latest, gameDirectories, target,
                                { busy = it }, { status = it }
                            )
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Скачать последнюю") }
                OutlinedButton(
                    enabled = !busy && installTarget != null,
                    onClick = {
                        busy = true
                        scope.launch {
                            storedProjectVersions = withContext(Dispatchers.IO) {
                                versionStore.indexInstalledVersions(
                                    versions,
                                    gameDirectories.map { it.directory to it.name }
                                )
                            }
                            busy = false
                            showInstalledVersionPicker = true
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Скачать установленную") }
                TabRow(selectedTabIndex = if (detailTab == "Описание") 0 else 1) {
                    listOf("Описание", "Версии").forEach { tab ->
                        Tab(selected = detailTab == tab, onClick = { detailTab = tab }, text = { Text(tab) })
                    }
                }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (detailTab == "Описание") {
                    MarkdownDescription(
                        projectBody.ifBlank { "Описание отсутствует." },
                        darkTheme = MaterialTheme.colorScheme.background.luminance() < 0.5f,
                        modifier = Modifier.weight(1f).fillMaxWidth()
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(versions, key = { it.platformFileId }) { version ->
                            val compatible = installTarget?.let {
                                compatibility(version, "", "Любой", gameDirectories, setOf(it.id))
                            }
                            Card {
                                Column(
                                    Modifier.fillMaxWidth().padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Column(Modifier.weight(1f)) {
                                            Text(version.versionName, style = MaterialTheme.typography.titleMedium)
                                            Text(
                                                "${version.gameVersions.joinToString()} • ${version.loaders.joinToString { it.name.lowercase() }}",
                                                style = MaterialTheme.typography.bodySmall
                                            )
                                            Text(
                                                if (compatible == true) "Подходит для выбранной сборки"
                                                else "Не подходит или совместимость не подтверждена",
                                                style = MaterialTheme.typography.labelSmall
                                            )
                                        }
                                        Button(
                                            enabled = installTarget != null &&
                                                compatibility(version, "", "Любой", gameDirectories, setOf(installTarget.id)) == true &&
                                                !busy,
                                            onClick = {
                                                val target = installTarget ?: return@Button
                                                installVersion(
                                                    context, scope, installer, version, gameDirectories, target,
                                                    { busy = it }, { status = it }
                                                )
                                            }
                                        ) { Text("Скачать") }
                                    }
                                    TextButton(onClick = { selectedVersion = version }) {
                                        Text("Подробнее о версии")
                                    }
                                }
                            }
                        }
                    }
                }
                OutlinedButton(
                    onClick = { ProjectJournal.share(context) },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Экспортировать журнал текстом") }
            }
        }
    }

    if (showFilters) {
        AlertDialog(
            onDismissRequest = { showFilters = false },
            title = { Text("Фильтры Modrinth") },
            text = {
                Column(
                    Modifier.heightIn(max = 540.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text("Совместимость со сборками", style = MaterialTheme.typography.titleSmall)
                    if (gameDirectories.isEmpty()) {
                        Text("Сборки не обнаружены. Остальные фильтры доступны независимо от этого.")
                    } else {
                        gameDirectories.forEach { directory ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(
                                    checked = directory.id in selectedDirectoryIds,
                                    onCheckedChange = { checked ->
                                        GameProfilesSession.selectedIds =
                                            if (checked) selectedDirectoryIds + directory.id else selectedDirectoryIds - directory.id
                                        if (GameProfilesSession.selectedIds.isNotEmpty()) {
                                            gameVersion = ""
                                            loader = "Любой"
                                        }
                                    }
                                )
                                Column {
                                    Text(directory.name)
                                    Text(
                                        "${directory.minecraftVersion ?: "Minecraft неизвестна"} • ${directory.loader?.name?.lowercase() ?: "загрузчик неизвестен"}",
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                }
                            }
                        }
                    }
                    HorizontalDivider()
                    Text("Версия Minecraft", style = MaterialTheme.typography.titleSmall)
                    Box {
                        OutlinedButton(
                            enabled = selectedDirectoryIds.isEmpty(),
                            onClick = { gameVersionMenu = true },
                            modifier = Modifier.fillMaxWidth()
                        ) { Text(if (selectedDirectoryIds.isNotEmpty()) "Определяется сборками" else gameVersion.ifBlank { "Любая версия" }) }
                        DropdownMenu(expanded = gameVersionMenu, onDismissRequest = { gameVersionMenu = false }) {
                            gameVersionOptions.take(100).forEach { option ->
                                DropdownMenuItem(text = { Text(option) }, onClick = {
                                    gameVersion = if (option == "Любая") "" else option
                                    gameVersionMenu = false
                                })
                            }
                        }
                    }
                    Text("Загрузчик", style = MaterialTheme.typography.titleSmall)
                    Box {
                        OutlinedButton(
                            enabled = selectedDirectoryIds.isEmpty(),
                            onClick = { loaderExpanded = true },
                            modifier = Modifier.fillMaxWidth()
                        ) { Text(if (selectedDirectoryIds.isNotEmpty()) "Определяется сборками" else loader) }
                        DropdownMenu(expanded = loaderExpanded, onDismissRequest = { loaderExpanded = false }) {
                            loaderOptions.forEach { option ->
                                DropdownMenuItem(text = { Text(option) }, onClick = { loader = option; loaderExpanded = false })
                            }
                        }
                    }
                    HorizontalDivider()
                    Text("Категории", style = MaterialTheme.typography.titleSmall)
                    if (categoryOptions.isEmpty()) Text("Категории загружаются или недоступны.")
                    categoryOptions.forEach { category ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(
                                checked = category in selectedCategories,
                                onCheckedChange = { checked ->
                                    selectedCategories = if (checked) selectedCategories + category else selectedCategories - category
                                }
                            )
                            Text(category)
                        }
                    }
                    HorizontalDivider()
                    Text("Сторона клиента", style = MaterialTheme.typography.titleSmall)
                    Box {
                        OutlinedButton(onClick = { clientExpanded = true }, modifier = Modifier.fillMaxWidth()) { Text(clientSide) }
                        DropdownMenu(expanded = clientExpanded, onDismissRequest = { clientExpanded = false }) {
                            listOf("Любой", "Обязателен", "Опционально", "Не поддерживается").forEach { option ->
                                DropdownMenuItem(text = { Text(option) }, onClick = { clientSide = option; clientExpanded = false })
                            }
                        }
                    }
                    Text("Сторона сервера", style = MaterialTheme.typography.titleSmall)
                    Box {
                        OutlinedButton(onClick = { serverExpanded = true }, modifier = Modifier.fillMaxWidth()) { Text(serverSide) }
                        DropdownMenu(expanded = serverExpanded, onDismissRequest = { serverExpanded = false }) {
                            listOf("Любой", "Обязателен", "Опционально", "Не поддерживается").forEach { option ->
                                DropdownMenuItem(text = { Text(option) }, onClick = { serverSide = option; serverExpanded = false })
                            }
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = openSourceOnly, onCheckedChange = { openSourceOnly = it })
                        Text("Только проекты с открытым исходным кодом")
                    }
                    Text("Лицензия", style = MaterialTheme.typography.titleSmall)
                    Box {
                        OutlinedButton(onClick = { licenseExpanded = true }, modifier = Modifier.fillMaxWidth()) {
                            Text(licenseOptions.firstOrNull { it.first == selectedLicense }?.second ?: "Любая лицензия")
                        }
                        DropdownMenu(expanded = licenseExpanded, onDismissRequest = { licenseExpanded = false }) {
                            DropdownMenuItem(text = { Text("Любая лицензия") }, onClick = { selectedLicense = ""; licenseExpanded = false })
                            licenseOptions.forEach { option ->
                                DropdownMenuItem(text = { Text(option.second) }, onClick = { selectedLicense = option.first; licenseExpanded = false })
                            }
                        }
                    }
                    Text("Сортировка", style = MaterialTheme.typography.titleSmall)
                    Box {
                        OutlinedButton(onClick = { sortExpanded = true }, modifier = Modifier.fillMaxWidth()) {
                            Text(
                                when (sortOrder) {
                                    "downloads" -> "По загрузкам"
                                    "follows" -> "По подписчикам"
                                    "newest" -> "Сначала новые"
                                    "updated" -> "Недавно обновлённые"
                                    else -> "По релевантности"
                                }
                            )
                        }
                        DropdownMenu(expanded = sortExpanded, onDismissRequest = { sortExpanded = false }) {
                            listOf(
                                "relevance" to "По релевантности",
                                "downloads" to "По загрузкам",
                                "follows" to "По подписчикам",
                                "newest" to "Сначала новые",
                                "updated" to "Недавно обновлённые"
                            ).forEach { option ->
                                DropdownMenuItem(text = { Text(option.second) }, onClick = { sortOrder = option.first; sortExpanded = false })
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showFilters = false }) { Text("Готово") } },
            dismissButton = {
                TextButton(onClick = {
                    selectedCategories = emptySet()
                    clientSide = "Любой"
                    serverSide = "Любой"
                    openSourceOnly = false
                    selectedLicense = ""
                    sortOrder = "relevance"
                    gameVersion = ""
                    loader = "Любой"
                    GameProfilesSession.selectedIds = emptySet()
                }) { Text("Сбросить") }
            }
        )
    }

    if (showInstalledVersionPicker) {
        val target = installTarget
        AlertDialog(
            onDismissRequest = { showInstalledVersionPicker = false },
            title = { Text("Сохранённые установленные версии") },
            text = {
                Column(
                    Modifier.heightIn(max = 440.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        target?.let { "Выбери локальную версию для копирования в «${it.name}». Повторная загрузка из интернета не потребуется." }
                            ?: "Сначала выбери сборку в правом верхнем углу."
                    )
                    if (storedProjectVersions.isEmpty()) {
                        Text("Для этого мода пока нет версий, которые приложение уже устанавливало и сохранило.")
                    } else {
                        storedProjectVersions.forEach { artifact ->
                            OutlinedButton(
                                enabled = target != null && !busy,
                                onClick = {
                                    val destination = target ?: return@OutlinedButton
                                    showInstalledVersionPicker = false
                                    busy = true
                                    scope.launch {
                                        val result = withContext(Dispatchers.IO) {
                                            runCatching {
                                                val sourceBuild = artifact.originBuildId?.let { sourceUri ->
                                                    gameDirectories.firstOrNull {
                                                        it.directory.uri.toString() == sourceUri
                                                    }?.directory
                                                }
                                                versionStore.installToBuild(
                                                    artifact,
                                                    destination.directory,
                                                    destination.directory.uri.toString(),
                                                    sourceBuild
                                                )
                                            }
                                        }
                                        status = result.fold(
                                            { "Локальная версия ${artifact.versionName ?: artifact.modVersion ?: artifact.fileName} скопирована в «${destination.name}» ($it)." },
                                            { "Не удалось скопировать версию: ${it.message}" }
                                        )
                                        ProjectJournal.log(
                                            context,
                                            level = if (result.isSuccess) "INFO" else "WARN",
                                            component = "Mod installer",
                                            event = "Saved version reused",
                                            details = "project=${selectedProject?.title}; sha256=${artifact.sha256}; target=${destination.name}; result=${status}",
                                            error = result.exceptionOrNull()
                                        )
                                        busy = false
                                    }
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    "${artifact.versionName ?: artifact.modVersion ?: artifact.fileName} • ${artifact.installedBuildIds.size} сбор."
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showInstalledVersionPicker = false }) { Text("Закрыть") }
            }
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
                    enabled = installTarget != null &&
                        compatibility(version, "", "Любой", gameDirectories, setOf(installTarget.id)) == true &&
                        !busy,
                    onClick = {
                        val chosen = version
                        val target = installTarget
                        selectedVersion = null
                        if (target != null) {
                            installVersion(
                                context, scope, installer, chosen, gameDirectories, target,
                                { busy = it }, { status = it }
                            )
                        }
                    }
                ) { Text("Скачать эту версию") }
            },
            dismissButton = { TextButton(onClick = { selectedVersion = null }) { Text("Закрыть") } }
        )
    }
}

private fun String.toModrinthSide(): String? = when (this) {
    "Обязателен" -> "required"
    "Опционально" -> "optional"
    "Не поддерживается" -> "unsupported"
    else -> null
}

private fun loaderToApi(value: String): String? =
    value.trim().takeIf { it.isNotBlank() && !it.equals("Любой", ignoreCase = true) }?.lowercase()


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
    target: DiscoveredGameDirectory,
    setBusy: (Boolean) -> Unit,
    setStatus: (String) -> Unit
) {
    setBusy(true)
    ProjectJournal.log(
        context,
        component = "Installer",
        event = "Installation started",
        details = "modVersion=${version.versionName}; file=${version.fileName}; target=${target.name}; buildUri=${target.directory.uri}"
    )
    scope.launch {
        val result = withContext(Dispatchers.IO) {
            installer.installOrReuse(
                version = version,
                gameDirectory = target.directory,
                knownBuilds = directories.map { it.directory }
            )
        }
        result.onSuccess { installed ->
            val dependencyResult = withContext(Dispatchers.IO) {
                com.koss.amethystmodbrowser.integration.download.ModrinthDependencyInstaller(context)
                    .installForVersion(
                        rootVersion = version,
                        build = target.directory,
                        minecraftVersion = target.minecraftVersion,
                        loader = target.loader,
                        knownBuilds = directories.map { it.directory },
                        installer = installer
                    )
            }
            val dependencySummary = dependencyResult.fold(
                { report ->
                    "Зависимости — скачано: ${report.downloaded}, локально: ${report.reused}, уже было: ${report.alreadyPresent}." +
                        if (report.warnings.isNotEmpty()) " Замечания: ${report.warnings.take(2).joinToString(" | ")}" else ""
                },
                { "Не удалось проверить зависимости: ${it.message}" }
            )
            setStatus(
                (if (installed.reusedLocalCopy) {
                    "Версия ${version.versionName} скопирована локально в «${target.name}» — трафик основного мода не расходовался."
                } else {
                    "Версия ${version.versionName} скачана и установлена в «${target.name}»."
                }) + " " + dependencySummary
            )
            ProjectJournal.log(
                context,
                component = "Installer",
                event = if (installed.reusedLocalCopy) "Saved mod version reused" else "Mod downloaded and installed",
                details = "version=${version.versionName}; file=${installed.fileName}; target=${target.directory.uri}; sha256=${installed.sha256}; reusedLocalCopy=${installed.reusedLocalCopy}; dependencies=$dependencySummary"
            )
            if (dependencyResult.isFailure) {
                ProjectJournal.log(
                    context,
                    level = "ERROR",
                    component = "Mod dependencies",
                    event = "Automatic dependency installation failed",
                    details = "root=${version.projectId}/${version.versionNumber}; target=${target.directory.uri}; message=${dependencyResult.exceptionOrNull()?.message}",
                    error = dependencyResult.exceptionOrNull()
                )
            }
        }.onFailure { error ->
            setStatus("Ошибка установки в «${target.name}»: ${error.message}")
            ProjectJournal.log(
                context,
                level = "ERROR",
                component = "Installer",
                event = "Mod installation failed",
                details = "file=${version.fileName}; target=${target.directory.uri}; message=${error.message}",
                error = error
            )
        }
        setBusy(false)
    }
}

@Composable
private fun MarkdownDescription(markdown: String, darkTheme: Boolean, modifier: Modifier = Modifier) {
    val background = if (darkTheme) "#000000" else "#ffffff"
    val foreground = if (darkTheme) "#f5f5f5" else "#171717"
    val html = remember(markdown, darkTheme) { markdownToSafeHtml(markdown, background, foreground) }
    AndroidView(
        modifier = modifier,
        factory = { context ->
            WebView(context).apply {
                settings.javaScriptEnabled = false
                settings.domStorageEnabled = false
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                settings.loadsImagesAutomatically = true
                settings.blockNetworkImage = false
                webViewClient = WebViewClient()
                isVerticalScrollBarEnabled = true
                isHorizontalScrollBarEnabled = false
                isNestedScrollingEnabled = false
                overScrollMode = android.view.View.OVER_SCROLL_IF_CONTENT_SCROLLS
                setBackgroundColor(if (darkTheme) android.graphics.Color.BLACK else android.graphics.Color.WHITE)
            }
        },
        update = { webView ->
            // Compose may recompose while the user scrolls. Reloading identical HTML
            // resets the WebView's internal scroll position, so only load changed content.
            if (webView.tag != html) {
                webView.tag = html
                webView.loadDataWithBaseURL("https://cdn.modrinth.com/", html, "text/html", "UTF-8", null)
            }
        }
    )
}

private fun markdownToSafeHtml(source: String, background: String, foreground: String): String {
    var text = source
        .replace(Regex("""<!--.*?-->""", setOf(RegexOption.DOT_MATCHES_ALL)), "")
        .replace(Regex("""src\s*=\s*["']\[([^\s\]]+)]\((https?://[^)\s]+)\)["']""")) { match ->
            "src=\"" + match.groupValues[2] + "\""
        }
        .replace(Regex("""\\</img>"""), "</img>")
        .replace(Regex("""<img([^>]*)>\s*</img>""", RegexOption.IGNORE_CASE), "<img$1/>")

    text = text.replace(Regex("""!\[([^]]*)]\((https?://[^ )]+)(?:\s+[^)]*)?\)""")) {
        "<img alt=\"" + it.groupValues[1] + "\" src=\"" + it.groupValues[2] + "\"/>"
    }
    text = text.replace(Regex("""\[([^]]+)]\((https?://[^ )]+)\)""")) {
        "<a href=\"" + it.groupValues[2] + "\">" + it.groupValues[1] + "</a>"
    }
    text = text.replace(Regex("""(?m)^###### (.+)$"""), "<h6>$1</h6>")
        .replace(Regex("""(?m)^##### (.+)$"""), "<h5>$1</h5>")
        .replace(Regex("""(?m)^#### (.+)$"""), "<h4>$1</h4>")
        .replace(Regex("""(?m)^### (.+)$"""), "<h3>$1</h3>")
        .replace(Regex("""(?m)^## (.+)$"""), "<h2>$1</h2>")
        .replace(Regex("""(?m)^# (.+)$"""), "<h1>$1</h1>")
        .replace(Regex("""\*\*(.+?)\*\*"""), "<strong>$1</strong>")
        .replace(Regex("""(?<!\*)\*([^*]+)\*(?!\*)"""), "<em>$1</em>")
        .replace(Regex("""\x60([^\x60]+)\x60"""), "<code>$1</code>")

    text = text.replace(Regex("""<(script|style|iframe|object|embed|form|input|button|svg|math)\b[^>]*>.*?</\1\s*>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)), "")
    text = text.replace(Regex("""<(script|style|iframe|object|embed|form|input|button|svg|math)\b[^>]*/?>""", RegexOption.IGNORE_CASE), "")
    val allowedTags = setOf(
        "p", "div", "span", "center", "br", "hr", "h1", "h2", "h3", "h4", "h5", "h6",
        "strong", "b", "em", "i", "u", "s", "ul", "ol", "li", "blockquote", "pre", "code",
        "a", "img", "table", "thead", "tbody", "tr", "th", "td"
    )
    val tagPattern = Regex("""<(/?)([A-Za-z][A-Za-z0-9]*)([^>]*)>""")
    val attrPattern = Regex("""([A-Za-z_:][-A-Za-z0-9_:]*)\s*=\s*("([^"]*)"|'([^']*)'|([^\s>]+))""")
    text = tagPattern.replace(text) { tagMatch ->
        val closing = tagMatch.groupValues[1] == "/"
        val name = tagMatch.groupValues[2].lowercase()
        if (name !in allowedTags) return@replace ""
        if (closing) return@replace if (name in setOf("br", "hr", "img")) "" else "</" + name + ">"
        val attrs = attrPattern.findAll(tagMatch.groupValues[3]).mapNotNull { attr ->
            val key = attr.groupValues[1].lowercase()
            val value = attr.groupValues[3].ifBlank { attr.groupValues[4] }.ifBlank { attr.groupValues[5] }
            if (key !in setOf("src", "href", "alt", "title", "width", "height", "align", "style")) return@mapNotNull null
            if ((key == "src" || key == "href") &&
                !value.startsWith("https://", true) && !value.startsWith("http://", true)
            ) return@mapNotNull null
            if (key == "style") {
                val safeStyle = value.split(";").mapNotNull { declaration ->
                    val pair = declaration.split(":", limit = 2)
                    if (pair.size != 2) null else {
                        val property = pair[0].trim().lowercase()
                        val cssValue = pair[1].trim()
                        if (property in setOf("max-width", "width", "height", "text-align", "border-radius") &&
                            !cssValue.contains("url", true) && !cssValue.contains("expression", true)
                        ) property + ":" + cssValue else null
                    }
                }.joinToString(";")
                if (safeStyle.isBlank()) null else "style=\"" + safeStyle + "\""
            } else key + "=\"" + value.replace("&", "&amp;").replace("\"", "&quot;") + "\""
        }.joinToString(" ")
        val suffix = if (attrs.isBlank()) "" else " " + attrs
        if (name in setOf("br", "hr", "img")) "<" + name + suffix + "/>" else "<" + name + suffix + ">"
    }

    text = text.replace(Regex("""(?m)^\s*[-*]\s+(.+)$"""), "<li>$1</li>")
    text = text.replace(Regex("""(?m)(<li>.*?</li>\s*)+"""), "<ul>$0</ul>")
    text = text.replace(Regex("""\n{2,}"""), "</p><p>").replace("\n", "<br/>")

    val linkColor = if (darkThemeColor(background)) "#8ab4f8" else "#075db5"
    return """
        <!doctype html><html><head><meta name="viewport" content="width=device-width, initial-scale=1"/>
        <style>
        html,body{background:__BACKGROUND__ !important;color:__FOREGROUND__ !important}
        body{font-family:sans-serif;line-height:1.6;padding:8px;margin:0;overflow-wrap:anywhere}
        p{margin:0 0 12px} a{color:__LINK__}
        img{display:block;max-width:100%;height:auto;object-fit:contain;margin:12px auto;border-radius:8px}
        table{max-width:100%;border-collapse:collapse;display:block;overflow-x:auto}
        th,td{border:1px solid #888;padding:5px} pre,code{white-space:pre-wrap;overflow-wrap:anywhere}
        blockquote{border-left:3px solid #888;padding-left:12px;margin-left:0;opacity:.9}
        </style></head><body>__BODY__</body></html>
    """.trimIndent()
        .replace("__BACKGROUND__", background)
        .replace("__FOREGROUND__", foreground)
        .replace("__LINK__", linkColor)
        .replace("__BODY__", text)
}

private fun darkThemeColor(background: String) = background != "#ffffff"
