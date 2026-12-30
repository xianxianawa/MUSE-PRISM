package com.muse.android.update

import android.content.Context
import android.content.Intent
import android.net.Uri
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
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    fun currentVersion(): String = BuildConfig.VERSION_NAME

    /** 检查更新：优先 GitHub API（权威、无缓存延迟），失败时回退到仓库里的 update.json 清单（jsDelivr / raw） */
    suspend fun check(): UpdateCheckResult = withContext(Dispatchers.IO) {
        var lastError: Throwable? = null
        var info: UpdateInfo? = null
        try {
            info = fetchFromGithubApi()
        } catch (e: Exception) {
            lastError = e
        }
        if (info == null) {
            for (url in MANIFEST_URLS) {
                try {
                    info = fetchFromManifest(url)
                    break
                } catch (e: Exception) {
                    lastError = e
                }
            }
        }
        val latest = info ?: throw IOException("检查更新失败：${lastError?.message ?: "无法连接服务器"}")
        if (compareVersions(latest.version, currentVersion()) > 0) UpdateCheckResult.Available(latest) else UpdateCheckResult.UpToDate
    }

    /** 下载 APK 到 cache/updates，校验大小与 SHA-256；失败会删掉半截文件并抛异常 */
    suspend fun download(info: UpdateInfo, onProgress: (downloaded: Long, total: Long) -> Unit): File =
        withContext(Dispatchers.IO) {
            val dir = File(context.cacheDir, "updates").apply { mkdirs() }
            dir.listFiles()?.forEach { it.delete() }
            val name = info.apkUrl.substringAfterLast('/').substringBefore('?')
                .takeIf { it.endsWith(".apk", ignoreCase = true) && it.length < 80 }
                ?: "PRISM-${info.version}.apk"
            val out = File(dir, name)
            try {
                val request = Request.Builder()
                    .url(info.apkUrl)
                    .header("User-Agent", "PRISM-Android/${BuildConfig.VERSION_NAME}")
                    .header("Accept", "application/octet-stream")
                    .build()
                val downloader = client.newBuilder()
                    .connectTimeout(15, TimeUnit.SECONDS)
                    .readTimeout(90, TimeUnit.SECONDS)
                    .build()
                downloader.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) throw IOException("下载失败：HTTP ${response.code}")
                    val body = response.body ?: throw IOException("下载失败：响应为空")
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
                val expectedSize = info.size
                if (expectedSize > 0 && out.length() != expectedSize) {
                    throw IOException("下载不完整（${out.length()} / $expectedSize 字节），请重试")
                }
                val expectedSha = info.sha256?.lowercase()?.takeIf { it.isNotBlank() }
                if (expectedSha != null && sha256(out) != expectedSha) {
                    throw IOException("安装包校验失败（SHA-256 不匹配），已删除，请重试")
                }
                out
            } catch (e: Exception) {
                runCatching { out.delete() }
                throw e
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
