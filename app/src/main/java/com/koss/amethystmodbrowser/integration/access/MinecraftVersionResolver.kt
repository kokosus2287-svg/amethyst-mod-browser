package com.koss.amethystmodbrowser.integration.access

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

internal data class ResolvedMinecraftVersion(
    val id: String,
    val metadata: JSONObject?
)

/**
 * Resolves Mojang's symbolic launcher aliases (for example, latest-release)
 * to concrete Minecraft version IDs. The alias is not itself a version ID.
 */
internal object MinecraftVersionResolver {
    private const val VERSION_MANIFEST_URL =
        "https://piston-meta.mojang.com/mc/game/version_manifest_v2.json"

    fun resolveAlias(versionId: String): ResolvedMinecraftVersion? {
        if (versionId != "latest-release" && versionId != "latest-snapshot") return null

        return runCatching {
            val manifest = JSONObject(getBody(VERSION_MANIFEST_URL))
            val resolvedId = parseLatestVersionId(manifest, versionId) ?: return null
            val versionEntry = manifest.optJSONArray("versions")
                ?.let { versions ->
                    (0 until versions.length())
                        .mapNotNull { versions.optJSONObject(it) }
                        .firstOrNull { it.optString("id") == resolvedId }
                }
            val metadataUrl = versionEntry?.optString("url")?.takeIf { it.startsWith("https://") }
            val metadata = metadataUrl?.let { url ->
                runCatching { JSONObject(getBody(url)) }.getOrNull()
            }
            ResolvedMinecraftVersion(resolvedId, metadata)
        }.getOrNull()
    }

    internal fun parseLatestVersionId(manifest: JSONObject, alias: String): String? {
        val key = when (alias) {
            "latest-release" -> "release"
            "latest-snapshot" -> "snapshot"
            else -> return null
        }
        return manifest.optJSONObject("latest")
            ?.optString(key)
            ?.takeIf { it.isNotBlank() }
    }

    private fun getBody(address: String): String {
        val connection = (URL(address).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 12_000
            readTimeout = 15_000
            setRequestProperty("User-Agent", "AmethystModBrowser/0.5.5 (Android)")
            setRequestProperty("Accept", "application/json")
        }
        try {
            val code = connection.responseCode
            if (code !in 200..299) error("Mojang manifest HTTP $code")
            return connection.inputStream.bufferedReader().use { it.readText() }
        } finally {
            connection.disconnect()
        }
    }
}
