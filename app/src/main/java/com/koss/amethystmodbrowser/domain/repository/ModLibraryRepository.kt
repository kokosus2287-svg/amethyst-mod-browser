package com.koss.amethystmodbrowser.domain.repository

import com.koss.amethystmodbrowser.domain.model.DownloadedArtifact
import com.koss.amethystmodbrowser.domain.model.GameProfile
import com.koss.amethystmodbrowser.domain.model.InstallationRecord
import com.koss.amethystmodbrowser.domain.model.ModVersion

interface ModLibraryRepository {
    suspend fun getDownloadedVersions(projectId: String): List<ModVersion>

    suspend fun findArtifact(sha256: String): DownloadedArtifact?

    suspend fun getProfiles(): List<GameProfile>

    suspend fun getInstallations(profileId: String): List<InstallationRecord>
}
