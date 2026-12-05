package com.koss.amethystmodbrowser.presentation

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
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

private enum class MainDestination(val label: String) {
    DISCOVER("Обзор"),
    COLLECTIONS("Подборки"),
    LIBRARY("Хранилище"),
    SETTINGS("Настройки")
}

@Composable
fun AppRoot() {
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
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(contentPadding)
                .padding(24.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = destination.label,
                style = androidx.compose.material3.MaterialTheme.typography.headlineMedium
            )
            Text(
                text = "Базовая структура готова. Следующий этап — каталог Modrinth.",
                modifier = Modifier.padding(top = 12.dp),
                style = androidx.compose.material3.MaterialTheme.typography.bodyMedium
            )
        }
    }
}
