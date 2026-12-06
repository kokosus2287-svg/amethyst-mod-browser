package com.koss.amethystmodbrowser.presentation.library

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.documentfile.provider.DocumentFile
import com.koss.amethystmodbrowser.data.journal.ProjectJournal
import com.koss.amethystmodbrowser.data.library.ModVersionStore
import com.koss.amethystmodbrowser.data.library.StoredModArtifact
import com.koss.amethystmodbrowser.integration.access.DiscoveredGameDirectory
import com.koss.amethystmodbrowser.integration.access.SafGameDirectoryScanner
import com.koss.amethystmodbrowser.presentation.GameProfilesSession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

private const val PREFS_NAME = "launcher_access_diagnostics"
private const val TREE_URI_KEY = "last_tree_uri"

@Composable
fun ModLibraryScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val store = remember(context) { ModVersionStore(context) }
    var artifacts by remember { mutableStateOf<List<StoredModArtifact>>(emptyList()) }
    var builds by remember { mutableStateOf<List<DiscoveredGameDirectory>>(emptyList()) }
    var selectedBuildId by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("Оригиналы JAR хранятся во внутренней библиотеке приложения.") }
    var menuExpanded by remember { mutableStateOf(false) }

    fun refreshArtifacts() {
        scope.launch {
            artifacts = withContext(Dispatchers.IO) { store.list() }
        }
    }

    fun scanBuilds(uri: Uri) {
        loading = true
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching { SafGameDirectoryScanner.scan(context, uri) }
            }
            builds = result.getOrElse { emptyList() }
            GameProfilesSession.directories = builds
            if (selectedBuildId == null || builds.none { it.id == selectedBuildId }) {
                selectedBuildId = builds.firstOrNull()?.id
            }
            message = result.fold(
                { "Найдено сборок: ${it.size}. Импорт копирует JAR, не удаляя и не изменяя оригиналы." },
                { "Не удалось просканировать сборки: ${it.message}" }
            )
            loading = false
        }
    }

    val folderPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val uri = if (result.resultCode == Activity.RESULT_OK) result.data?.data else null
        if (uri != null) {
            val flags = result.data?.flags ?: 0
            val accessFlags = flags and (
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )
            runCatching {
                if (accessFlags != 0) context.contentResolver.takePersistableUriPermission(uri, accessFlags)
            }
            GameProfilesSession.treeUri = uri
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit().putString(TREE_URI_KEY, uri.toString()).apply()
            scanBuilds(uri)
        }
    }

    LaunchedEffect(Unit) {
        artifacts = withContext(Dispatchers.IO) { store.list() }
        val saved = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(TREE_URI_KEY, null)?.let(Uri::parse)
        val uri = GameProfilesSession.treeUri ?: saved
        if (uri != null) {
            GameProfilesSession.treeUri = uri
            if (GameProfilesSession.directories.isNotEmpty()) {
                builds = GameProfilesSession.directories
                selectedBuildId = builds.firstOrNull()?.id
            } else {
                scanBuilds(uri)
            }
        }
    }

    val selectedBuild = builds.firstOrNull { it.id == selectedBuildId }

    Column(
        Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("Хранилище модов", style = MaterialTheme.typography.headlineSmall)
        Text(
            "Каждая уникальная версия сохраняется как оригинальный JAR с SHA-256. Старые версии не удаляются автоматически.",
            style = MaterialTheme.typography.bodyMedium
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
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
            }) { Text(if (GameProfilesSession.treeUri == null) "Выбрать папку Amethyst" else "Изменить папку") }
            OutlinedButton(
                enabled = GameProfilesSession.treeUri != null && !loading,
                onClick = { GameProfilesSession.treeUri?.let(::scanBuilds) }
            ) { Text("Обновить сборки") }
        }
        if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
        Text(message, style = MaterialTheme.typography.bodySmall)

        if (builds.isNotEmpty()) {
            Text("Импорт из сборок", style = MaterialTheme.typography.titleMedium)
            LazyColumn(
                modifier = Modifier.weight(0.8f, fill = false).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                items(builds, key = { it.id }) { build ->
                    Card(Modifier.fillMaxWidth()) {
                        Row(
                            Modifier.fillMaxWidth().padding(10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(build.name, style = MaterialTheme.typography.titleSmall)
                                Text(
                                    if (build.modsDirectory == null) "Папка mods не найдена"
                                    else "JAR будут скопированы из mods",
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                            OutlinedButton(
                                enabled = build.modsDirectory != null && !busy,
                                onClick = {
                                    busy = true
                                    scope.launch {
                                        val result = withContext(Dispatchers.IO) {
                                            runCatching {
                                                val jars = build.modsDirectory?.listFiles()
                                                    ?.filter { it.isFile && it.name?.endsWith(".jar", true) == true }
                                                    .orEmpty()
                                                var imported = 0
                                                var failed = 0
                                                jars.forEach { jar ->
                                                    runCatching { store.importFromBuild(jar, build.directory.uri.toString(), build.name) }
                                                        .onSuccess { imported++ }
                                                        .onFailure { failed++ }
                                                }
                                                imported to (jars.size to failed)
                                            }
                                        }
                                        result.onSuccess { (imported, totals) ->
                                            message = "Сборка «${build.name}»: сохранено ${imported} из ${totals.first}; ошибок: ${totals.second}."
                                            ProjectJournal.log(
                                                context,
                                                level = if (totals.second == 0) "INFO" else "WARN",
                                                component = "Mod library",
                                                event = "Build mods imported",
                                                details = "build=${build.name}; total=${totals.first}; imported=$imported; failed=${totals.second}"
                                            )
                                        }.onFailure {
                                            message = "Ошибка импорта: ${it.message}"
                                        }
                                        refreshArtifacts()
                                        busy = false
                                    }
                                }
                            ) { Text("Импорт") }
                        }
                    }
                }
            }
        } else {
            Text("Сборки ещё не найдены. Выбери папку Amethyst или открой раздел «Сборки» и выполни сканирование.")
        }

        Text("Сохранённые версии (${artifacts.size})", style = MaterialTheme.typography.titleMedium)
        if (builds.isNotEmpty()) {
            Box {
                OutlinedButton(onClick = { menuExpanded = true }) {
                    Text("Установить в: ${selectedBuild?.name ?: "выбери сборку"}")
                }
                DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
                    builds.forEach { build ->
                        DropdownMenuItem(
                            text = { Text(build.name) },
                            onClick = {
                                selectedBuildId = build.id
                                menuExpanded = false
                            }
                        )
                    }
                }
            }
        }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (artifacts.isEmpty()) {
            Text("Библиотека пока пуста. Скачанные через приложение моды будут сохраняться автоматически.")
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(artifacts, key = { it.sha256 }) { artifact ->
                    Card(Modifier.fillMaxWidth()) {
                        Column(
                            Modifier.fillMaxWidth().padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(artifact.displayName, style = MaterialTheme.typography.titleSmall)
                            Text(
                                listOfNotNull(artifact.modVersion, artifact.modId, artifact.fileName)
                                    .distinct().joinToString(" • "),
                                style = MaterialTheme.typography.bodySmall
                            )
                            Text(
                                "${formatBytes(artifact.sizeBytes)} • источник: ${sourceLabel(artifact.source)} • сборок: ${artifact.installedBuildIds.size}",
                                style = MaterialTheme.typography.bodySmall
                            )
                            Text("SHA-256: ${artifact.sha256.take(16)}…", style = MaterialTheme.typography.labelSmall)
                            OutlinedButton(
                                enabled = selectedBuild != null && !busy,
                                onClick = {
                                    val target = selectedBuild ?: return@OutlinedButton
                                    busy = true
                                    scope.launch {
                                        val result = withContext(Dispatchers.IO) {
                                            runCatching {
                                                store.installToBuild(artifact, target.directory, target.directory.uri.toString())
                                            }
                                        }
                                        message = result.fold(
                                            { "Установлена сохранённая версия ${artifact.displayName} в «${target.name}» ($it)." },
                                            { "Не установлено: ${it.message}" }
                                        )
                                        ProjectJournal.log(
                                            context,
                                            level = if (result.isSuccess) "INFO" else "WARN",
                                            component = "Mod library",
                                            event = "Archived version installed",
                                            details = "sha256=${artifact.sha256}; build=${target.name}; result=${message}",
                                            error = result.exceptionOrNull()
                                        )
                                        refreshArtifacts()
                                        busy = false
                                    }
                                }
                            ) { Text("Установить в выбранную сборку") }
                        }
                    }
                }
            }
        }
    }
}

private fun sourceLabel(source: String): String = when (source) {
    "download" -> "скачивание"
    "build" -> "импорт из сборки"
    "multiple" -> "несколько источников"
    else -> source
}

private fun formatBytes(bytes: Long): String = when {
    bytes >= 1024L * 1024L -> String.format(Locale.ROOT, "%.1f МБ", bytes / (1024.0 * 1024.0))
    bytes >= 1024L -> String.format(Locale.ROOT, "%.1f КБ", bytes / 1024.0)
    else -> "$bytes Б"
}
