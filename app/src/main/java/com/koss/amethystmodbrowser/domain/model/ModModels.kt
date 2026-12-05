package com.koss.amethystmodbrowser.domain.model

enum class ModPlatform {
    MODRINTH,
    CURSEFORGE
}

enum class ModLoader {
    FABRIC,
    FORGE,
    NEOFORGE,
    QUILT,
    UNKNOWN
}

data class ModProject(
    val platform: ModPlatform,
    val platformProjectId: String,
    val slug: String,
    val title: String,
    val description: String,
    val downloads: Long,
    val iconUrl: String?
)

data class ModVersion(
    val platform: ModPlatform,
    val platformFileId: String,
    val projectId: String,
    val versionName: String,
    val gameVersions: Set<String>,
    val loaders: Set<ModLoader>,
    val fileName: String,
    val downloadUrl: String?,
    val sha256: String?
)

data class GameProfile(
    val id: String,
    val name: String,
    val minecraftVersion: String,
    val loader: ModLoader,
    val launcherId: String?
)

data class DownloadedArtifact(
    val sha256: String,
    val fileName: String,
    val localPath: String,
    val sizeBytes: Long
)

data class InstallationRecord(
    val profileId: String,
    val artifactSha256: String,
    val installedFileName: String,
    val installedAtEpochMillis: Long
)

enum class CompatibilityStatus {
    COMPATIBLE,
    INCOMPATIBLE,
    UNKNOWN
}
