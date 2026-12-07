package com.koss.amethystmodbrowser.domain.model

enum class ModPlatform { MODRINTH, CURSEFORGE }

enum class ModLoader { FABRIC, FORGE, NEOFORGE, QUILT, VANILLA, UNKNOWN }

data class ModProject(
    val platform: ModPlatform,
    val platformProjectId: String,
    val slug: String,
    val title: String,
    val description: String,
    val downloads: Long,
    val iconUrl: String?,
    val body: String? = null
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
    val sha256: String?,
    val versionNumber: String = versionName,
    val changelog: String = "",
    val datePublished: String = "",
    val releaseType: String = "release",
    val sha1: String? = null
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

enum class CompatibilityStatus { COMPATIBLE, INCOMPATIBLE, UNKNOWN }
