package com.koss.amethystmodbrowser.integration.access

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Environment
import java.io.File

data class LauncherCandidate(
    val label: String,
    val packageName: String,
    val externalFilesDirectory: File
)

data class DocumentsProviderCandidate(
    val label: String,
    val packageName: String,
    val authority: String,
    val providerClass: String,
    val readPermission: String?,
    val writePermission: String?
)

object LauncherDiscovery {
    private const val DOCUMENTS_PROVIDER_ACTION = "android.content.action.DOCUMENTS_PROVIDER"

    @Suppress("DEPRECATION")
    fun findLauncherCandidates(context: Context): List<LauncherCandidate> {
        val packageManager = context.packageManager
        val candidates = linkedMapOf<String, LauncherCandidate>()

        fun addCandidate(packageName: String, label: String) {
            val isRelevant = label.contains("amethyst", ignoreCase = true) ||
                label.contains("pojav", ignoreCase = true) ||
                packageName.contains("amethyst", ignoreCase = true) ||
                packageName.contains("pojav", ignoreCase = true)
            if (!isRelevant) return

            candidates[packageName] = LauncherCandidate(
                label = label,
                packageName = packageName,
                externalFilesDirectory = File(
                    Environment.getExternalStorageDirectory(),
                    "Android/data/$packageName/files"
                )
            )
        }

        // First use normal launcher activities.
        val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        packageManager.queryIntentActivities(
            launcherIntent,
            PackageManager.MATCH_DEFAULT_ONLY
        ).forEach { resolveInfo ->
            val activityInfo = resolveInfo.activityInfo ?: return@forEach
            val label = activityInfo.loadLabel(packageManager)?.toString()
                ?: activityInfo.packageName
            addCandidate(activityInfo.packageName, label)
        }

        // Some launcher builds expose their DocumentsProvider even when their launcher
        // activity is hidden from this query. Use that already-visible package as a
        // fallback so a working SAF provider is not reported as an absent launcher.
        findDocumentsProviders(context).forEach { provider ->
            val isRelevant = provider.label.contains("amethyst", ignoreCase = true) ||
                provider.label.contains("pojav", ignoreCase = true) ||
                provider.packageName.contains("amethyst", ignoreCase = true) ||
                provider.packageName.contains("pojav", ignoreCase = true)
            if (isRelevant && provider.packageName !in candidates) {
                val label = runCatching {
                    packageManager.getApplicationInfo(provider.packageName, 0)
                        .loadLabel(packageManager).toString()
                }.getOrDefault(provider.label)
                addCandidate(provider.packageName, label)
            }
        }

        return candidates.values.sortedBy { it.label.lowercase() }
    }

    @Suppress("DEPRECATION")
    fun findDocumentsProviders(context: Context): List<DocumentsProviderCandidate> {
        val intent = Intent(DOCUMENTS_PROVIDER_ACTION)
        return context.packageManager
            .queryIntentContentProviders(intent, PackageManager.MATCH_ALL)
            .mapNotNull { resolveInfo ->
                val provider = resolveInfo.providerInfo ?: return@mapNotNull null
                val authority = provider.authority ?: return@mapNotNull null
                DocumentsProviderCandidate(
                    label = provider.loadLabel(context.packageManager)?.toString()
                        ?: provider.packageName,
                    packageName = provider.packageName,
                    authority = authority,
                    providerClass = provider.name,
                    readPermission = provider.readPermission,
                    writePermission = provider.writePermission
                )
            }
            .distinctBy { it.authority }
            .sortedBy { it.label.lowercase() }
    }

    @Suppress("DEPRECATION")
    fun findJarHandoffHandlers(context: Context, targetPackage: String): List<String> {
        val probeUri = Uri.parse("content://amethyst-mod-browser.invalid/access-probe.jar")
        val intents = listOf(
            Intent(Intent.ACTION_SEND).setType("application/java-archive"),
            Intent(Intent.ACTION_VIEW).setDataAndType(probeUri, "application/java-archive")
        )

        return intents.flatMap { intent ->
            context.packageManager.queryIntentActivities(
                intent,
                PackageManager.MATCH_DEFAULT_ONLY
            )
        }.mapNotNull { it.activityInfo }
            .filter { it.packageName == targetPackage }
            .map { "${it.packageName}/${it.name}" }
            .distinct()
    }
}
