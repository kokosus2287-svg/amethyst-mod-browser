package com.koss.amethystmodbrowser.presentation.diagnostics

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.koss.amethystmodbrowser.data.journal.ProjectJournal
import com.koss.amethystmodbrowser.data.journal.JournalRecord
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun DiagnosticsJournalScreen() {
    val context = LocalContext.current
    var refresh by remember { mutableIntStateOf(0) }
    var selectedLevel by remember { mutableStateOf("Все") }
    var selectedComponent by remember { mutableStateOf("Все") }
    var showClearConfirm by remember { mutableStateOf(false) }
    val records = remember(refresh) { ProjectJournal.records(context) }
    val components = remember(records) { listOf("Все") + records.map { it.component }.distinct().sorted() }
    val visible = records.filter {
        (selectedLevel == "Все" || it.level == selectedLevel) &&
            (selectedComponent == "Все" || it.component == selectedComponent)
    }

    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Журнал диагностики", style = MaterialTheme.typography.headlineSmall)
        Text(
            "События приложения: доступ к папкам, сканирование профилей, метаданные версий, поиск, загрузка, установка и ошибки. Последние записи сверху.",
            style = MaterialTheme.typography.bodySmall
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { ProjectJournal.share(context) }) { Text("Экспорт текста") }
            OutlinedButton(onClick = { refresh++ }) { Text("Обновить") }
            OutlinedButton(onClick = { showClearConfirm = true }) { Text("Очистить") }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("Все", "ERROR", "WARN", "INFO").forEach { level ->
                FilterChip(selected = selectedLevel == level, onClick = { selectedLevel = level }, label = { Text(level) })
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("Все").plus(components.drop(1)).take(5).forEach { component ->
                FilterChip(selected = selectedComponent == component, onClick = { selectedComponent = component }, label = { Text(component) })
            }
        }
        Text("Показано: ${visible.size} / ${records.size}", style = MaterialTheme.typography.labelMedium)
        if (visible.isEmpty()) {
            Text("Нет записей для выбранного фильтра.")
        } else {
            LazyColumn(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                // Add the index to avoid duplicate lazy-list keys for events recorded in the same millisecond.
                itemsIndexed(visible, key = { index, entry ->
                    "${entry.timestamp}-${entry.component}-${entry.event}-$index"
                }) { _, entry -> JournalRecordCard(entry) }
            }
        }
    }

    if (showClearConfirm) {
        AlertDialog(
            onDismissRequest = { showClearConfirm = false },
            title = { Text("Очистить журнал?") },
            text = { Text("Все диагностические записи будут удалены.") },
            confirmButton = {
                TextButton(onClick = {
                    ProjectJournal.clear(context)
                    refresh++
                    showClearConfirm = false
                }) { Text("Очистить") }
            },
            dismissButton = { TextButton(onClick = { showClearConfirm = false }) { Text("Отмена") } }
        )
    }
}

@Composable
private fun JournalRecordCard(entry: JournalRecord) {
    var expanded by remember(entry.timestamp, entry.component, entry.event) { mutableStateOf(false) }
    val time = remember(entry.timestamp) {
        SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.ROOT).format(Date(entry.timestamp))
    }
    val lines = remember(entry.details) { entry.details.lines() }
    val canExpand = lines.size > 3 || entry.details.length > 240
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("[$time] [${entry.level}] ${entry.component}", style = MaterialTheme.typography.labelMedium)
            Text(entry.event, style = MaterialTheme.typography.titleSmall)
            if (entry.details.isNotBlank()) {
                Text(
                    if (expanded || !canExpand) entry.details else lines.take(3).joinToString("\n"),
                    style = MaterialTheme.typography.bodySmall
                )
                if (canExpand) TextButton(onClick = { expanded = !expanded }) {
                    Text(if (expanded) "Свернуть" else "Показать всё")
                }
            }
        }
    }
}
