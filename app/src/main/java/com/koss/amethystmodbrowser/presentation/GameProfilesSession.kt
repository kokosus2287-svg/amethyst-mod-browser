package com.koss.amethystmodbrowser.presentation

import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.koss.amethystmodbrowser.integration.access.DiscoveredGameDirectory

object GameProfilesSession {
    var treeUri by mutableStateOf<Uri?>(null)
    var directories by mutableStateOf<List<DiscoveredGameDirectory>>(emptyList())
    var selectedIds by mutableStateOf<Set<String>>(emptySet())
    var installTargetId by mutableStateOf<String?>(null)
    var scanMessage by mutableStateOf("Папка Amethyst ещё не выбрана.")
}
