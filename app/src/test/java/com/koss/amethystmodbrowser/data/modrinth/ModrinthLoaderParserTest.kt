package com.koss.amethystmodbrowser.data.modrinth

import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Test

class ModrinthLoaderParserTest {
    @Test
    fun readsLoaderNameAndFiltersUnsupportedProjectTypes() {
        val tags = JSONArray(
            """[
              {"name":"fabric","icon":"<svg>fabric</svg>","supported_project_types":["mod","modpack"]},
              {"name":"vanilla","icon":"<svg>vanilla</svg>","supported_project_types":["shader"]},
              {"name":"forge","icon":"<svg>forge</svg>","supported_project_types":["mod"]}
            ]"""
        )
        assertEquals(listOf("fabric", "forge"), parseModrinthLoaderNames(tags))
    }
}
