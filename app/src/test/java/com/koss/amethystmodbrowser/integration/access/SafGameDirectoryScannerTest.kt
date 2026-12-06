package com.koss.amethystmodbrowser.integration.access

import com.koss.amethystmodbrowser.domain.model.ModLoader
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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
    fun inheritedVanillaVersionTakesPrecedence() {
        val metadata = JSONObject().put("inheritsFrom", "1.20.6")
        assertEquals(
            "1.20.6",
            SafGameDirectoryScanner.detectMinecraftVersion("fabric-loader-0.15.11-1.20.4", metadata)
        )
    }

    @Test
    fun loaderCanBeDetectedFromVersionLibraries() {
        val metadata = JSONObject().put(
            "libraries",
            org.json.JSONArray().put(JSONObject().put("name", "net.fabricmc:fabric-loader:0.16.9"))
        )
        assertEquals(
            ModLoader.FABRIC,
            SafGameDirectoryScanner.detectLoader("custom-profile", metadata)
        )
    }

    @Test
    fun vanillaVersionHasNoModLoader() {
        assertNull(SafGameDirectoryScanner.detectLoader("1.21.1", JSONObject()))
    }
}
