package com.koss.amethystmodbrowser.presentation.builds

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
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

private data class ModJarInfo(
    val fileName: String,
    val displayName: String,
    val version: String?,
    val modId: String?,
    val icon: Bitmap?
)

private data class WorldInfo(val directory: DocumentFile, val icon: Bitmap?)

@Composable
fun GameBuildDetailScreen(directory: DiscoveredGameDirectory, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var mods by remember(directory.id) { mutableStateOf<List<ModJarInfo>>(emptyList()) }
    var worlds by remember(directory.id) { mutableStateOf<List<WorldInfo>>(emptyList()) }
    var loading by remember(directory.id) { mutableStateOf(true) }
    var exporting by remember { mutableStateOf(false) }
    var exportMessage by remember { mutableStateOf<String?>(null) }
    var showTechnicalDetails by remember { mutableStateOf(false) }
    var pendingWorld by remember { mutableStateOf<WorldInfo?>(null) }

    val exportPicker = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri != null) {
            exporting = true
            exportMessage = null
            scope.launch {
                val result = withContext(Dispatchers.IO) {
                    runCatching { exportWorlds(context, worlds.map { it.directory }, uri) }
                }
                exporting = false
                exportMessage = result.fold({ "Экспортировано миров: $it" }, { "Ошибка экспорта: ${it.message}" })
                logExport(context, directory.name, "all", result, exportMessage.orEmpty())
            }
        }
    }

    val singleWorldExportPicker = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        val world = pendingWorld
        pendingWorld = null
        if (uri != null && world != null) {
            exporting = true
            exportMessage = null
            scope.launch {
                val result = withContext(Dispatchers.IO) {
                    runCatching { exportSingleWorld(context, world.directory, uri) }
                }
                exporting = false
                exportMessage = result.fold(
                    { "Мир «${world.directory.name}» экспортирован." },
                    { "Ошибка экспорта мира: ${it.message}" }
                )
                logExport(context, directory.name, world.directory.name ?: "world", result, exportMessage.orEmpty())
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
                    .getOrElse { ModJarInfo(file.name.orEmpty(), file.name.orEmpty(), null, null, null) }
            }
            val saves = directory.directory.findFile("saves")?.takeIf { it.isDirectory }
            val foundWorlds = runCatching {
                saves?.listFiles()?.filter { it.isDirectory }?.sortedBy { it.name?.lowercase() }.orEmpty()
                    .map { world -> WorldInfo(world, readBitmap(context, world.findFile("icon.png"))) }
            }.getOrDefault(emptyList())
            parsedMods to foundWorlds
        }
        mods = data.first
        worlds = data.second
        loading = false
        ProjectJournal.log(
            context, component = "Build details", event = "Build contents loaded",
            details = "build=${directory.name}; mods=${mods.size}; worlds=${worlds.size}; modIcons=${mods.count { it.icon != null }}; worldIcons=${worlds.count { it.icon != null }}"
        )
    }

    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            OutlinedButton(onClick = onBack) { Text("← Сборки") }
            Spacer(Modifier.width(10.dp))
            Text(directory.name, style = MaterialTheme.typography.titleLarge)
        }
        Text("Minecraft: ${directory.minecraftVersion ?: "не определена"} • ${directory.loader?.name?.lowercase() ?: "загрузчик неизвестен"}")
        if (directory.evidence.isNotBlank()) {
            TextButton(onClick = { showTechnicalDetails = !showTechnicalDetails }) {
                Text(if (showTechnicalDetails) "Скрыть технические сведения" else "Показать технические сведения")
            }
            if (showTechnicalDetails) Text(directory.evidence, style = MaterialTheme.typography.bodySmall)
        }
        if (loading) {
            CircularProgressIndicator()
        } else {
            LazyColumn(
                Modifier.weight(1f).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                item {
                    Text("Моды (${mods.size})", style = MaterialTheme.typography.titleMedium)
                    if (directory.modsDirectory == null) Text("Папка mods ещё не создана.")
                    else if (mods.isEmpty()) Text("JAR-моды не найдены.")
                }
                items(mods, key = { it.fileName }) { mod ->
                    Card(Modifier.fillMaxWidth()) {
                        Row(
                            Modifier.fillMaxWidth().padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (mod.icon != null) {
                                Image(mod.icon.asImageBitmap(), contentDescription = "Иконка ${mod.displayName}", modifier = Modifier.size(48.dp))
                            } else {
                                Text("📦", modifier = Modifier.padding(8.dp), style = MaterialTheme.typography.headlineSmall)
                            }
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(mod.displayName, style = MaterialTheme.typography.titleSmall)
                                Text(listOfNotNull(mod.version, mod.modId, mod.fileName).distinct().joinToString(" • "), style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
                item {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Миры (${worlds.size})", style = MaterialTheme.typography.titleMedium)
                        Spacer(Modifier.weight(1f))
                        TextButton(
                            enabled = worlds.isNotEmpty() && !exporting,
                            onClick = { exportPicker.launch("${safeName(directory.name)}-worlds.zip") }
                        ) { Text("Экспортировать все") }
                    }
                    if (worlds.isEmpty()) Text("Миры в папке saves не найдены.")
                }
                items(worlds, key = { it.directory.uri.toString() }) { world ->
                    Card(Modifier.fillMaxWidth()) {
                        Row(
                            Modifier.fillMaxWidth().padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (world.icon != null) {
                                Image(world.icon.asImageBitmap(), contentDescription = "Иконка мира", modifier = Modifier.size(56.dp))
                            } else {
                                Text("🌍", modifier = Modifier.padding(8.dp), style = MaterialTheme.typography.headlineSmall)
                            }
                            Spacer(Modifier.width(10.dp))
                            Text(world.directory.name ?: "Мир без имени", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                            OutlinedButton(
                                enabled = !exporting,
                                onClick = {
                                    pendingWorld = world
                                    singleWorldExportPicker.launch("${safeName(world.directory.name ?: "world")}.zip")
                                }
                            ) { Text("Экспорт") }
                        }
                    }
                }
            }
        }
        if (exporting) LinearProgressIndicator(Modifier.fillMaxWidth())
        exportMessage?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
    }
}

private fun inspectModJar(context: Context, file: DocumentFile): ModJarInfo {
    val fileName = file.name ?: "mod.jar"
    var name: String? = null
    var version: String? = null
    var id: String? = null
    var iconPath: String? = null
    context.contentResolver.openInputStream(file.uri)?.use { input ->
        ZipInputStream(BufferedInputStream(input)).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                val path = entry.name
                if (!entry.isDirectory && path in setOf("fabric.mod.json", "quilt.mod.json", "META-INF/mods.toml", "META-INF/neoforge.mods.toml")) {
                    val metadata = zip.readLimited(256 * 1024).toString(Charsets.UTF_8)
                    if (path.endsWith(".json")) {
                        val json = runCatching { JSONObject(metadata) }.getOrNull()
                        val quilt = json?.optJSONObject("quilt_loader")
                        id = id ?: json?.optString("id")?.takeIf { it.isNotBlank() }
                            ?: quilt?.optString("id")?.takeIf { it.isNotBlank() }
                        name = name ?: json?.optString("name")?.takeIf { it.isNotBlank() }
                            ?: quilt?.optString("metadata")?.let { runCatching { JSONObject(it).optString("name") }.getOrNull() }
                        version = version ?: json?.optString("version")?.takeIf { it.isNotBlank() && it != "${version}" }
                            ?: quilt?.optString("version")?.takeIf { it.isNotBlank() }
                        iconPath = iconPath ?: json?.optString("icon")?.takeIf { it.isNotBlank() }
                            ?: quilt?.optString("icon")?.takeIf { it.isNotBlank() }
                    } else {
                        id = id ?: Regex("""(?m)^modId\s*=\s*"([^"]+)"""").find(metadata)?.groupValues?.getOrNull(1)
                        name = name ?: Regex("""(?m)^displayName\s*=\s*"([^"]+)"""").find(metadata)?.groupValues?.getOrNull(1)
                        version = version ?: Regex("""(?m)^version\s*=\s*"([^"]+)"""").find(metadata)?.groupValues?.getOrNull(1)
                        iconPath = iconPath ?: Regex("""(?m)^logoFile\s*=\s*"([^"]+)"""").find(metadata)?.groupValues?.getOrNull(1)
                    }
                }
                zip.closeEntry()
            }
        }
    }
    val icon = iconPath?.let { readJarIcon(context, file, it) }
        ?: readJarIcon(context, file, "icon.png")
        ?: readJarIcon(context, file, "logo.png")
    return ModJarInfo(fileName, name ?: fileName.removeSuffix(".jar"), version, id, icon)
}

private fun readJarIcon(context: Context, file: DocumentFile, iconPath: String): Bitmap? =
    runCatching {
        context.contentResolver.openInputStream(file.uri)?.use { input ->
            ZipInputStream(BufferedInputStream(input)).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    if (!entry.isDirectory && entry.name == iconPath) {
                        val bytes = zip.readLimited(1024 * 1024)
                        return@runCatching BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                    }
                    zip.closeEntry()
                }
                null
            }
        }
    }.getOrNull()

private fun readBitmap(context: Context, file: DocumentFile?): Bitmap? = runCatching {
    if (file == null || !file.isFile) return@runCatching null
    context.contentResolver.openInputStream(file.uri)?.use { input ->
        val bytes = input.readBytes()
        if (bytes.size > 2 * 1024 * 1024) null else BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
    }
}.getOrNull()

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

private fun exportSingleWorld(context: Context, world: DocumentFile, uri: Uri) {
    val output = context.contentResolver.openOutputStream(uri, "w") ?: error("Не удалось создать ZIP")
    output.use { stream ->
        ZipOutputStream(BufferedOutputStream(stream)).use { zip ->
            addFolderToZip(context, zip, world, safeName(world.name ?: "world"))
        }
    }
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

private fun logExport(context: Context, build: String, world: String, result: Result<*>, message: String) {
    ProjectJournal.log(
        context,
        level = if (result.isSuccess) "INFO" else "ERROR",
        component = "World export",
        event = "World archive export",
        details = "build=$build; world=$world; result=$message",
        error = result.exceptionOrNull()
    )
}

private fun safeName(value: String): String =
    value.replace('/', '_').replace('\\', '_')
        .replace(Regex("""[\u0000-\u001F:*?"<>|]"""), "_").trim().ifBlank { "unnamed" }
