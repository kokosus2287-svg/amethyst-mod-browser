package com.koss.amethystmodbrowser.presentation

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.koss.amethystmodbrowser.presentation.catalog.ModrinthBrowserScreen
import com.koss.amethystmodbrowser.presentation.diagnostics.LauncherAccessDiagnosticsScreen

private enum class MainDestination(val label: String) {
    DISCOVER("Обзор"),
    COLLECTIONS("Подборки"),
    LIBRARY("Хранилище"),
    ACCESS("Доступ"),
    SETTINGS("Настройки")
}

@Composable
fun AppRoot(
    activity: ComponentActivity,
    incomingShareMessage: String?
) {
    var destination by remember { mutableStateOf(MainDestination.DISCOVER) }

    Scaffold(
        bottomBar = {
            NavigationBar {
                MainDestination.entries.forEach { item ->
                    NavigationBarItem(
                        selected = destination == item,
                        onClick = { destination = item },
                        icon = { },
                        label = { Text(item.label) }
                    )
                }
            }
        }
    ) { contentPadding ->
        when (destination) {
            MainDestination.DISCOVER -> Box(
                modifier = Modifier.fillMaxSize().padding(contentPadding)
            ) {
                ModrinthBrowserScreen()
            }
            MainDestination.ACCESS -> Box(
                modifier = Modifier.fillMaxSize().padding(contentPadding)
            ) {
                LauncherAccessDiagnosticsScreen(
                    activity = activity,
                    incomingShareMessage = incomingShareMessage
                )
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
