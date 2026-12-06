package com.koss.amethystmodbrowser.integration.access

import com.koss.amethystmodbrowser.domain.model.ModLoader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.json.JSONObject
import org.junit.Test

class SafGameDirectoryScannerTest {
    @Test
    fun fabricVersionUsesMinecraftSuffixNotLoaderVersion() {
        assertEquals(
            "1.21.1",
            SafGameDirectoryScanner.detectMinecraftVersion("fabric-loader-0.16.9-1.21.1", null)
        )
    }

    @Test
    fun quiltVersionUsesMinecraftSuffix() {
        assertEquals(
            "1.20.4",
            SafGameDirectoryScanner.detectMinecraftVersion("quilt-loader-0.26.3-1.20.4", null)
        )
    }

    @Test
    fun forgeVersionUsesMinecraftPrefix() {
        assertEquals(
            "1.20.1",
            SafGameDirectoryScanner.detectMinecraftVersion("1.20.1-forge-47.2.0", null)
        )
    }

    @Test
    fun neoforgeVersionMapsToMinecraftVersion() {
        assertEquals(
            "1.21.4",
            SafGameDirectoryScanner.detectMinecraftVersion("neoforge-21.4.0", null)
        )
    }

    @Test
    fun dateBasedNeoforgeVersionKeepsMinecraftYearVersion() {
        assertEquals(
            "26.3",
            SafGameDirectoryScanner.detectMinecraftVersion("neoforge-26.3.0", null)
        )
    }

    @Test
    fun dateBasedMinecraftVersionIdIsRecognizedDirectly() {
        assertEquals(
            "26.3",
            SafGameDirectoryScanner.detectMinecraftVersion("26.3", null)
        )
    }

    @Test
    fun standaloneBuildUsesOnlyUnambiguousVersionMetadata() {
        assertEquals(
            "26.3",
            SafGameDirectoryScanner.selectUnambiguousVersionId(
                listOf("26.3"),
                "26.3"
            )
        )
        assertNull(
            SafGameDirectoryScanner.selectUnambiguousVersionId(
                listOf("26.3", "26.2"),
                "Custom Instance"
            )
        )
    }

    @Test
    fun neoforgeLoaderIsDetectedFromVersionLibraries() {
        val metadata = JSONObject(
            """{"libraries":[{"name":"net.neoforged:neoforge:26.3.0"}]}"""
        )
        assertEquals(
            ModLoader.NEOFORGE,
            SafGameDirectoryScanner.detectLoader("26.3", metadata)
        )
    }

    @Test
    fun fabricLoaderIsDetectedFromVersionId() {
        assertEquals(
            ModLoader.FABRIC,
            SafGameDirectoryScanner.detectLoader("fabric-loader-0.16.9-1.21.1", null)
        )
    }

    @Test
    fun vanillaVersionHasNoModLoader() {
        assertNull(SafGameDirectoryScanner.detectLoader("1.21.1", null))
    }

    @Test
    fun vanillaIsDistinctWhenVersionMetadataIsReadable() {
        assertEquals(
            ModLoader.VANILLA,
            SafGameDirectoryScanner.detectLoader("1.21.1", JSONObject("{}"))
        )
    }

    @Test
    fun missingMetadataDoesNotPretendUnknownProfileIsVanilla() {
        assertNull(SafGameDirectoryScanner.detectLoader("custom-profile-id", null))
    }

    @Test
    fun inheritedFabricLibraryIsDetected() {
        val metadata = JSONObject(
            """{"libraries":[{"name":"net.fabricmc:fabric-loader:0.16.9"}]}"""
        )
        assertEquals(
            ModLoader.FABRIC,
            SafGameDirectoryScanner.detectLoader("custom-profile-id", metadata)
        )
    }
}
