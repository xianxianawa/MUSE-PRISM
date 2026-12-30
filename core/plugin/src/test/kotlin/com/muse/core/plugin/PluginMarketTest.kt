package com.muse.core.plugin

import java.net.URI
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 市场索引解析（对齐 Rhine `index.json`）：
 * 带 `package` 附件的条目 / 只有 `path + files` 的旧式条目 / 未知字段容错。
 */
class PluginMarketTest {

    private val json = Json { ignoreUnknownKeys = true }

    private val indexJson = """
        {
          "schemaVersion": 1,
          "plugins": [
            {
              "id": "netease", "name": "网易云音乐", "description": "d", "version": "2.0.0",
              "publisher": "MUSE", "license": "MIT", "path": "plugins/netease",
              "entry": {"file": "plugin.cjs"},
              "files": ["plugin.cjs", "assets/a.png"],
              "package": {"url": "packages/netease-2.0.0.museplugin", "size": 603366, "sha256": "abc"},
              "someFutureField": {"ignored": true}
            },
            {
              "id": "legacy", "name": "旧式条目", "version": "0.1.0",
              "entry": {"file": "plugin.js"}, "files": ["plugin.js"]
            }
          ]
        }
    """.trimIndent()

    private fun parsePlugins(): List<MarketEntry> {
        val root = json.parseToJsonElement(indexJson).jsonObject
        return json.decodeFromString(ListSerializer(MarketEntry.serializer()), root["plugins"]!!.jsonArray.toString())
    }

    @Test fun decode_packageEntry_matchesRhineShape() {
        val entries = parsePlugins()
        assertEquals(2, entries.size)
        val e = entries[0]
        assertEquals("netease", e.id)
        assertEquals("网易云音乐", e.name)
        assertEquals("2.0.0", e.version)
        assertEquals("MUSE", e.publisher)
        assertEquals("MIT", e.license)
        assertEquals("plugins/netease", e.dir)
        assertEquals("plugin.cjs", e.entry?.file)
        assertEquals(listOf("plugin.cjs", "assets/a.png"), e.files)
        val pkg = e.pkg
        assertNotNull(pkg)
        assertEquals("packages/netease-2.0.0.museplugin", pkg!!.url)
        assertEquals(603366L, pkg.size)
        assertEquals("abc", pkg.sha256)
    }

    @Test fun decode_filesEntry_withoutPackage() {
        val e = parsePlugins()[1]
        assertEquals("legacy", e.id)
        assertNull(e.pkg)
        // 没给 path → 默认 plugins/<id>
        assertEquals("plugins/legacy", e.dir)
        assertEquals("plugin.js", e.entry?.file)
        assertTrue(e.files.contains("plugin.js"))
    }

    @Test fun installProgress_fraction() {
        assertEquals(0.25f, MarketInstallProgress("x", downloaded = 50, total = 200).fraction!!, 0.0001f)
        assertNull(MarketInstallProgress("x", downloaded = 50, total = null).fraction)
        assertNull(MarketInstallProgress("x", downloaded = 50, total = 0).fraction)
    }

    @Test fun packageMirrors_defaultGcoreBase_triesCurrentThenOtherMirrors() {
        val base = URI.create("https://gcore.jsdelivr.net/gh/xianxianawa/MUSE-PRISM@main/market/index-v6.json")
        val bases = PluginMarket.packageBaseCandidates(base, customMarket = false).map { it.toString() }
        assertEquals(4, bases.size)
        assertEquals("https://gcore.jsdelivr.net/gh/xianxianawa/MUSE-PRISM@main/market/", bases[0])
        assertTrue(bases.contains("https://testingcf.jsdelivr.net/gh/xianxianawa/MUSE-PRISM@main/market/"))
        assertTrue(bases.contains("https://fastly.jsdelivr.net/gh/xianxianawa/MUSE-PRISM@main/market/"))
        assertTrue(bases.contains("https://raw.githubusercontent.com/xianxianawa/MUSE-PRISM/main/market/"))
    }

    @Test fun packageMirrors_currentRawBase_prioritizesRaw() {
        val base = URI.create("https://raw.githubusercontent.com/xianxianawa/MUSE-PRISM/main/market/index-v6.json")
        val bases = PluginMarket.packageBaseCandidates(base, customMarket = false).map { it.toString() }
        assertEquals(4, bases.size)
        assertEquals("https://raw.githubusercontent.com/xianxianawa/MUSE-PRISM/main/market/", bases[0])
        assertTrue(bases.contains("https://gcore.jsdelivr.net/gh/xianxianawa/MUSE-PRISM@main/market/"))
    }

    @Test fun packageMirrors_customMarket_neverFallsBackToDefaultMirrors() {
        val base = URI.create("https://example.com/my-market/index.json")
        val bases = PluginMarket.packageBaseCandidates(base, customMarket = true).map { it.toString() }
        assertEquals(listOf("https://example.com/my-market/index.json"), bases)
    }

    @Test fun packageMirrors_fileScheme_keepsOnlyGivenBase() {
        val base = URI.create("file:///tmp/market/index.json")
        val bases = PluginMarket.packageBaseCandidates(base, customMarket = false).map { it.toString() }
        assertEquals(listOf("file:///tmp/market/index.json"), bases)
    }
}
