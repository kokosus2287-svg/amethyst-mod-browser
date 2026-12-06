package com.koss.amethystmodbrowser.presentation.diagnostics

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.documentfile.provider.DocumentFile
import com.koss.amethystmodbrowser.integration.access.AccessPathProbe
import com.koss.amethystmodbrowser.data.journal.ProjectJournal
import com.koss.amethystmodbrowser.integration.access.LauncherCandidate
import com.koss.amethystmodbrowser.integration.access.LauncherDiscovery
import com.koss.amethystmodbrowser.integration.shizuku.ShizukuProbeBridge
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import rikka.shizuku.Shizuku
import java.io.IOException
import java.util.UUID

private const val PREFS_NAME = "launcher_access_diagnostics"
private const val PREF_TREE_URI = "last_tree_uri"
private const val PREF_DOCUMENT_URI = "last_open_document_uri"
private const val SHIZUKU_REQUEST_CODE = 7412

private val JAR_MIME_TYPES = arrayOf(
    "application/java-archive",
    "application/x-java-archive",
    "application/octet-stream",
    "application/zip"
)

@Composable
fun LauncherAccessDiagnosticsScreen(
    activity: ComponentActivity,
    incomingShareMessage: String?
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val preferences = remember(context) {
        context.getSharedPreferences(PREFS_NAME, Activity.MODE_PRIVATE)
    }

    val launchers = remember(context) { LauncherDiscovery.findLauncherCandidates(context) }
    var selectedPackage by remember {
        mutableStateOf(launchers.firstOrNull()?.packageName.orEmpty())
    }
    val selectedLauncher = launchers.firstOrNull { it.packageName == selectedPackage }
    var targetPath by remember {
        mutableStateOf(selectedLauncher?.externalFilesDirectory?.absolutePath.orEmpty())
    }

    LaunchedEffect(selectedPackage) {
        targetPath = selectedLauncher?.externalFilesDirectory?.absolutePath.orEmpty()
    }

    var providerReport by remember {
        mutableStateOf(discoverProviderReport(context))
    }
    var treeUri by remember {
        mutableStateOf(preferences.getString(PREF_TREE_URI, null)?.let(Uri::parse))
    }
    var documentUri by remember {
        mutableStateOf(preferences.getString(PREF_DOCUMENT_URI, null)?.let(Uri::parse))
    }
    var treeReport by remember { mutableStateOf("Папка ещё не выбрана") }
    var documentReport by remember { mutableStateOf("Файл ещё не выбран") }
    var createDocumentReport by remember { mutableStateOf("Тест создания файла ещё не запускался") }
    var directPathReport by remember { mutableStateOf("Тест обычного доступа ещё не запускался") }
    var directWriteReport by remember { mutableStateOf("Проверка записи ещё не запускалась") }
    var shizukuReport by remember { mutableStateOf("Shizuku ещё не проверялся") }
    var shizukuConnected by remember { mutableStateOf(false) }
    var shareReport by remember { mutableStateOf(incomingShareMessage ?: "Пока ничего не получено через Share") }
    var isBusy by remember { mutableStateOf(false) }

    val treePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val data = result.data
        val uri = if (result.resultCode == Activity.RESULT_OK) data?.data else null
        if (uri == null) {
            treeReport = "Выбор папки отменён или системный picker не вернул URI"
        } else {
            val returnedFlags = data?.flags ?: 0
            val accessFlags = returnedFlags and (
                Intent.FLAG_GRANT_READ_URI_PERMISSION or
                    Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            val persisted = runCatching {
                if (accessFlags != 0) {
                    context.contentResolver.takePersistableUriPermission(uri, accessFlags)
                    true
                } else {
                    false
                }
            }.getOrDefault(false)
            treeUri = uri
            preferences.edit().putString(PREF_TREE_URI, uri.toString()).apply()
            ProjectJournal.log(context, component = "Folder access", event = "SAF tree selected", details = "uri=$uri; flags=$accessFlags; persistable=$persisted")
            scope.launch {
                isBusy = true
                treeReport = withContext(Dispatchers.IO) {
                    inspectTree(context, uri, persisted)
                }
                isBusy = false
            }
        }
    }

    val openDocumentPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val data = result.data
        val uri = if (result.resultCode == Activity.RESULT_OK) data?.data else null
        if (uri == null) {
            documentReport = "ACTION_OPEN_DOCUMENT отменён"
        } else {
            val returnedFlags = data?.flags ?: 0
            val accessFlags = returnedFlags and (
                Intent.FLAG_GRANT_READ_URI_PERMISSION or
                    Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            val persisted = runCatching {
                if (accessFlags != 0) {
                    context.contentResolver.takePersistableUriPermission(uri, accessFlags)
                    true
                } else {
                    false
                }
            }.getOrDefault(false)
            documentUri = uri
            ProjectJournal.log(context, component = "Folder access", event = "OPEN_DOCUMENT selected", details = "uri=$uri; flags=$accessFlags; persistable=$persisted")
            if (persisted) {
                preferences.edit().putString(PREF_DOCUMENT_URI, uri.toString()).apply()
            }
            scope.launch {
                isBusy = true
                documentReport = withContext(Dispatchers.IO) {
                    inspectSingleDocument(context, uri, "ACTION_OPEN_DOCUMENT", persisted)
                }
                isBusy = false
            }
        }
    }

    val getContentPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val uri = if (result.resultCode == Activity.RESULT_OK) result.data?.data else null
        if (uri == null) {
            documentReport = "ACTION_GET_CONTENT отменён"
            ProjectJournal.log(context, "WARN", "Folder access", "GET_CONTENT cancelled")
        } else {
            ProjectJournal.log(context, component = "Folder access", event = "GET_CONTENT selected", details = "uri=$uri")
            scope.launch {
                isBusy = true
                documentReport = withContext(Dispatchers.IO) {
                    inspectSingleDocument(context, uri, "ACTION_GET_CONTENT", false)
                }
                isBusy = false
            }
        }
    }

    val createDocumentPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val uri = if (result.resultCode == Activity.RESULT_OK) result.data?.data else null
        if (uri == null) {
            createDocumentReport = "ACTION_CREATE_DOCUMENT отменён"
            ProjectJournal.log(context, "WARN", "Folder access", "CREATE_DOCUMENT cancelled")
        } else {
            ProjectJournal.log(context, component = "Folder access", event = "CREATE_DOCUMENT returned URI", details = "uri=$uri")
            scope.launch {
                isBusy = true
                createDocumentReport = withContext(Dispatchers.IO) {
                    testCreatedDocument(context, uri)
                }
                isBusy = false
            }
        }
    }

    val allFilesAccessLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        directPathReport = "Возврат из настроек. Запусти обычный тест пути ещё раз."
    }

    val shizukuBridge = remember(context) { ShizukuProbeBridge(context) }
    DisposableEffect(shizukuBridge) {
        shizukuBridge.onConnectionChanged = { connected ->
            ProjectJournal.log(context, level = if (connected) "INFO" else "WARN", component = "Shizuku", event = if (connected) "UserService connected" else "UserService disconnected")
            shizukuConnected = connected
            shizukuReport = if (connected) {
                "Shizuku UserService подключён"
            } else {
                "Соединение с Shizuku UserService потеряно"
            }
        }
        onDispose {
            shizukuBridge.close()
        }
    }

    val shizukuPermissionListener = remember {
        Shizuku.OnRequestPermissionResultListener { requestCode, grantResult ->
            if (requestCode == SHIZUKU_REQUEST_CODE) {
                shizukuReport = if (grantResult == android.content.pm.PackageManager.PERMISSION_GRANTED) {
                    "Разрешение Shizuku выдано. Нажми «Подключить ADB»."
                } else {
                    "Разрешение Shizuku отклонено"
                }
            }
        }
    }
    DisposableEffect(shizukuPermissionListener) {
        Shizuku.addRequestPermissionResultListener(shizukuPermissionListener)
        onDispose {
            Shizuku.removeRequestPermissionResultListener(shizukuPermissionListener)
        }
    }

    LaunchedEffect(incomingShareMessage) {
        if (!incomingShareMessage.isNullOrBlank()) {
            shareReport = incomingShareMessage
        }
    }

    val persistedTreeGrant = treeUri?.let { uri ->
        context.contentResolver.persistedUriPermissions.any { it.uri == uri }
    } == true
    val persistedDocumentGrant = documentUri?.let { uri ->
        context.contentResolver.persistedUriPermissions.any { it.uri == uri }
    } == true
    val allFilesAccessGranted = Build.VERSION.SDK_INT < Build.VERSION_CODES.R ||
        Environment.isExternalStorageManager()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            "Диагностика доступа к Amethyst",
            style = MaterialTheme.typography.headlineSmall
        )
        Text(
            "Здесь остались диагностика способов доступа и тесты. Каталог Modrinth и базовая установка модов доступны на вкладке «Обзор». Тесты записи создают временный файл и пытаются сразу удалить его.",
            style = MaterialTheme.typography.bodyMedium
        )
        if (isBusy) {
            Text("Выполняется проверка…", color = MaterialTheme.colorScheme.primary)
        }

        DiagnosticCard("1. Обнаружение Amethyst и Offline") {
            if (launchers.isEmpty()) {
                Text("Не найдено приложение с названием или package name Amethyst/Pojav. Можно ввести путь вручную ниже.")
            } else {
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    launchers.forEach { candidate ->
                        val label = if (candidate.packageName == selectedPackage) {
                            "✓ ${candidate.label}"
                        } else {
                            candidate.label
                        }
                        OutlinedButton(onClick = { selectedPackage = candidate.packageName }) {
                            Text(label)
                        }
                    }
                }
                launchers.forEach { candidate ->
                    Text(
                        "${candidate.label}: ${candidate.packageName}",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
            OutlinedTextField(
                value = targetPath,
                onValueChange = { targetPath = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Путь к папке Amethyst files") },
                singleLine = true
            )
            Text(
                "Автопуть строится как Android/data/<package>/files. Это только проверяемый кандидат; реальный путь и доступ нужно подтвердить на устройстве.",
                style = MaterialTheme.typography.bodySmall
            )
            val handlers = selectedLauncher?.let {
                remember(it.packageName) {
                    LauncherDiscovery.findJarHandoffHandlers(context, it.packageName)
                }.orEmpty()
            }.orEmpty()
            Text(
                if (selectedLauncher == null) {
                    "Внешний импорт в лаунчер: сначала выбери найденный лаунчер."
                } else if (handlers.isEmpty()) {
                    "Внешний ACTION_SEND/ACTION_VIEW для .jar не обнаружен. Это не исключает внутренний SAF-picker Amethyst."
                } else {
                    "Внешние обработчики .jar: ${handlers.joinToString()}"
                },
                style = MaterialTheme.typography.bodySmall
            )
        }

        DiagnosticCard("2. Amethyst DocumentsProvider") {
            Button(onClick = { providerReport = discoverProviderReport(context) }) {
                Text("Обновить список провайдеров")
            }
            Text(providerReport, style = MaterialTheme.typography.bodySmall)
            Text(
                "Обнаружение в списке не означает прямой доступ приложения к провайдеру. MANAGE_DOCUMENTS предназначен для системы; доступ стороннее приложение получает только после выбора документа/папки через SAF.",
                style = MaterialTheme.typography.bodySmall
            )
        }

        DiagnosticCard("3. SAF — выбор папки (ACTION_OPEN_DOCUMENT_TREE)") {
            Button(
                onClick = {
                    val intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
                        addFlags(
                            Intent.FLAG_GRANT_READ_URI_PERMISSION or
                                Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                                Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or
                                Intent.FLAG_GRANT_PREFIX_URI_PERMISSION
                        )
                    }
                    runCatching { treePicker.launch(intent) }
                        .onFailure { treeReport = "Не удалось открыть picker: ${it.message}" }
                }
            ) {
                Text("Выбрать папку через SAF")
            }
            Text(treeReport, style = MaterialTheme.typography.bodySmall)
            Text(
                "Сохранённое разрешение после перезапуска: ${if (persistedTreeGrant) "да" else "нет"}",
                style = MaterialTheme.typography.bodySmall
            )
            Button(
                enabled = treeUri != null && !isBusy,
                onClick = {
                    val uri = treeUri ?: return@Button
                    scope.launch {
                        isBusy = true
                        treeReport = withContext(Dispatchers.IO) {
                            testDocumentTreeWrite(context, uri)
                        }
                        isBusy = false
                    }
                }
            ) {
                Text("Проверить чтение/запись временного файла")
            }
        }

        DiagnosticCard("4. SAF — отдельный файл и staging") {
            Button(
                onClick = {
                    val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE)
                        type = "*/*"
                        putExtra(Intent.EXTRA_MIME_TYPES, JAR_MIME_TYPES)
                        addFlags(
                            Intent.FLAG_GRANT_READ_URI_PERMISSION or
                                Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
                        )
                    }
                    runCatching { openDocumentPicker.launch(intent) }
                        .onFailure { documentReport = "Не удалось открыть picker: ${it.message}" }
                }
            ) {
                Text("Выбрать .jar через ACTION_OPEN_DOCUMENT")
            }
            Button(
                onClick = {
                    val intent = Intent(Intent.ACTION_GET_CONTENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE)
                        type = "*/*"
                        putExtra(Intent.EXTRA_MIME_TYPES, JAR_MIME_TYPES)
                    }
                    runCatching { getContentPicker.launch(Intent.createChooser(intent, "Выбрать файл для теста")) }
                        .onFailure { documentReport = "Не удалось открыть picker: ${it.message}" }
                }
            ) {
                Text("Выбрать .jar через ACTION_GET_CONTENT")
            }
            Button(
                onClick = {
                    val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE)
                        type = "text/plain"
                        putExtra(Intent.EXTRA_TITLE, "amethyst-access-probe.txt")
                        addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    runCatching { createDocumentPicker.launch(intent) }
                        .onFailure { createDocumentReport = "Не удалось открыть picker: ${it.message}" }
                }
            ) {
                Text("Проверить создание файла (ACTION_CREATE_DOCUMENT)")
            }
            Text(documentReport, style = MaterialTheme.typography.bodySmall)
            Text(
                "Последний постоянный grant для файла: ${if (persistedDocumentGrant) "да" else "нет"}",
                style = MaterialTheme.typography.bodySmall
            )
            Text(createDocumentReport, style = MaterialTheme.typography.bodySmall)
            Text(
                "ACTION_GET_CONTENT проверяется сразу и не сохраняет постоянный grant. ACTION_OPEN_DOCUMENT отдельно проверяет persistable URI grant. Создание файла — отдельный тест записи через системный picker.",
                style = MaterialTheme.typography.bodySmall
            )
        }

        DiagnosticCard("5. Обычный доступ и MANAGE_EXTERNAL_STORAGE") {
            Text(
                "MANAGE_EXTERNAL_STORAGE: ${when {
                    Build.VERSION.SDK_INT < Build.VERSION_CODES.R -> "не требуется на этой версии Android"
                    allFilesAccessGranted -> "выдано"
                    else -> "не выдано"
                }}",
                style = MaterialTheme.typography.bodyMedium
            )
            Button(
                onClick = {
                    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
                        directPathReport = "На Android до 11 отдельное разрешение All files access не используется."
                    } else {
                        val intent = Intent(
                            Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                            Uri.parse("package:${context.packageName}")
                        )
                        runCatching { allFilesAccessLauncher.launch(intent) }
                            .onFailure { directPathReport = "Не удалось открыть настройки: ${it.message}" }
                    }
                }
            ) {
                Text("Открыть настройки All files access")
            }
            Button(
                enabled = targetPath.isNotBlank() && !isBusy,
                onClick = {
                    val path = targetPath
                    scope.launch {
                        isBusy = true
                        val snapshot = withContext(Dispatchers.IO) { AccessPathProbe.inspect(path) }
                        directPathReport = AccessPathProbe.format(snapshot)
                        ProjectJournal.log(context, level = if (snapshot.canRead && snapshot.listingSucceeded) "INFO" else "WARN", component = "Folder access", event = "Direct path inspected", details = "path=$path; result=$directPathReport")
                        isBusy = false
                    }
                }
            ) {
                Text("Проверить обычный доступ к пути")
            }
            Button(
                enabled = targetPath.isNotBlank() && !isBusy,
                onClick = {
                    val path = targetPath
                    scope.launch {
                        isBusy = true
                        val result = withContext(Dispatchers.IO) { AccessPathProbe.testWrite(path) }
                        directWriteReport = "${if (result.success) "PASS" else "FAIL"}: ${result.details}"
                        ProjectJournal.log(context, level = if (result.success) "INFO" else "ERROR", component = "Folder access", event = "Direct write probe", details = "path=$path; result=${result.details}")
                        isBusy = false
                    }
                }
            ) {
                Text("Проверить запись (временный файл)")
            }
            Text(directPathReport, style = MaterialTheme.typography.bodySmall)
            Text(directWriteReport, style = MaterialTheme.typography.bodySmall)
            Text(
                "Важно: All files access не гарантирует доступ к Android/data чужого приложения на Android 11+. Смотрим фактический результат на твоём устройстве, не считаем разрешение обходом ограничений.",
                style = MaterialTheme.typography.bodySmall
            )
        }

        DiagnosticCard("6. Shizuku — только ADB shell, без root") {
            Text(
                "Shizuku должен быть запущен через Wireless debugging. После перезагрузки Android ADB-режим Shizuku обычно требуется запускать снова.",
                style = MaterialTheme.typography.bodySmall
            )
            Button(
                onClick = {
                    try {
                        if (!Shizuku.pingBinder()) {
                            shizukuReport = "Binder не найден: установи и запусти Shizuku, затем повтори проверку."
                        } else if (Shizuku.isPreV11()) {
                            shizukuReport = "Версия Shizuku Server ниже API v11; UserService не поддерживается."
                        } else if (
                            Shizuku.checkSelfPermission() !=
                            android.content.pm.PackageManager.PERMISSION_GRANTED
                        ) {
                            Shizuku.requestPermission(SHIZUKU_REQUEST_CODE)
                            shizukuReport = "Запрошено разрешение Shizuku. Подтверди системный диалог."
                        } else {
                            val uid = Shizuku.getUid()
                            if (uid != 2000) {
                                shizukuReport =
                                    "UID Shizuku = $uid. Разрешён только ADB shell UID 2000. Root-режим отключён."
                            } else {
                                shizukuBridge.bind { requested, details ->
                                    shizukuReport = details
                                    if (!requested) shizukuConnected = false
                                }
                            }
                        }
                    } catch (error: Exception) {
                        shizukuReport = error.message ?: error.javaClass.simpleName
                    }
                }
            ) {
                Text("Проверить Shizuku / подключить ADB")
            }
            Text("Соединение: ${if (shizukuConnected) "подключено" else "нет"}")
            Button(
                enabled = shizukuConnected && targetPath.isNotBlank() && !isBusy,
                onClick = {
                    val path = targetPath
                    scope.launch {
                        isBusy = true
                        shizukuReport = withContext(Dispatchers.IO) {
                            shizukuBridge.inspect(path)
                        }
                        ProjectJournal.log(context, component = "Shizuku", event = "Path inspection", details = "path=$path; result=$shizukuReport")
                        isBusy = false
                    }
                }
            ) {
                Text("Проверить чтение/список через Shizuku")
            }
            Button(
                enabled = shizukuConnected && targetPath.isNotBlank() && !isBusy,
                onClick = {
                    val path = targetPath
                    scope.launch {
                        isBusy = true
                        shizukuReport = withContext(Dispatchers.IO) {
                            shizukuBridge.testWrite(path)
                        }
                        ProjectJournal.log(context, level = if (shizukuReport.startsWith("PASS")) "INFO" else "WARN", component = "Shizuku", event = "Write probe", details = "path=$path; result=$shizukuReport")
                        isBusy = false
                    }
                }
            ) {
                Text("Проверить запись через Shizuku")
            }
            Text(shizukuReport, style = MaterialTheme.typography.bodySmall)
            Text(
                "Shizuku здесь реализован через UserService, который выполняет только проверку пути и временный тестовый файл. Он не использует root, не ищет моды и не устанавливает их.",
                style = MaterialTheme.typography.bodySmall
            )
        }

        DiagnosticCard("7. Intent / Share — приём файла приложением") {
            Text(shareReport, style = MaterialTheme.typography.bodySmall)
            Text(
                "Отправь .jar из файлового менеджера через «Поделиться» → Amethyst Mod Browser. Файл копируется только во внутреннюю папку приложения files/integration-inbox; лаунчер и игровые папки не меняются.",
                style = MaterialTheme.typography.bodySmall
            )
        }

        Text(
            "Поиск и установка Modrinth находятся на вкладке «Обзор». CurseForge пока не подключён.",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.primary
        )
    }
}

@Composable
private fun DiagnosticCard(
    title: String,
    content: @Composable () -> Unit
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            HorizontalDivider()
            content()
        }
    }
}

private fun discoverProviderReport(context: android.content.Context): String {
    val providers = LauncherDiscovery.findDocumentsProviders(context)
    if (providers.isEmpty()) {
        return "DocumentsProvider не найден через PackageManager query. Проверь видимость приложений и повтори."
    }
    val relevant = providers.filter {
        it.label.contains("amethyst", ignoreCase = true) ||
            it.label.contains("pojav", ignoreCase = true) ||
            it.packageName.contains("amethyst", ignoreCase = true) ||
            it.packageName.contains("pojav", ignoreCase = true)
    }
    val shown = if (relevant.isNotEmpty()) relevant else providers.take(12)
    return buildString {
        appendLine(
            if (relevant.isEmpty()) {
                "Провайдеры найдены, но среди первых результатов нет очевидного Amethyst/Pojav:"
            } else {
                "Похожие на Amethyst/Pojav провайдеры:"
            }
        )
        shown.forEach { provider ->
            appendLine("• ${provider.label}")
            appendLine("  package: ${provider.packageName}")
            appendLine("  authority: ${provider.authority}")
            appendLine("  class: ${provider.providerClass}")
            appendLine("  read permission: ${provider.readPermission ?: "не задано"}")
            appendLine("  write permission: ${provider.writePermission ?: "не задано"}")
        }
        append("Всего найдено: ${providers.size}")
    }
}

private fun inspectTree(
    context: android.content.Context,
    uri: Uri,
    persisted: Boolean
): String {
    return runCatching {
        val root = DocumentFile.fromTreeUri(context, uri)
            ?: throw IOException("Не удалось открыть DocumentFile для выбранного URI")
        val children = root.listFiles().take(20)
        buildString {
            appendLine("URI: $uri")
            appendLine("Постоянный grant принят: $persisted")
            appendLine("canRead: ${root.canRead()}; canWrite: ${root.canWrite()}")
            appendLine("Детей прочитано: ${children.size}")
            children.forEach { appendLine("• ${it.name ?: it.uri}") }
        }.trim()
    }.getOrElse {
        "Ошибка чтения выбранной папки: ${it.message ?: it.javaClass.simpleName}"
    }
}

private fun testDocumentTreeWrite(context: android.content.Context, uri: Uri): String {
    var probe: DocumentFile? = null
    return try {
        val root = DocumentFile.fromTreeUri(context, uri)
            ?: throw IOException("Папка недоступна")
        probe = root.createFile(
            "text/plain",
            "amb-access-probe-${UUID.randomUUID()}.txt"
        ) ?: throw IOException("DocumentsProvider отказался создавать файл")
        val expected = "Amethyst Mod Browser SAF probe".toByteArray(Charsets.UTF_8)
        val output = context.contentResolver.openOutputStream(probe.uri, "wt")
            ?: throw IOException("Не удалось открыть поток записи")
        output.use { it.write(expected) }

        val input = context.contentResolver.openInputStream(probe.uri)
            ?: throw IOException("Не удалось повторно открыть тестовый файл")
        val matches = input.use { it.readBytes().contentEquals(expected) }
        val deleted = probe.delete()
        if (matches && deleted) {
            "PASS: временный файл создан, записан, прочитан и удалён."
        } else {
            "PARTIAL: чтение совпало=$matches; удаление прошло=$deleted. Проверь, не остался ли файл в выбранной папке."
        }
    } catch (error: Exception) {
        "FAIL: ${error.message ?: error.javaClass.simpleName}"
    } finally {
        probe?.let { if (it.exists()) it.delete() }
    }
}

private fun inspectSingleDocument(
    context: android.content.Context,
    uri: Uri,
    route: String,
    persisted: Boolean
): String {
    return runCatching {
        var name = uri.lastPathSegment ?: "выбранный файл"
        var size: String? = null
        context.contentResolver.query(
            uri,
            arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
            null,
            null,
            null
        )?.use { cursor ->
            if (cursor.moveToFirst()) {
                val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (nameIndex >= 0) name = cursor.getString(nameIndex) ?: name
                if (sizeIndex >= 0 && !cursor.isNull(sizeIndex)) {
                    size = cursor.getLong(sizeIndex).toString()
                }
            }
        }
        val bytesRead = context.contentResolver.openInputStream(uri)?.use { stream ->
            val buffer = ByteArray(16 * 1024)
            stream.read(buffer).coerceAtLeast(0)
        } ?: throw IOException("ContentResolver не открыл файл")
        buildString {
            appendLine("Маршрут: $route")
            appendLine("Файл: $name")
            appendLine("Размер: ${size ?: "не предоставлен провайдером"}")
            appendLine("Успешно прочитано байт: $bytesRead")
            appendLine("Постоянный grant принят: $persisted")
            append("URI: $uri")
        }
    }.getOrElse {
        "Ошибка $route: ${it.message ?: it.javaClass.simpleName}"
    }
}

private fun testCreatedDocument(context: android.content.Context, uri: Uri): String {
    return try {
        val expected = "Amethyst Mod Browser create-document probe".toByteArray(Charsets.UTF_8)
        val output = context.contentResolver.openOutputStream(uri, "wt")
            ?: throw IOException("Не удалось открыть созданный документ на запись")
        output.use { it.write(expected) }

        val input = context.contentResolver.openInputStream(uri)
            ?: throw IOException("Не удалось открыть созданный документ для чтения")
        val matches = input.use { it.readBytes().contentEquals(expected) }
        val deleted = runCatching {
            DocumentsContract.deleteDocument(context.contentResolver, uri)
        }.getOrDefault(false)

        when {
            matches && deleted -> "PASS: ACTION_CREATE_DOCUMENT создал, записал, прочитал и удалил временный файл."
            matches -> "PARTIAL: создание/чтение прошли, но провайдер не подтвердил удаление. Удали временный файл вручную: $uri"
            else -> "FAIL: контрольное чтение не совпало. Проверь и удали тестовый файл вручную: $uri"
        }
    } catch (error: Exception) {
        "FAIL: ${error.message ?: error.javaClass.simpleName}. URI: $uri"
    }
}
