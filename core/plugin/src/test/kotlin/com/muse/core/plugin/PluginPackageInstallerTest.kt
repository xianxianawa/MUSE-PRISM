package com.muse.core.plugin

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.io.ByteArrayInputStream
import java.io.File
import java.nio.file.Files

class PluginPackageInstallerTest {

    // ---- safeRelativePath ----

    @Test fun safePath_acceptsNormalRelative() {
        assertEquals("plugin.cjs", PluginPackageInstaller.safeRelativePath("plugin.cjs"))
        assertEquals("assets/quality/sq.png", PluginPackageInstaller.safeRelativePath("assets/quality/sq.png"))
    }

    @Test fun safePath_rejectsTraversal() {
        assertNull(PluginPackageInstaller.safeRelativePath("../etc/passwd"))
        assertNull(PluginPackageInstaller.safeRelativePath("a/../../b"))
        assertNull(PluginPackageInstaller.safeRelativePath("a/./b"))
    }

    @Test fun safePath_rejectsAbsoluteAndWindows() {
        assertNull(PluginPackageInstaller.safeRelativePath("/etc/passwd"))
        assertNull(PluginPackageInstaller.safeRelativePath("C:\\Windows\\x"))
        assertNull(PluginPackageInstaller.safeRelativePath("a\\b"))
        assertNull(PluginPackageInstaller.safeRelativePath("file:///x"))
    }

    @Test fun safePath_rejectsEmptySegments() {
        assertNull(PluginPackageInstaller.safeRelativePath(""))
        assertNull(PluginPackageInstaller.safeRelativePath("a//b"))
        assertNull(PluginPackageInstaller.safeRelativePath("a/"))
    }

    // ---- HostVersionRange ----

    @Test fun hostRange_matches() {
        assertTrue(HostVersionRange.matches(">=1.0", "1.0"))
        assertTrue(HostVersionRange.matches(">=1.0", "1.5"))
        assertTrue(HostVersionRange.matches(">=1.0 <2.0", "1.9"))
        assertTrue(HostVersionRange.matches(">=1.0 <2", "1.9"))
        assertTrue(HostVersionRange.matches(">=1.0 <2.0", "1.0"))
        // 宿主 API 2.0：Rhine v2 插件（>=2.0 <3.0）与老的 MUSE 插件（>=1.0）都要能装
        assertTrue(HostVersionRange.matches(">=2.0 <3.0", "2.0"))
        assertTrue(HostVersionRange.matches(">=1.0", "2.0"))
    }

    @Test fun hostRange_rejects() {
        assertFalse(HostVersionRange.matches(">=1.0 <2.0", "2.0"))
        assertFalse(HostVersionRange.matches(">=1.0 <2", "2.0"))
        assertFalse(HostVersionRange.matches(">=1.1", "1.0"))
        assertFalse(HostVersionRange.matches(">=2.0", "1.9"))
        assertFalse(HostVersionRange.matches(">=abc", "1.0"))
    }

    // ---- copyLimited ----

    @Test fun copyLimited_copiesWithinLimit() {
        val f = Files.createTempFile("muse", ".bin").toFile()
        try {
            val data = ByteArray(1000) { (it % 251).toByte() }
            val n = PluginPackageInstaller.copyLimited(ByteArrayInputStream(data), f, 2000)
            assertEquals(1000L, n)
            assertTrue(data.contentEquals(f.readBytes()))
        } finally { f.delete() }
    }

    @Test fun copyLimited_rejectsOverLimit() {
        val f = Files.createTempFile("muse", ".bin").toFile()
        try {
            val data = ByteArray(1000)
            val n = PluginPackageInstaller.copyLimited(ByteArrayInputStream(data), f, 500)
            assertEquals(-1L, n)
        } finally { f.delete() }
    }

    // ---- sha256 ----

    @Test fun sha256_knownVector() {
        val f = Files.createTempFile("muse", ".txt").toFile()
        try {
            f.writeText("abc")
            assertEquals(
                "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
                PluginPackageInstaller.sha256(f),
            )
        } finally { f.delete() }
    }

    // ---- manifest 解析 ----

    @Test fun manifest_parsesRhineSubset() {
        val json = """
        {
          "schemaVersion": 2, "apiVersion": "2.0", "id": "netease", "version": "2.1.8",
          "requiresHost": ">=2.0 <3.0", "kind": "official", "publisher": "Rhine Lab", "license": "MIT",
          "entry": { "file": "plugin.cjs", "sha256": "abc", "size": 12566006 },
          "files": [{ "path": "LICENSE", "sha256": "def", "size": 1470 }],
          "display": { "name": "网易云音乐", "order": 1 },
          "capabilities": { "search": true, "playback": true },
          "credentials": { "auth": { "anyOf": [{ "cookie": "MUSIC_U" }] } },
          "unknownField": "ignored"
        }
        """.trimIndent()
        val m = PluginManifest.json.decodeFromString(PluginManifest.serializer(), json)
        assertEquals("netease", m.id)
        assertEquals("2.1.8", m.version)
        assertEquals("plugin.cjs", m.entry.file)
        assertEquals(1, m.files.size)
        assertEquals("网易云音乐", m.display?.name)
        assertTrue(m.capabilities!!["search"].toString().toBoolean())
        assertTrue(PluginManifest.ID_PATTERN.matches(m.id))
        assertTrue(PluginManifest.VERSION_PATTERN.matches(m.version))
    }

    @Test fun manifest_rejectsBadIdAndVersion() {
        assertFalse(PluginManifest.ID_PATTERN.matches("NetEase"))
        assertFalse(PluginManifest.ID_PATTERN.matches("a".repeat(41)))
        assertFalse(PluginManifest.VERSION_PATTERN.matches("2.1"))
        assertFalse(PluginManifest.VERSION_PATTERN.matches("v2.1.8"))
        assertTrue(PluginManifest.VERSION_PATTERN.matches("2.1.8-beta.1"))
        assertTrue(PluginManifest.VERSION_PATTERN.matches("2.1.8+build.5"))
    }

    @Test fun manifest_rhineV2_runtimePlatforms() {
        val rymusic = """
        {
          "schemaVersion": 2, "apiVersion": "2.0", "id": "rymusic", "version": "0.5.4",
          "requiresHost": ">=2.0 <3.0", "requiresClient": ">=0.4.0",
          "entry": { "file": "plugin.cjs", "sha256": "abc", "size": 2880591 },
          "runtime": { "platforms": ["windows", "macos", "linux"], "hosting": ["module", "worker"] },
          "login": { "methods": { "id": "qr", "type": "qr", "label": "扫码" } },
          "operations": { "search": true, "playback": true }
        }
        """.trimIndent()
        val m = PluginManifest.json.decodeFromString(PluginManifest.serializer(), rymusic)
        assertEquals(listOf("windows", "macos", "linux"), PluginManifest.runtimePlatforms(m))
        assertTrue(PluginManifest.isRhineV2(m))
        // Rhine v2 的 login.methods 允许是单个对象（kugou/bodian/bilibili），而不是数组
        val methods = (m.login as JsonObject)["methods"] as JsonObject
        assertEquals("qr", (methods["id"] as JsonPrimitive).contentOrNull)
        assertTrue((m.operations?.get("search")?.toString()) == "true")

        val ours = """
        {
          "schemaVersion": 1, "apiVersion": "1.0", "id": "kugou", "version": "1.1.0",
          "requiresHost": ">=1.0",
          "entry": { "file": "plugin.js", "sha256": "abc", "size": 10 }
        }
        """.trimIndent()
        val local = PluginManifest.json.decodeFromString(PluginManifest.serializer(), ours)
        assertEquals(null, PluginManifest.runtimePlatforms(local))
        assertFalse(PluginManifest.isRhineV2(local))

        // 市场列表预筛：和安装器同一套判定，但只在列表上禁用按钮 + 显示原因
        assertEquals(MarketCompat.Incompatible("仅支持 windows / macos / linux"), PluginMarket.compatOf(m))
        assertEquals(MarketCompat.Ok, PluginMarket.compatOf(local))

        val futureHost = """
        {
          "schemaVersion": 2, "apiVersion": "2.0", "id": "future", "version": "1.0.0",
          "requiresHost": ">=3.0",
          "entry": { "file": "plugin.cjs", "sha256": "abc", "size": 10 }
        }
        """.trimIndent()
        assertEquals(
            MarketCompat.Incompatible("需要宿主 >=3.0"),
            PluginMarket.compatOf(PluginManifest.json.decodeFromString(PluginManifest.serializer(), futureHost)),
        )

        // 市场列表直接屏蔽不兼容条目（不是置灰显示）：Ok / Unknown 保留，Incompatible 移除
        val entries = listOf(
            MarketEntry(id = "rymusic", name = "rymusic", version = "0.5.4"),
            MarketEntry(id = "bilibili", name = "bilibili", version = "1.9.1"),
            MarketEntry(id = "unknown", name = "unknown", version = "1.0.0"),
        )
        val compat = mapOf(
            "rymusic" to MarketCompat.Incompatible("仅支持 windows / macos / linux"),
            "bilibili" to MarketCompat.Ok,
            "unknown" to MarketCompat.Unknown,
        )
        assertEquals(listOf("bilibili", "unknown"), PluginMarket.filterCompatible(entries, compat).map { it.id })
    }
}
