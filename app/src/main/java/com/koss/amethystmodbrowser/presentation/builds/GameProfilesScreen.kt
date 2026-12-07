package com.koss.amethystmodbrowser.presentation.builds

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.koss.amethystmodbrowser.integration.access.SafGameDirectoryScanner
import com.koss.amethystmodbrowser.data.journal.ProjectJournal
import com.koss.amethystmodbrowser.presentation.GameProfilesSession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val PREFS_NAME = "launcher_access_diagnostics"
private const val TREE_URI_KEY = "last_tree_uri"
private const val SELECTED_IDS_KEY = "selected_game_directory_ids"

@Composable
fun GameProfilesScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs = remember(context) { context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE) }
    var busy by remember { mutableStateOf(false) }
    var openedBuild by remember { mutableStateOf<com.koss.amethystmodbrowser.integration.access.DiscoveredGameDirectory?>(null) }

    BackHandler(enabled = openedBuild != null) {
        openedBuild = null
    }

    if (openedBuild != null) {
        GameBuildDetailScreen(directory = openedBuild!!, knownBuilds = GameProfilesSession.directories.map { it.directory }, onBack = { openedBuild = null })
    } else {
        fun scan(uri: Uri) {
            busy = true
            scope.launch {
                val result = withContext(Dispatchers.IO) {
                    runCatching { SafGameDirectoryScanner.scan(context, uri) }
                }
                val previouslySelected = GameProfilesSession.selectedIds
                GameProfilesSession.directories = result.getOrElse { emptyList() }
                val validIds = GameProfilesSession.directories.map { it.id }.toSet()
                GameProfilesSession.selectedIds = GameProfilesSession.directories
                    .filter { it.id in previouslySelected || it.directory.uri.toString() in previouslySelected }
                    .map { it.id }
                    .filter { it in validIds }
                    .toSet()
                prefs.edit().putStringSet(SELECTED_IDS_KEY, GameProfilesSession.selectedIds).apply()
                GameProfilesSession.scanMessage = result.fold(
                    onSuccess = { "Сканирование завершено. Найдено сборок: ${it.size}." },
                    onFailure = { "Ошибка сканирования: ${it.message}" }
                )
                result.exceptionOrNull()?.let { error ->
                    ProjectJournal.log(
                        context, "ERROR", "Game scanner", "Scan failed",
                        "rootUri=$uri; message=${error.message}", error
                    )
                }
                busy = false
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
                prefs.edit().putString(TREE_URI_KEY, uri.toString()).apply()
                ProjectJournal.log(context, component = "Folder access", event = "SAF tree selected", details = "uri=$uri; returnedFlags=$flags; persistableFlags=$accessFlags")
                scan(uri)
            } else {
                GameProfilesSession.scanMessage = "Выбор папки отменён."
            }
        }

        LaunchedEffect(Unit) {
            val saved = prefs.getString(TREE_URI_KEY, null)?.let(Uri::parse)
            if (GameProfilesSession.treeUri == null) GameProfilesSession.treeUri = saved
            if (GameProfilesSession.selectedIds.isEmpty()) {
                GameProfilesSession.selectedIds = prefs.getStringSet(SELECTED_IDS_KEY, emptySet())?.toSet().orEmpty()
            }
            if (GameProfilesSession.directories.isEmpty() && GameProfilesSession.treeUri != null) {
                scan(GameProfilesSession.treeUri!!)
            }
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Text("Сборки", style = MaterialTheme.typography.headlineSmall)
                Text(
                    "Выбери общую папку Amethyst. Сканер найдёт профили и пользовательские gameDir, в том числе расположенные вне .minecraft.",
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
                    }) {
                        Text(if (GameProfilesSession.treeUri == null) "Выбрать папку Amethyst" else "Изменить папку")
                    }
                    OutlinedButton(
                        enabled = GameProfilesSession.treeUri != null && !busy,
                        onClick = { GameProfilesSession.treeUri?.let(::scan) }
                    ) { Text("Обновить") }
                }
                Text(GameProfilesSession.scanMessage, style = MaterialTheme.typography.bodySmall)
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                Text(
                    "Отмечено сборок: ${GameProfilesSession.selectedIds.size}",
                    style = MaterialTheme.typography.titleSmall
                )
            }
            if (GameProfilesSession.directories.isEmpty()) {
                item {
                    Card(Modifier.fillMaxWidth()) {
                        Text(
                            "Сборки пока не найдены. Проверь доступ к папке Amethyst и запусти сканирование ещё раз.",
                            modifier = Modifier.padding(16.dp)
                        )
                    }
                }
            }
            items(GameProfilesSession.directories, key = { it.id }) { directory ->
                Card(Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(
                                checked = directory.id in GameProfilesSession.selectedIds,
                                onCheckedChange = { checked ->
                                    GameProfilesSession.selectedIds =
                                        if (checked) GameProfilesSession.selectedIds + directory.id
                                        else GameProfilesSession.selectedIds - directory.id
                                    prefs.edit().putStringSet(SELECTED_IDS_KEY, GameProfilesSession.selectedIds).apply()
                                }
                            )
                            Spacer(Modifier.width(8.dp))
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Text(directory.name, style = MaterialTheme.typography.titleMedium)
                                Text(
                                    "Minecraft: ${directory.minecraftVersion ?: "не определена"}",
                                    style = MaterialTheme.typography.bodySmall
                                )
                                Text(
                                    "Загрузчик: ${directory.loader?.name?.lowercase() ?: "не определён"}",
                                    style = MaterialTheme.typography.bodySmall
                                )
                                Text(
                                    if (directory.modsDirectory == null) "Папка mods не найдена"
                                    else "Папка mods найдена",
                                    style = MaterialTheme.typography.labelSmall
                                )
                            }
                        }
                        OutlinedButton(
                            onClick = { openedBuild = directory },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Открыть сборку")
                        }
                    }
                }
            }
        }
    }
}
