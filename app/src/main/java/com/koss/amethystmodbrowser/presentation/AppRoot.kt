package com.koss.amethystmodbrowser.presentation

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.Switch
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.koss.amethystmodbrowser.presentation.builds.GameProfilesScreen
import com.koss.amethystmodbrowser.presentation.catalog.ModrinthBrowserScreen
import com.koss.amethystmodbrowser.presentation.diagnostics.DiagnosticsJournalScreen
import com.koss.amethystmodbrowser.presentation.diagnostics.LauncherAccessDiagnosticsScreen

private enum class MainDestination(val label: String) {
    DISCOVER("Обзор"),
    COLLECTIONS("Подборки"),
    LIBRARY("Хранилище"),
    BUILDS("Сборки"),
    SETTINGS("Настройки")
}

@Composable
fun AppRoot(activity: ComponentActivity, incomingShareMessage: String?) {
    val prefs = remember(activity) {
        activity.getSharedPreferences("app_settings", Context.MODE_PRIVATE)
    }
    var darkTheme by remember { mutableStateOf(prefs.getBoolean("dark_theme", false)) }
    var destination by remember { mutableStateOf(MainDestination.DISCOVER) }
    var settingsPage by remember { mutableStateOf("root") }
    var journalFullscreen by remember { mutableStateOf(false) }
    var curseForgeKey by remember { mutableStateOf(prefs.getString("curseforge_api_key", "").orEmpty()) }

    val scheme = if (darkTheme) {
        darkColorScheme(
            background = Color.Black, surface = Color.Black,
            onBackground = Color.White, onSurface = Color.White
        )
    } else {
        lightColorScheme(
            background = Color.White, surface = Color.White,
            onBackground = Color.Black, onSurface = Color.Black
        )
    }

    MaterialTheme(colorScheme = scheme) {
        Surface(Modifier.fillMaxSize()) {
            Scaffold(
                bottomBar = {
                    if (!(destination == MainDestination.SETTINGS && settingsPage == "journal" && journalFullscreen)) {
                        NavigationBar {
                            MainDestination.entries.forEach { item ->
                                NavigationBarItem(
                                    selected = destination == item,
                                    onClick = {
                                        destination = item
                                        settingsPage = "root"
                                        journalFullscreen = false
                                    },
                                    icon = {},
                                    label = { Text(item.label) }
                                )
                            }
                        }
                    }
                }
            ) { contentPadding ->
                when (destination) {
                    MainDestination.DISCOVER -> Box(Modifier.fillMaxSize().padding(contentPadding)) {
                        ModrinthBrowserScreen()
                    }
                    MainDestination.BUILDS -> Box(Modifier.fillMaxSize().padding(contentPadding)) {
                        GameProfilesScreen()
                    }
                    MainDestination.SETTINGS -> when (settingsPage) {
                        "curseforge" -> Column(
                            Modifier.fillMaxSize().padding(contentPadding).padding(20.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            TextButton(onClick = { settingsPage = "root" }) { Text("← Настройки") }
                            Text("CurseForge", style = MaterialTheme.typography.headlineSmall)
                            Text(
                                "Для API CurseForge нужен собственный ключ разработчика. Он не вшивается в приложение. Вставь его сюда; значение хранится в настройках приложения и не попадает в журнал.",
                                style = MaterialTheme.typography.bodyMedium
                            )
                            OutlinedTextField(
                                value = curseForgeKey,
                                onValueChange = { curseForgeKey = it },
                                modifier = Modifier.fillMaxWidth(),
                                singleLine = true,
                                visualTransformation = PasswordVisualTransformation(),
                                label = { Text("API key") }
                            )
                            androidx.compose.material3.Button(
                                onClick = {
                                    prefs.edit().putString("curseforge_api_key", curseForgeKey.trim()).commit()
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) { Text("Сохранить ключ") }
                            Text(
                                "Получение ключа: console.curseforge.com → CurseForge for Studios. Доступ выдаётся CurseForge отдельно.",
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                        "journal" -> Column(Modifier.fillMaxSize().padding(if (journalFullscreen) androidx.compose.foundation.layout.PaddingValues(0.dp) else contentPadding)) {
                            if (!journalFullscreen) {
                                TextButton(onClick = { settingsPage = "root" }) { Text("← Настройки") }
                            }
                            DiagnosticsJournalScreen(onFullScreenChange = { journalFullscreen = it })
                        }
                        "amethyst" -> Column(Modifier.fillMaxSize().padding(contentPadding)) {
                            TextButton(onClick = { settingsPage = "root" }) { Text("← Настройки") }
                            Text(
                                "Настройки интеграции Amethyst",
                                modifier = Modifier.padding(horizontal = 16.dp),
                                style = MaterialTheme.typography.titleLarge
                            )
                            LauncherAccessDiagnosticsScreen(
                                activity = activity,
                                incomingShareMessage = incomingShareMessage
                            )
                        }
                        else -> Column(
                            modifier = Modifier.fillMaxSize().padding(contentPadding).padding(20.dp),
                            verticalArrangement = Arrangement.spacedBy(16.dp)
                        ) {
                            Text("Настройки", style = MaterialTheme.typography.headlineSmall)
                            androidx.compose.foundation.layout.Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text("Тёмная тема", style = MaterialTheme.typography.titleMedium)
                                    Text(
                                        if (darkTheme) "Чёрный фон и белый текст" else "Белый фон и чёрный текст",
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                }
                                Switch(
                                    checked = darkTheme,
                                    onCheckedChange = {
                                        darkTheme = it
                                        prefs.edit().putBoolean("dark_theme", it).apply()
                                    }
                                )
                            }
                            TextButton(onClick = { settingsPage = "amethyst" }) {
                                Text("Интеграция Amethyst")
                            }
                            TextButton(onClick = { settingsPage = "curseforge" }) {
                                Text("CurseForge API")
                            }
                            TextButton(onClick = { settingsPage = "journal" }) {
                                Text("Журнал диагностики")
                            }
                        }
                    }
                    else -> Column(
                        modifier = Modifier.fillMaxSize().padding(contentPadding).padding(24.dp),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(destination.label, style = MaterialTheme.typography.headlineMedium)
                        Text(
                            "Этот раздел будет подключён на следующем этапе.",
                            modifier = Modifier.padding(top = 12.dp),
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                }
            }
        }
    }
}
