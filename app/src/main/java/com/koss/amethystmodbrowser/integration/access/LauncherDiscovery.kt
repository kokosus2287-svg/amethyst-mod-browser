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
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return context.packageManager
            .queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY)
            .asSequence()
            .mapNotNull { resolveInfo ->
                val activityInfo = resolveInfo.activityInfo ?: return@mapNotNull null
                val packageName = activityInfo.packageName
                val label = activityInfo.loadLabel(context.packageManager)?.toString()
                    ?: packageName
                val isRelevant = label.contains("amethyst", ignoreCase = true) ||
                    label.contains("pojav", ignoreCase = true) ||
                    packageName.contains("amethyst", ignoreCase = true) ||
                    packageName.contains("pojav", ignoreCase = true)
                if (!isRelevant) return@mapNotNull null

                LauncherCandidate(
                    label = label,
                    packageName = packageName,
                    externalFilesDirectory = File(
                        Environment.getExternalStorageDirectory(),
                        "Android/data/$packageName/files"
                    )
                )
            }
            .distinctBy { it.packageName }
            .sortedBy { it.label.lowercase() }
            .toList()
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
