package com.koss.amethystmodbrowser.data.journal

import android.content.Context
import android.content.Intent
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object ProjectJournal {
    private const val PREFS = "project_journal"
    private const val KEY_ENTRIES = "entries"
    private const val MAX_ENTRIES = 3000

    @Synchronized
    fun append(context: Context, event: String, details: String) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val old = prefs.getString(KEY_ENTRIES, "").orEmpty()
        val timestamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ROOT).format(Date())
        val safeDetails = details.replace('\n', ' ').replace('\r', ' ')
        val entry = "[$timestamp] $event — $safeDetails"
        val updated = (old.lineSequence().filter { it.isNotBlank() }.toList() + entry)
            .takeLast(MAX_ENTRIES)
            .joinToString("\n")
        prefs.edit().putString(KEY_ENTRIES, updated).apply()
    }

    fun exportText(context: Context): String {
        val entries = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_ENTRIES, "").orEmpty()
        return buildString {
            appendLine("Amethyst Mod Browser — журнал проектов")
            appendLine("Экспорт: ${SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ROOT).format(Date())}")
            appendLine("Записей: ${entries.lineSequence().count { it.isNotBlank() }}")
            appendLine()
            append(entries.ifBlank { "Журнал пока пуст." })
        }
    }

    fun share(context: Context) {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "Amethyst Mod Browser — журнал проектов")
            putExtra(Intent.EXTRA_TEXT, exportText(context))
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(Intent.createChooser(intent, "Экспортировать журнал"))
    }
}
