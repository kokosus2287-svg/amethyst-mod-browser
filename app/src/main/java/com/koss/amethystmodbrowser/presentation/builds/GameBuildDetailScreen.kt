package com.koss.amethystmodbrowser.presentation.builds

import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.documentfile.provider.DocumentFile
import com.koss.amethystmodbrowser.data.journal.ProjectJournal
import com.koss.amethystmodbrowser.integration.access.DiscoveredGameDirectory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

private data class ModJarInfo(val fileName: String, val displayName: String, val version: String?, val modId: String?)

@Composable
fun GameBuildDetailScreen(directory: DiscoveredGameDirectory, knownBuilds: List<androidx.documentfile.provider.DocumentFile>, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var mods by remember(directory.id) { mutableStateOf<List<ModJarInfo>>(emptyList()) }
    var worlds by remember(directory.id) { mutableStateOf<List<DocumentFile>>(emptyList()) }
    var loading by remember(directory.id) { mutableStateOf(true) }
    var exporting by remember { mutableStateOf(false) }
    var exportMessage by remember { mutableStateOf<String?>(null) }
    var showAllEvidence by remember { mutableStateOf(false) }
    var downloadingDependencies by remember { mutableStateOf(false) }
    var dependencyMessage by remember { mutableStateOf<String?>(null) }

    val exportPicker = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri != null) {
            exporting = true
            exportMessage = null
            scope.launch {
                val result = withContext(Dispatchers.IO) { runCatching { exportWorlds(context, worlds, uri) } }
                exporting = false
                exportMessage = result.fold({ "Экспортировано миров: $it" }, { "Ошибка экспорта: ${it.message}" })
                ProjectJournal.log(
                    context,
                    level = if (result.isSuccess) "INFO" else "ERROR",
                    component = "World export",
                    event = "World archive export",
                    details = "build=${directory.name}; worlds=${worlds.size}; result=$exportMessage",
                    error = result.exceptionOrNull()
                )
            }
        }
    }

    LaunchedEffect(directory.id) {
        loading = true
        val data = withContext(Dispatchers.IO) {
            val jarFiles = runCatching {
                directory.modsDirectory?.listFiles()
                    ?.filter { it.isFile && it.name?.endsWith(".jar", true) == true }
                    ?.sortedBy { it.name?.lowercase() }.orEmpty()
            }.getOrDefault(emptyList())
            val parsedMods = jarFiles.map { file ->
                runCatching { inspectModJar(context, file) }
                    .getOrElse { ModJarInfo(file.name.orEmpty(), file.name.orEmpty(), null, null) }
            }
            val saves = directory.directory.findFile("saves")?.takeIf { it.isDirectory }
            val foundWorlds = runCatching {
                saves?.listFiles()?.filter { it.isDirectory }?.sortedBy { it.name?.lowercase() }.orEmpty()
            }.getOrDefault(emptyList())
            parsedMods to foundWorlds
        }
        mods = data.first
        worlds = data.second
        loading = false
        ProjectJournal.log(context, component = "Build details", event = "Build contents loaded",
            details = "build=${directory.name}; mods=${mods.size}; worlds=${worlds.size}")
    }

    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            OutlinedButton(onClick = onBack) { Text("← Сборки") }
            Text(directory.name, style = MaterialTheme.typography.titleLarge)
        }
        Text("Minecraft: ${directory.minecraftVersion ?: "не определена"} • ${directory.loader?.name?.lowercase() ?: "загрузчик неизвестен"}")
        if (directory.evidence.isNotBlank()) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(onClick = { showAllEvidence = !showAllEvidence }) {
                    Text(if (showAllEvidence) "Скрыть технические сведения" else "Показать технические сведения")
                }
                if (showAllEvidence) {
                    Text(directory.evidence, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        if (loading) CircularProgressIndicator()
        else LazyColumn(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item {
                Text("Моды (${mods.size})", style = MaterialTheme.typography.titleMedium)
                if (directory.modsDirectory == null) Text("Папка mods ещё не создана.")
                else if (mods.isEmpty()) Text("JAR-моды не найдены.")
            }
            item {
                Button(
                    enabled = mods.isNotEmpty() && !downloadingDependencies,
                    onClick = {
                        downloadingDependencies = true
                        dependencyMessage = null
                        scope.launch {
                            val result = withContext(Dispatchers.IO) {
                                com.koss.amethystmodbrowser.integration.download.ModrinthDependencyInstaller(context)
                                    .installForBuild(
                                        build = directory.directory,
                                        minecraftVersion = directory.minecraftVersion,
                                        loader = directory.loader,
                                        knownBuilds = knownBuilds,
                                        installer = com.koss.amethystmodbrowser.integration.download.ModDownloadInstaller(context)
                                    )
                            }
                            downloadingDependencies = false
                            dependencyMessage = result.fold(
                                { report ->
                                    "Скачано: ${report.downloaded}; взято локально: ${report.reused}; уже установлено: ${report.alreadyPresent}; не распознано: ${report.unsupported}." +
                                        if (report.warnings.isNotEmpty()) " Замечания: ${report.warnings.take(3).joinToString(" | ")}" else ""
                                },
                                { "Не удалось скачать зависимости: ${it.message}" }
                            )
                            ProjectJournal.log(
                                context,
                                level = if (result.isSuccess) "INFO" else "ERROR",
                                component = "Mod dependencies",
                                event = "Build dependency download",
                                details = "build=${directory.name}; result=$dependencyMessage",
                                error = result.exceptionOrNull()
                            )
                        }
                    }
                ) {
                    Text(if (downloadingDependencies) "Поиск и установка зависимостей…" else "Скачать зависимости")
                }
                dependencyMessage?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            }
            items(mods, key = { it.fileName }) { mod ->
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(mod.displayName, style = MaterialTheme.typography.titleSmall)
                        Text(listOfNotNull(mod.version, mod.modId, mod.fileName).distinct().joinToString(" • "),
                            style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            item {
                Text("Миры (${worlds.size})", style = MaterialTheme.typography.titleMedium)
                if (worlds.isEmpty()) Text("Миры в папке saves не найдены.")
            }
            items(worlds, key = { it.uri.toString() }) { world ->
                Card(Modifier.fillMaxWidth()) { Text(world.name ?: "Мир без имени", Modifier.padding(12.dp)) }
            }
        }
        Button(enabled = worlds.isNotEmpty() && !exporting && !loading,
            onClick = { exportPicker.launch("${safeName(directory.name)}-worlds.zip") }) {
            Text(if (exporting) "Экспорт..." else "Экспортировать миры (ZIP)")
        }
        exportMessage?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
    }
}

private fun inspectModJar(context: Context, file: DocumentFile): ModJarInfo {
    val fileName = file.name ?: "mod.jar"
    var name: String? = null
    var version: String? = null
    var id: String? = null
    context.contentResolver.openInputStream(file.uri)?.use { input ->
        ZipInputStream(BufferedInputStream(input)).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                val path = entry.name
                if (!entry.isDirectory && path in setOf("fabric.mod.json", "quilt.mod.json",
                        "META-INF/mods.toml", "META-INF/neoforge.mods.toml")) {
                    val text = zip.readLimited(256 * 1024).toString(Charsets.UTF_8)
                    if (path.endsWith(".json")) {
                        val json = runCatching { JSONObject(text) }.getOrNull()
                        id = id ?: json?.optString("id")?.takeIf { it.isNotBlank() }
                        name = name ?: json?.optString("name")?.takeIf { it.isNotBlank() }
                        version = version ?: json?.optString("version")?.takeIf { it.isNotBlank() && it != "\${version}" }
                    } else {
                        id = id ?: Regex("""(?m)^modId\s*=\s*"([^"]+)"""").find(text)?.groupValues?.getOrNull(1)
                        name = name ?: Regex("""(?m)^displayName\s*=\s*"([^"]+)"""").find(text)?.groupValues?.getOrNull(1)
                        version = version ?: Regex("""(?m)^version\s*=\s*"([^"]+)"""").find(text)?.groupValues?.getOrNull(1)
                    }
                }
                zip.closeEntry()
                if (id != null && name != null && version != null) break
            }
        }
    }
    return ModJarInfo(fileName, name ?: fileName.removeSuffix(".jar"), version, id)
}

private fun ZipInputStream.readLimited(limit: Int): ByteArray {
    val out = java.io.ByteArrayOutputStream()
    val buffer = ByteArray(4096)
    while (true) {
        val count = read(buffer)
        if (count < 0 || out.size() + count > limit) break
        out.write(buffer, 0, count)
    }
    return out.toByteArray()
}

private fun exportWorlds(context: Context, worlds: List<DocumentFile>, uri: Uri): Int {
    val output = context.contentResolver.openOutputStream(uri, "w") ?: error("Не удалось создать ZIP")
    var count = 0
    output.use { stream ->
        ZipOutputStream(BufferedOutputStream(stream)).use { zip ->
            worlds.forEach { world ->
                addFolderToZip(context, zip, world, safeName(world.name ?: "world"))
                count++
            }
        }
    }
    return count
}

private fun addFolderToZip(context: Context, zip: ZipOutputStream, folder: DocumentFile, path: String) {
    val children = folder.listFiles()
    if (children.isEmpty()) {
        zip.putNextEntry(ZipEntry("$path/"))
        zip.closeEntry()
        return
    }
    children.forEach { child ->
        val childPath = "$path/${safeName(child.name ?: "entry")}"
        if (child.isDirectory) addFolderToZip(context, zip, child, childPath)
        else if (child.isFile) {
            zip.putNextEntry(ZipEntry(childPath))
            context.contentResolver.openInputStream(child.uri)?.use { input ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    zip.write(buffer, 0, n)
                }
            } ?: error("Не удалось прочитать ${child.name}")
            zip.closeEntry()
        }
    }
}

private fun safeName(value: String): String =
    value.replace('/', '_').replace('\\', '_')
        .replace(Regex("""[\u0000-\u001F:*?"<>|]"""), "_").trim().ifBlank { "unnamed" }
