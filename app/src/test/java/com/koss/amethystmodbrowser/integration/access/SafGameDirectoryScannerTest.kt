package com.koss.amethystmodbrowser.integration.access

import com.koss.amethystmodbrowser.domain.model.ModLoader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.json.JSONObject
import org.junit.Test

class SafGameDirectoryScannerTest {

    @Test
    fun realForge263VersionJsonFixtureIsParsed() {
        val metadata = JSONObject(
            """{"id":"26.3-66.0.13","inheritsFrom":"26.3","mainClass":"net.minecraftforge.bootstrap.ForgeBootstrap","libraries":[{"name":"net.minecraftforge:forge:26.3-66.0.13:client"}]}"""
        )
        assertEquals("26.3", SafGameDirectoryScanner.detectMinecraftVersion("26.3-66.0.13", metadata))
        assertEquals(ModLoader.FORGE, SafGameDirectoryScanner.detectLoader("26.3-66.0.13", metadata))
    }

    @Test
    fun realNeoForge263VersionJsonFixtureIsParsed() {
        val metadata = JSONObject(
            """{"id":"26.3.0.95","inheritsFrom":"26.3","mainClass":"net.neoforged.fml.startup.Client","libraries":[{"name":"net.neoforged:neoforge:26.3.0.95"}]}"""
        )
        assertEquals("26.3", SafGameDirectoryScanner.detectMinecraftVersion("26.3.0.95", metadata))
        assertEquals(ModLoader.NEOFORGE, SafGameDirectoryScanner.detectLoader("26.3.0.95", metadata))
    }

    @Test
    fun forgeDateBasedVersionIdExtractsMinecraftVersion() {
        assertEquals(
            "26.3",
            SafGameDirectoryScanner.detectMinecraftVersion("26.3-66.0.13", null)
        )
    }

    @Test
    fun neoforgeFourPartVersionIdExtractsMinecraftVersion() {
        assertEquals(
            "26.3",
            SafGameDirectoryScanner.detectMinecraftVersion("26.3.0.95", null)
        )
    }

    @Test
    fun neoforgeFourPartVersionWithPrefixExtractsMinecraftVersion() {
        assertEquals(
            "26.3",
            SafGameDirectoryScanner.detectMinecraftVersion("neoforge-26.3.0.95", null)
        )
    }

    @Test
    fun forgeLoaderIsDetectedFromNewMainClass() {
        val metadata = JSONObject("""{"mainClass":"net.minecraftforge.bootstrap.ForgeBootstrap"}""")
        assertEquals(ModLoader.FORGE, SafGameDirectoryScanner.detectLoader("26.3-66.0.13", metadata))
    }

    @Test
    fun neoforgeLoaderIsDetectedFromNewMainClass() {
        val metadata = JSONObject("""{"mainClass":"net.neoforged.fml.startup.Client"}""")
        assertEquals(ModLoader.NEOFORGE, SafGameDirectoryScanner.detectLoader("26.3.0.95", metadata))
    }

    @Test
    fun genericLoaderProfileNameFallsBackToActualFolderName() {
        assertEquals(
            "vanilla 1.21.1",
            SafGameDirectoryScanner.resolveDisplayName(
                profileName = "NeoForge",
                folderName = "vanilla 1.21.1",
                loader = ModLoader.NEOFORGE,
                minecraftVersion = "1.21.1"
            )
        )
    }

    @Test
    fun meaningfulLauncherProfileNameIsPreserved() {
        assertEquals(
            "My modpack",
            SafGameDirectoryScanner.resolveDisplayName(
                profileName = "My modpack",
                folderName = "instance-1",
                loader = ModLoader.NEOFORGE,
                minecraftVersion = "1.21.1"
            )
        )
    }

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

    @Test
    fun latestReleaseAliasResolvesToConcreteManifestVersion() {
        val manifest = JSONObject(
            """{"latest":{"release":"1.21.11","snapshot":"26w01a"}}"""
        )
        assertEquals(
            "1.21.11",
            MinecraftVersionResolver.parseLatestVersionId(manifest, "latest-release")
        )
    }

    @Test
    fun latestSnapshotAliasResolvesToConcreteManifestVersion() {
        val manifest = JSONObject(
            """{"latest":{"release":"1.21.11","snapshot":"26w01a"}}"""
        )
        assertEquals(
            "26w01a",
            MinecraftVersionResolver.parseLatestVersionId(manifest, "latest-snapshot")
        )
    }

    @Test
    fun unknownAliasIsNotTreatedAsMinecraftVersion() {
        val manifest = JSONObject("""{"latest":{"release":"1.21.11"}}""")
        assertNull(MinecraftVersionResolver.parseLatestVersionId(manifest, "latest-beta"))
    }
}
