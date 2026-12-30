package com.muse.android.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VersionCompareTest {

    @Test
    fun newerPatchIsDetected() {
        assertTrue(compareVersions("0.2.1", "0.2.0") > 0)
        assertTrue(compareVersions("v0.2.1", "v0.2.0") > 0)
        assertTrue(compareVersions("0.3.0", "0.2.9") > 0)
        assertTrue(compareVersions("1.0.0", "0.99.99") > 0)
    }

    @Test
    fun numericPartsAreComparedAsNumbers() {
        assertTrue(compareVersions("0.10.0", "0.9.9") > 0)
        assertTrue(compareVersions("10.0.0", "9.0.0") > 0)
    }

    @Test
    fun sameVersionIsEqual() {
        assertEquals(0, compareVersions("0.2.0", "0.2.0"))
        assertEquals(0, compareVersions("v0.2.0", "0.2.0"))
        assertEquals(0, compareVersions("1.0", "1.0.0"))
    }

    @Test
    fun olderVersionIsOlder() {
        assertTrue(compareVersions("0.1.3", "0.2.0") < 0)
        assertTrue(compareVersions("v0.1.3", "v0.2.0") < 0)
    }

    @Test
    fun prereleaseAndBuildSuffixAreIgnored() {
        assertEquals(0, compareVersions("0.2.1-rc1", "0.2.1"))
        assertEquals(0, compareVersions("0.2.1+build5", "0.2.1"))
    }

    @Test
    fun githubReleaseUrl_triesMirrorsFirstThenOfficial() {
        val info = UpdateInfo(
            version = "0.2.3", tag = "v0.2.3", notes = "",
            apkUrl = "https://github.com/xianxianawa/MUSE-PRISM/releases/download/v0.2.3/PRISM-v0.2.3.apk",
            size = 54839211, sha256 = "53cf6638afc41f4e4b8c97fc47fe15f69b58b7fffcb3ccc594ac99b7dd5938c",
        )
        val urls = AppUpdater.downloadCandidates(info.apkUrl)
        // 第一个候选必须是镜像（国内直连 GitHub 慢），最后一个必须是官方直链（兜底）
        assertTrue(urls.first().startsWith("https://gh"))
        assertTrue(!urls.first().startsWith("https://github.com/"))
        assertEquals(info.apkUrl, urls.last())
        // 每个镜像都是「前缀 + 官方直链」
        urls.dropLast(1).forEach { assertTrue(it.endsWith(info.apkUrl)) }
        // 官方直链只出现一次（在最后）
        assertEquals(1, urls.count { it == info.apkUrl })
    }

    @Test
    fun nonGithubUrl_isUsedAsIsWithoutMirrors() {
        // 清单里给了自建 CDN / 其它地址：不套镜像，原样下载
        val info = UpdateInfo(version = "0.2.3", tag = "v0.2.3", notes = "", apkUrl = "https://cdn.example.com/prism.apk", size = 1, sha256 = null)
        assertEquals(listOf("https://cdn.example.com/prism.apk"), AppUpdater.downloadCandidates(info.apkUrl))
    }

    private fun info(version: String, sha256: String? = null) =
        UpdateInfo(version = version, tag = "v$version", notes = "", apkUrl = "https://github.com/x/y/releases/download/v$version/a.apk", size = 1, sha256 = sha256)

    @Test
    fun pickLatest_prefersHigherVersionWhenManifestIsStale() {
        // jsDelivr 缓存了旧清单：API 说 0.2.4、清单说 0.2.3 → 取 0.2.4，不能提示「已是最新」
        val api = info("0.2.4", sha256 = "aa")
        val stale = info("0.2.3", sha256 = "bb")
        assertEquals("0.2.4", AppUpdater.pickLatest(listOf(api, stale))?.version)
        assertEquals("0.2.4", AppUpdater.pickLatest(listOf(stale, api))?.version)
    }

    @Test
    fun pickLatest_comparesNumericallyNotLexically() {
        // 字符串序会把 "0.10.0" 排在 "0.9.0" 前面；必须按数字段比较
        assertTrue(compareVersions("0.10.0", "0.9.0") > 0)
        assertEquals("0.10.0", AppUpdater.pickLatest(listOf(info("0.9.0"), info("0.10.0")))?.version)
    }

    @Test
    fun pickLatest_sameVersionPrefersEntryWithSha256() {
        val withSha = info("0.2.3", sha256 = "53cf")
        val without = info("0.2.3", sha256 = null)
        assertEquals("53cf", AppUpdater.pickLatest(listOf(without, withSha))?.sha256)
        assertEquals("53cf", AppUpdater.pickLatest(listOf(withSha, without))?.sha256)
    }

    @Test
    fun pickLatest_emptyReturnsNull() {
        assertEquals(null, AppUpdater.pickLatest(emptyList()))
    }
}
