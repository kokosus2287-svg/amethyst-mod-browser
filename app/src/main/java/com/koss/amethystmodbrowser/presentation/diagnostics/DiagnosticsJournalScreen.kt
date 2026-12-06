package com.koss.amethystmodbrowser.presentation.diagnostics

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
                FilterChip(
                    selected = selectedLevel == level,
                    onClick = { selectedLevel = level },
                    label = { Text(level) }
                )
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("Все") .plus(components.drop(1)).take(5).forEach { component ->
                FilterChip(
                    selected = selectedComponent == component,
                    onClick = { selectedComponent = component },
                    label = { Text(component) }
                )
            }
        }
        Text("Показано: ${visible.size} / ${records.size}", style = MaterialTheme.typography.labelMedium)
        if (visible.isEmpty()) {
            Text("Нет записей для выбранного фильтра.")
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(visible, key = { "${it.timestamp}-${it.component}-${it.event}" }) { entry ->
                    JournalRecordCard(entry)
                }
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
    val time = remember(entry.timestamp) {
        SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.ROOT).format(Date(entry.timestamp))
    }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("[$time] [${entry.level}] ${entry.component}", style = MaterialTheme.typography.labelMedium)
            Text(entry.event, style = MaterialTheme.typography.titleSmall)
            if (entry.details.isNotBlank()) {
                Text(entry.details, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}
