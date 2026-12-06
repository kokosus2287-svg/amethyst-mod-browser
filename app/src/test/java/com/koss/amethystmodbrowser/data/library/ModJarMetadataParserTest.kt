package com.koss.amethystmodbrowser.data.library

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ModJarMetadataParserTest {
    @Test
    fun parsesFabricMetadata() {
        val result = ModJarMetadataParser.parseJson(
            """{"id":"sodium","name":"Sodium","version":"0.6.0"}"""
        )
        assertEquals("sodium", result.modId)
        assertEquals("Sodium", result.displayName)
        assertEquals("0.6.0", result.version)
    }

    @Test
    fun parsesQuiltNestedMetadata() {
        val result = ModJarMetadataParser.parseJson(
            """{"quilt_loader":{"id":"qsl","metadata":{"name":"Quilt Standard Libraries","version":"8.0"}}}""",
            quilt = true
        )
        assertEquals("qsl", result.modId)
        assertEquals("Quilt Standard Libraries", result.displayName)
        assertEquals("8.0", result.version)
    }

    @Test
    fun parsesForgeTomlMetadata() {
        val result = ModJarMetadataParser.parseToml(
            """modId="jei"
displayName="Just Enough Items"
version="19.0.0""""
        )
        assertEquals("jei", result.modId)
        assertEquals("Just Enough Items", result.displayName)
        assertEquals("19.0.0", result.version)
    }

    @Test
    fun ignoresUnexpandedVersionPlaceholder() {
        val result = ModJarMetadataParser.parseJson(
            """{"id":"example","name":"Example","version":"${'}"""
        )
        assertNull(result.version)
    }
}
}{version}"}"""
        )
        assertNull(result.version)
    }
}
