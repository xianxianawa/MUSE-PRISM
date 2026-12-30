package com.muse.android.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import android.provider.Settings
import androidx.core.content.FileProvider
import com.muse.android.BuildConfig
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject

/** 一次检查更新拿到的版本信息（来自 GitHub Release 或仓库 update.json 清单） */
data class UpdateInfo(
    /** 不带 v 前缀的版本号，如 "0.2.1" */
    val version: String,
    val tag: String,
    val notes: String,
    val apkUrl: String,
    val size: Long,
    val sha256: String?,
    val publishedAt: String? = null,
)

sealed interface UpdateCheckResult {
    data class Available(val info: UpdateInfo) : UpdateCheckResult
    data object UpToDate : UpdateCheckResult
}

/**
 * App 内检查更新：查 GitHub 最新 Release → 下载 APK（校验 SHA-256）→ 拉起系统安装界面覆盖升级。
 * 覆盖安装与手动下载 APK 一样保留登录、插件和设置（同一签名）。
 */
@Singleton
class AppUpdater @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    private val client = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    fun currentVersion(): String = BuildConfig.VERSION_NAME

    /**
     * 检查更新：GitHub API（权威、无缓存延迟）与仓库 update.json 清单（jsDelivr 国内直连快、不受 API 限流）
     * 并发请求，取两者中版本更高的那个——既不受 jsDelivr 对 @main 的缓存滞后影响（新版本刚发布也能查到），
     * 也不会因为国内直连 api.github.com 超时让用户干等。两边都失败才报错。
     */
    suspend fun check(): UpdateCheckResult = withContext(Dispatchers.IO) {
        // 两路并发：国内直连 api.github.com 可能要等满超时才失败，不能让它挡住清单那一路
        val errors = java.util.Collections.synchronizedList(mutableListOf<Throwable>())
        val results = coroutineScope {
            val api = async {
                try {
                    fetchFromGithubApi()
                } catch (e: Exception) {
                    errors += e
                    null
                }
            }
            val manifest = async {
                for (url in MANIFEST_URLS) {
                    try {
                        return@async fetchFromManifest(url)
                    } catch (e: Exception) {
                        errors += e
                    }
                }
                null
            }
            listOfNotNull(api.await(), manifest.await())
        }
        // 清单可能被 CDN 缓存住旧版本；API 不会被缓存。版本不同时取高的，避免「刚发布却提示已是最新」；
        // 版本相同时优先 API 那份（带 Release 附件的 sha256 digest，校验更可信）
        val latest = pickLatest(results) ?: throw IOException("检查更新失败：${errors.lastOrNull()?.message ?: "无法连接服务器"}")
        if (compareVersions(latest.version, currentVersion()) > 0) UpdateCheckResult.Available(latest) else UpdateCheckResult.UpToDate
    }

    /** 下载 APK 到 cache/updates，校验大小与 SHA-256；失败会删掉半截文件并抛异常 */
    suspend fun download(
        info: UpdateInfo,
        onProgress: (downloaded: Long, total: Long) -> Unit,
        onSourceChanged: (attempt: Int, total: Int) -> Unit = { _, _ -> },
    ): File =
        withContext(Dispatchers.IO) {
            val dir = File(context.cacheDir, "updates").apply { mkdirs() }
            dir.listFiles()?.forEach { it.delete() }
            val name = info.apkUrl.substringAfterLast('/').substringBefore('?')
                .takeIf { it.endsWith(".apk", ignoreCase = true) && it.length < 80 }
                ?: "PRISM-${info.version}.apk"
            val out = File(dir, name)
            try {
                // 国内直连 GitHub Release 往往只有几十 KB/s 甚至超时：先走国内加速镜像，失败 / 太慢 / 校验不符再换下一个，
                // 官方直链始终作为兜底。镜像只是传输通道——大小 + SHA-256 必须与 GitHub 发布信息一致才会安装。
                var lastError: IOException? = null
                val candidates = downloadCandidates(info)
                for ((index, url) in candidates.withIndex()) {
                    Log.i(TAG, "update download attempt ${index + 1}/${candidates.size}: ${hostOf(url)}")
                    try {
                        downloadFrom(url, info, out, onProgress)
                        verify(out, info)
                        Log.i(TAG, "update download ok from ${hostOf(url)} (${out.length()} B)")
                        return@withContext out
                    } catch (e: IOException) {
                        lastError = e
                        runCatching { out.delete() }
                        Log.w(TAG, "update download failed from ${hostOf(url)}: ${e.message}")
                        // 换源：进度从 0 重新开始，让 UI 知道（否则进度条会停在上一源的半截位置）
                        onProgress(0L, info.size)
                        onSourceChanged(index + 2, candidates.size)
                    }
                }
                throw IOException("下载失败（已尝试 ${candidates.size} 个下载源）：${lastError?.message ?: "网络不可用"}", lastError)
            } catch (e: Exception) {
                runCatching { out.delete() }
                throw e
            }
        }

    /**
     * APK 下载候选地址：国内加速镜像在前、GitHub 官方直链兜底。
     * 只对 `github.com/.../releases/download/...` 形式的官方地址套镜像；清单里若已是自定义地址（如自建 CDN）则原样优先。
     */
    internal fun downloadCandidates(info: UpdateInfo): List<String> = downloadCandidates(info.apkUrl)

    /** 从单个地址下载到 [out]；起连超过 [CONNECT_TIMEOUT_S]、中途停滞超过 [STALL_TIMEOUT_S] 都视为该源不可用 */
    private fun downloadFrom(url: String, info: UpdateInfo, out: File, onProgress: (downloaded: Long, total: Long) -> Unit) {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", "PRISM-Android/${BuildConfig.VERSION_NAME}")
            .header("Accept", "application/octet-stream")
            .build()
        val downloader = client.newBuilder()
            .connectTimeout(CONNECT_TIMEOUT_S, TimeUnit.SECONDS)
            .readTimeout(STALL_TIMEOUT_S, TimeUnit.SECONDS)
            .build()
        downloader.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("下载失败：HTTP ${response.code}")
            val body = response.body ?: throw IOException("下载失败：响应为空")
            // 加速站限流 / 防护页会以 200 返回 HTML：不是 APK 就立刻换源，不浪费一次完整下载
            val contentType = body.contentType()?.toString().orEmpty()
            if (contentType.startsWith("text/") || contentType.contains("json")) {
                throw IOException("下载源返回了网页而非安装包（$contentType）")
            }
            // 有些镜像不回 Content-Length；用发布信息里的 size 兜底，进度条才不会一直 0%
            val total = body.contentLength().takeIf { it > 0 } ?: info.size
            body.byteStream().use { input ->
                out.outputStream().use { os ->
                    val buf = ByteArray(64 * 1024)
                    var downloaded = 0L
                    var lastReport = 0L
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        os.write(buf, 0, n)
                        downloaded += n
                        if (downloaded - lastReport >= 256 * 1024) {
                            lastReport = downloaded
                            onProgress(downloaded, total)
                        }
                    }
                    onProgress(downloaded, total)
                }
            }
        }
    }

    /** 校验已下载文件与发布信息一致；任何一项不符都抛 [IOException] 让调用方换源 */
    private fun verify(out: File, info: UpdateInfo) {
        val expectedSize = info.size
        if (expectedSize > 0 && out.length() != expectedSize) {
            throw IOException("下载不完整（${out.length()} / $expectedSize 字节）")
        }
        val expectedSha = info.sha256?.lowercase()?.takeIf { it.isNotBlank() }
        if (expectedSha != null && sha256(out) != expectedSha) {
            throw IOException("安装包校验失败（SHA-256 不匹配）")
        }
    }

    fun canInstallPackages(): Boolean = runCatching { context.packageManager.canRequestPackageInstalls() }.getOrDefault(true)

    /** 跳转系统「允许安装未知应用」开关页（Android 8+） */
    fun installPermissionIntent(): Intent =
        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    /** 拉起系统安装界面（FileProvider 授权读缓存目录里的 APK） */
    fun installIntent(apk: File): Intent {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", apk)
        return Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    private fun fetchFromGithubApi(): UpdateInfo {
        val request = Request.Builder()
            .url(GITHUB_LATEST_API)
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "PRISM-Android/${BuildConfig.VERSION_NAME}")
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("GitHub API HTTP ${response.code}")
            val text = response.body?.string() ?: throw IOException("GitHub API 空响应")
            val json = JSONObject(text)
            val tag = json.optString("tag_name").trim()
            val assets = json.optJSONArray("assets") ?: throw IOException("Release 没有附件")
            var chosen: JSONObject? = null
            for (i in 0 until assets.length()) {
                val a = assets.getJSONObject(i)
                val name = a.optString("name")
                if (!name.endsWith(".apk", ignoreCase = true)) continue
                if (chosen == null || name.startsWith("PRISM-") || name.startsWith("MUSE-PRISM-")) chosen = a
                if (name.startsWith("PRISM-") || name.startsWith("MUSE-PRISM-")) break
            }
            val asset = chosen ?: throw IOException("Release 里没有 APK")
            val url = asset.optString("browser_download_url")
            if (url.isBlank()) throw IOException("APK 下载地址为空")
            val version = tag.removePrefix("v").removePrefix("V").ifBlank { currentVersion() }
            return UpdateInfo(
                version = version,
                tag = if (tag.isBlank()) "v$version" else tag,
                notes = json.optString("body"),
                apkUrl = url,
                size = asset.optLong("size"),
                sha256 = asset.optString("digest").takeIf { it.startsWith("sha256:") }?.removePrefix("sha256:"),
                publishedAt = json.optString("published_at").takeIf { it.isNotBlank() },
            )
        }
    }

    private fun fetchFromManifest(url: String): UpdateInfo {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", "PRISM-Android/${BuildConfig.VERSION_NAME}")
            .header("Cache-Control", "no-cache")
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
            val text = response.body?.string() ?: throw IOException("空响应")
            val json = JSONObject(text)
            val version = json.optString("version").trim().removePrefix("v").removePrefix("V")
            val apkUrl = json.optString("apkUrl")
            if (version.isBlank() || apkUrl.isBlank()) throw IOException("更新清单格式不正确")
            return UpdateInfo(
                version = version,
                tag = json.optString("tag", "v$version"),
                notes = json.optString("notes"),
                apkUrl = apkUrl,
                size = json.optLong("size"),
                sha256 = json.optString("sha256").takeIf { it.isNotBlank() },
                publishedAt = json.optString("publishedAt").takeIf { it.isNotBlank() },
            )
        }
    }

    companion object {
        const val GITHUB_LATEST_API = "https://api.github.com/repos/xianxianawa/MUSE-PRISM/releases/latest"
        /** GitHub API 不可达时回退的静态更新清单（每次发版同步更新仓库根的 update.json） */
        val MANIFEST_URLS = listOf(
            "https://gcore.jsdelivr.net/gh/xianxianawa/MUSE-PRISM@main/update.json",
            "https://testingcf.jsdelivr.net/gh/xianxianawa/MUSE-PRISM@main/update.json",
            "https://fastly.jsdelivr.net/gh/xianxianawa/MUSE-PRISM@main/update.json",
            "https://raw.githubusercontent.com/xianxianawa/MUSE-PRISM/main/update.json",
        )

        /** 纯函数版（单元测试用）：给定官方 APK 直链，返回「镜像… + 官方」的尝试顺序 */
        internal fun downloadCandidates(apkUrl: String): List<String> {
            val official = apkUrl.trim()
            if (!GITHUB_RELEASE_PATTERN.containsMatchIn(official)) return listOf(official)
            return RELEASE_MIRRORS.map { it + official } + official
        }

        /**
         * GitHub API 与 update.json 清单两路结果取其一：版本不同取更高的（清单可能被 CDN 缓存住旧版本）；
         * 版本相同时优先带 sha256 的（API 的 Release digest），其次优先 API 来源。
         */
        internal fun pickLatest(results: List<UpdateInfo>): UpdateInfo? =
            results.maxWithOrNull(
                Comparator<UpdateInfo> { a, b -> compareVersions(a.version, b.version) }
                    // 同版本：有 sha256 的排前面（isNullOrBlank 为 false 的更大）
                    .thenComparator { a, b -> b.sha256.isNullOrBlank().compareTo(a.sha256.isNullOrBlank()) },
            )

        /** 日志用：只记主机名，不把完整签名 URL 写进 logcat */
        private fun hostOf(url: String): String = runCatching { java.net.URI(url).host ?: url }.getOrDefault(url)

        private const val TAG = "PRISM-Update"
        /** GitHub Release 资产直链（`github.com/<owner>/<repo>/releases/download/<tag>/<file>`） */
        private val GITHUB_RELEASE_PATTERN = Regex("""^https://github\.com/[^/\s]+/[^/\s]+/releases/download/[^/\s]+/[^/\s]+\.apk$""", RegexOption.IGNORE_CASE)
        /**
         * 国内可达的 GitHub Release 加速镜像（前缀式：拼接在官方直链前）。顺序即尝试顺序；
         * 都是第三方公益站点，随时可能下线 / 限速，所以下载失败、停滞或校验不符都会自动换下一个，最后回官方直链。
         * 2026-12-31 国内直连实测（52 MB APK 首兆）：gh-proxy.org ≈ 200 KB/s、首字节 1.3 s；
         * ghfast.top / gh-proxy.com / moeyy / llkk 握手或读取超时；官方直连 ≈ 17 KB/s。顺序按实测速度排。
         */
        private val RELEASE_MIRRORS = listOf(
            "https://gh-proxy.org/",
            "https://gh-proxy.com/",
            "https://ghfast.top/",
            "https://ghproxy.net/",
        )
        /** 起连超时：镜像站挂了要在几秒内感知到，不能让用户对着 0% 等 */
        private const val CONNECT_TIMEOUT_S = 8L
        /** 停滞超时：连续这么久没收到任何字节就判定该源太慢，换下一个 */
        private const val STALL_TIMEOUT_S = 20L

        private fun sha256(file: File): String {
            val md = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buf = ByteArray(256 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    md.update(buf, 0, n)
                }
            }
            return md.digest().joinToString("") { "%02x".format(it) }
        }
    }
}

/**
 * 比较版本号：`v0.2.1` > `0.2.0`，`0.10.0` > `0.9.9`，`1.0` == `1.0.0`。
 * 返回 >0 表示 [a] 比 [b] 新；忽略 `-rc1` 之类的后缀（稳定版 Release 不使用预发布）。
 */
fun compareVersions(a: String, b: String): Int {
    fun parts(s: String): List<Int> = s.trim()
        .removePrefix("v").removePrefix("V")
        .substringBefore('-').substringBefore('+')
        .split('.')
        .map { it.toIntOrNull() ?: 0 }
    val pa = parts(a)
    val pb = parts(b)
    val n = maxOf(pa.size, pb.size)
    for (i in 0 until n) {
        val x = pa.getOrElse(i) { 0 }
        val y = pb.getOrElse(i) { 0 }
        if (x != y) return x.compareTo(y)
    }
    return 0
}
