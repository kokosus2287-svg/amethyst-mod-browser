package com.koss.amethystmodbrowser.integration

import com.koss.amethystmodbrowser.domain.model.DownloadedArtifact
import com.koss.amethystmodbrowser.domain.model.GameProfile

/**
 * Launcher-specific adapters must resolve the destination through a supported
 * launcher contract or user-granted document access. Never guess private paths.
 */
interface LauncherInstaller {
    val launcherId: String

    suspend fun installCopy(
        artifact: DownloadedArtifact,
        profile: GameProfile
    ): Result<Unit>

    suspend fun canAccess(profile: GameProfile): Boolean
}
