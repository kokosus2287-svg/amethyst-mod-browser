package com.koss.amethystmodbrowser.data.library

import org.json.JSONObject

data class ModJarMetadata(
    val modId: String?,
    val displayName: String?,
    val version: String?
)

object ModJarMetadataParser {
    fun parseJson(text: String, quilt: Boolean = false): ModJarMetadata {
        val root = JSONObject(text)
        val loader = if (quilt) root.optJSONObject("quilt_loader") else null
        val metadata = loader?.optJSONObject("metadata")
        val id = if (quilt) loader?.optString("id") else root.optString("id")
        val name = metadata?.optString("name")
            ?: root.optJSONObject("name")?.optString("value")
            ?: root.optString("name")
        val rawVersion = metadata?.optString("version") ?: root.optString("version")
        val version = rawVersion.clean()?.takeUnless { it == "$" + "{version}" }
        return ModJarMetadata(id.clean(), name.clean(), version)
    }

    fun parseToml(text: String): ModJarMetadata {
        fun value(key: String): String? =
            Regex("""(?m)^\s*${Regex.escape(key)}\s*=\s*"([^"]+)"""")
                .find(text)?.groupValues?.getOrNull(1)?.trim()?.takeIf { it.isNotBlank() }
        return ModJarMetadata(value("modId"), value("displayName"), value("version"))
    }

    private fun String?.clean(): String? =
        this?.trim()?.takeIf { it.isNotBlank() && it != "null" }
}