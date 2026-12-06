package com.koss.amethystmodbrowser.data.journal

import android.content.Context
import android.content.Intent
import android.os.Build
import org.json.JSONArray
import org.json.JSONObject
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class JournalRecord(
    val timestamp: Long,
    val level: String,
    val component: String,
    val event: String,
    val details: String
)

object ProjectJournal {
    private const val PREFS = "project_journal"
    private const val KEY_ENTRIES = "structured_entries"
    private const val MAX_ENTRIES = 1500

    @Synchronized
    fun log(
        context: Context,
        level: String = "INFO",
        component: String,
        event: String,
        details: String = "",
        error: Throwable? = null
    ) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val old = runCatching { JSONArray(prefs.getString(KEY_ENTRIES, "[]")) }
            .getOrDefault(JSONArray())
        val record = JSONObject().apply {
            put("timestamp", System.currentTimeMillis())
            put("level", level.uppercase(Locale.ROOT))
            put("component", component)
            put("event", event)
            val stack = error?.let {
                StringWriter().also { writer -> it.printStackTrace(PrintWriter(writer)) }.toString()
            }.orEmpty()
            put("details", listOf(details, stack).filter { it.isNotBlank() }.joinToString("\n"))
        }
        val updated = JSONArray()
        val start = (old.length() - MAX_ENTRIES + 1).coerceAtLeast(0)
        for (i in start until old.length()) updated.put(old.optJSONObject(i))
        updated.put(record)
        prefs.edit().putString(KEY_ENTRIES, updated.toString()).apply()
    }

    // Compatibility with earlier call sites; new code should use log() with component and severity.
    fun append(context: Context, event: String, details: String) =
        log(context, component = "Legacy", event = event, details = details)

    fun records(context: Context): List<JournalRecord> {
        val json = runCatching {
            JSONArray(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_ENTRIES, "[]"))
        }.getOrDefault(JSONArray())
        return (0 until json.length()).mapNotNull { index ->
            json.optJSONObject(index)?.let { item ->
                JournalRecord(
                    timestamp = item.optLong("timestamp"),
                    level = item.optString("level", "INFO"),
                    component = item.optString("component", "App"),
                    event = item.optString("event", "Событие"),
                    details = item.optString("details")
                )
            }
        }.asReversed()
    }

    fun clear(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(KEY_ENTRIES).apply()
    }

    fun exportText(context: Context): String {
        val entries = records(context).asReversed()
        val appVersion = runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "unknown"
        }.getOrDefault("unknown")
        return buildString {
            appendLine("AMETHYST MOD BROWSER — DIAGNOSTIC JOURNAL")
            appendLine("Exported: ${SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.ROOT).format(Date())}")
            appendLine("App: $appVersion")
            appendLine("Android: ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})")
            appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL}")
            appendLine("Entries: ${entries.size}")
            appendLine("=".repeat(72))
            if (entries.isEmpty()) appendLine("Журнал пуст.")
            entries.forEach { entry ->
                appendLine()
                appendLine("[${SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.ROOT).format(Date(entry.timestamp))}] [${entry.level}] [${entry.component}] ${entry.event}")
                if (entry.details.isNotBlank()) appendLine(entry.details)
            }
        }
    }

    fun share(context: Context) {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "Amethyst Mod Browser — диагностический журнал")
            putExtra(Intent.EXTRA_TEXT, exportText(context))
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(Intent.createChooser(intent, "Экспортировать журнал"))
    }
}
