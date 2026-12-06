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
        val metadata = if (quilt) root.optJSONObject("quilt_loader")
            ?.optJSONObject("metadata") else null
        val id = if (quilt) {
            root.optJSONObject("quilt_loader")?.optString("id")
        } else root.optString("id")
        val name = metadata?.optString("name")
            ?: root.optJSONObject("name")?.optString("value")
            ?: root.optString("name")
        val version = metadata?.optString("version") ?: root.optString("version")
        return ModJarMetadata(
            modId = id.clean(),
            displayName = name.clean(),
            version = version.clean()?.takeUnless { it == "${version}" }
        )
    }

    fun parseToml(text: String): ModJarMetadata {
        fun value(key: String): String? =
            Regex("""(?m)^\\s*${Regex.escape(key)}\\s*=\\s*"([^"]+)"""")
                .find(text)?.groupValues?.getOrNull(1)
        return ModJarMetadata(
            modId = value("modId"),
            displayName = value("displayName"),
            version = value("version")
        )
    }

    private fun String?.clean(): String? =
        this?.trim()?.takeIf { it.isNotBlank() && it != "null" }
}
