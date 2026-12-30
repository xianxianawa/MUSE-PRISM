package com.muse.core.plugin

import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URLConnection
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerialName
import kotlinx.serialization.json.Json
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** 市场索引里的一个插件（对齐 Rhine `index.json` 的条目） */
@Serializable
data class MarketEntry(
    val id: String,
    val name: String,
    val description: String = "",
    val version: String,
    val publisher: String? = null,
    val license: String? = null,
    /** 插件目录（相对市场根）；默认 plugins/<id> */
    val path: String? = null,
    val entry: MarketEntryRef? = null,
    val files: List<String> = emptyList(),
    /** 已发布条目可带的安装包附件；有则优先整体下载，没有则按 path + files 逐个拉 */
    @SerialName("package") val pkg: MarketPackage? = null,
) {
    val dir: String get() = path ?: "plugins/$id"
}

@Serializable
data class MarketEntryRef(val file: String)

@Serializable
data class MarketPackage(val url: String, val size: Long? = null, val sha256: String? = null)

@Serializable
private data class MarketIndex(val schemaVersion: Int = 1, val plugins: List<MarketEntry> = emptyList())

/** 单个插件的安装进度（字节） */
data class MarketInstallProgress(val id: String, val downloaded: Long, val total: Long?) {
    val fraction: Float? get() = total?.takeIf { it > 0 }?.let { downloaded.toFloat() / it }
}

sealed class MarketInstallState {
    data object Idle : MarketInstallState()
    data class Downloading(val progress: MarketInstallProgress) : MarketInstallState()
    data class Done(val id: String, val version: String, val replaced: Boolean) : MarketInstallState()
    data class Failed(val id: String, val message: String) : MarketInstallState()
}

class MarketException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** 市场条目与本机的兼容性（列表预筛；结论来自条目 manifest 的 runtime.platforms / requiresHost） */
sealed class MarketCompat {
    data object Unknown : MarketCompat()
    data object Ok : MarketCompat()
    /** 不兼容原因（如「仅支持桌面平台」），安装按钮禁用并显示它 */
    data class Incompatible(val reason: String) : MarketCompat()
}

/**
 * 插件市场（对齐 Rhine `MARKETPLACE.md` §1-2）：拉 index.json，下载 `.museplugin` 并交给
 * [PluginPackageInstaller] 做和本地导入完全相同的校验 + 安装。
 *
 * - 索引地址可通过 [DEFAULT_INDEX_URL] 以外的任意 URL 替换（本地联调给 `file://` 路径）
 * - 索引不可用时只影响市场面板，已安装插件照常工作
 * - `package` 附件优先（整体下载 + 可选 sha256 校验）；没有附件时按 `path + files` 逐个下载
 */
@Singleton
class PluginMarket @Inject constructor(
    private val installer: PluginPackageInstaller,
) {
    private val json = Json { ignoreUnknownKeys = true }

    private val _index = MutableStateFlow<Result<List<MarketEntry>>?>(null)
    /** 最近一次拉取结果；null = 还没拉过 */
    val index: StateFlow<Result<List<MarketEntry>>?> = _index.asStateFlow()

    private val _installing = MutableStateFlow<MarketInstallState>(MarketInstallState.Idle)
    val installing: StateFlow<MarketInstallState> = _installing.asStateFlow()

    /** entry id → 兼容性结论（含被屏蔽的条目，便于排查）；列表只保留兼容/未知的 */
    private val _compat = MutableStateFlow<Map<String, MarketCompat>>(emptyMap())
    val compat: StateFlow<Map<String, MarketCompat>> = _compat.asStateFlow()

    /** 用户自定义的市场地址（持久化由 app 层在启动时回填）；null = 用默认地址 */
    private val _customIndexUrl = MutableStateFlow<String?>(null)
    val customIndexUrl: StateFlow<String?> = _customIndexUrl.asStateFlow()
    /** 当前实际生效的索引地址：默认地址、上次成功的镜像，或用户自定义 */
    private val _indexUrl = MutableStateFlow(DEFAULT_INDEX_URL)
    val indexUrl: StateFlow<String> = _indexUrl.asStateFlow()
    /** refresh 的请求序号：只让最新一次 refresh 写 [index]，避免旧请求（如默认 GitHub 超时）覆盖新地址的成功结果 */
    private val refreshSeq = java.util.concurrent.atomic.AtomicInteger(0)

    /**
     * 设置市场索引地址（带 scheme 的绝对 URL 或 `file://` 本地路径）。
     * 空串 / 等于默认地址 → 回到默认（含镜像回退）；其它视为用户自定义，[customIndexUrl] 供 app 层持久化。
     */
    fun setIndexUrl(url: String): String {
        val trimmed = url.trim()
        val custom = trimmed.takeIf { it.isNotEmpty() && it != DEFAULT_INDEX_URL }
        _customIndexUrl.value = custom
        _indexUrl.value = custom ?: DEFAULT_INDEX_URL
        return custom ?: ""
    }

    /** 拉取索引；结果缓存到 [index]。失败不影响已安装插件 */
    suspend fun refresh(): List<MarketEntry> = withContext(Dispatchers.IO) {
        val seq = refreshSeq.incrementAndGet()
        val indexUrl = _indexUrl.value
        // 默认地址（jsDelivr）在部分网络可能不可达：依次尝试其余 jsDelivr 节点 → GitHub raw → Rhine 兜底。
        // 自定义地址（含 file:// 联调）只按用户填的来，不自动改写。
        // 默认地址族才走多候选：默认地址优先，其后把上次成功的镜像提到前面；
        // 自定义地址只按用户填的来，不自动改写
        val custom = _customIndexUrl.value
        val candidates = if (custom == null) {
            listOf(DEFAULT_INDEX_URL) + MIRROR_INDEX_URLS.sortedByDescending { it == indexUrl }
        } else {
            listOf(custom)
        }
        var raw: String? = null
        var workingUrl: String? = null
        var lastError: Exception? = null
        for (candidate in candidates) {
            try {
                raw = downloadText(URI.create(candidate).toURL(), TIMEOUT_MS)
                workingUrl = candidate
                break
            } catch (e: Exception) {
                lastError = e
            }
        }
        if (raw == null || workingUrl == null) {
            val e = lastError ?: IllegalStateException("未知错误")
            if (refreshSeq.get() == seq) _index.value = Result.failure(e)
            throw MarketException("读取市场索引失败：${e.message ?: e.javaClass.simpleName}", e)
        }
        // 记住实际可用的地址：后续按相对路径下载插件文件时以它为基址（UI 的「市场地址」也会显示它）。
        // 每次都先从 raw 开始试：镜像只是兜底，raw 恢复了就回去。
        _indexUrl.value = workingUrl
        val parsed = try {
            json.decodeFromString(MarketIndex.serializer(), raw)
        } catch (e: Exception) {
            if (refreshSeq.get() == seq) _index.value = Result.failure(e)
            throw MarketException("市场索引格式错误：${e.message}", e)
        }
        // 索引本身不带平台信息：并行预取各条目 manifest（10~20 KB）判定兼容性，
        // 不适配本机（如仅桌面平台 / 宿主要求不满足）的条目直接屏蔽，不进市场列表。
        val base = URI.create(workingUrl)
        val compat = coroutineScope {
            parsed.plugins.map { entry ->
                async(Dispatchers.IO) {
                    entry.id to (runCatching { checkCompat(entry, base) }.getOrNull() ?: MarketCompat.Unknown)
                }
            }.awaitAll().toMap()
        }
        if (refreshSeq.get() != seq) return@withContext parsed.plugins
        _compat.value = compat
        val visible = filterCompatible(parsed.plugins, compat)
        _index.value = Result.success(visible)
        visible
    }

    /** 读条目 manifest 判断兼容性；返回 null 表示 manifest 暂时读不到（不阻塞，当作未知） */
    private fun checkCompat(entry: MarketEntry, base: URI): MarketCompat? {
        val raw = downloadText(base.resolve("${entry.dir}/manifest.json").toURL(), COMPAT_TIMEOUT_MS)
        val manifest = try {
            PluginManifest.json.decodeFromString(PluginManifest.serializer(), raw)
        } catch (e: Exception) {
            return null
        }
        return compatOf(manifest)
    }

    companion object {
        /**
         * 默认市场地址：MUSE 自建插件市场（本仓库 `market/index-v6.json`，版本化文件名用于避开 jsDelivr
         * 对 @main 分支的旧缓存），走 gcore jsDelivr（国内通常可达、加载快）。
         * 内容：MUSE 官方插件 msr + Rhine 插件市场 MIT 插件的镜像（netease / qq / kugou / bodian / bilibili / rymusic），
         * 其中 bilibili / kugou / bodian / msr 是 MUSE 修复版（`market-overrides/`）。
         * 每个条目带 `package` 附件，整体下载 + sha256 校验；兼容性预筛读 `market/plugins/<id>/manifest.json`。
         */
        const val DEFAULT_INDEX_URL = "https://gcore.jsdelivr.net/gh/xianxianawa/MUSE-PRISM@main/market/index-v6.json"
        /**
         * 默认地址不可达时的候选：其余 jsDelivr 节点 → GitHub raw。
         * 不再兜底回 Rhine 官方市场：否则新装用户会在我们市场不可达时拿到上游旧版插件（含 B 站 1.9.1 的 412/403 问题）。
         * 自定义市场地址仍可手动填 Rhine 官方地址。
         */
        val MIRROR_INDEX_URLS = listOf(
            "https://testingcf.jsdelivr.net/gh/xianxianawa/MUSE-PRISM@main/market/index-v6.json",
            "https://fastly.jsdelivr.net/gh/xianxianawa/MUSE-PRISM@main/market/index-v6.json",
            "https://raw.githubusercontent.com/xianxianawa/MUSE-PRISM/main/market/index-v6.json",
        )
        private const val TIMEOUT_MS = 15_000
        /** 预取 manifest 的超时：失败只影响预筛结论（按钮照常可点，点下去仍走安装器的完整校验） */
        private const val COMPAT_TIMEOUT_MS = 8_000

        /**
         * 安装包附件（`packages/...`）的候选基址：默认市场下，先试当前生效的镜像，失败再换其余
         * jsDelivr 节点 / GitHub raw——避免某个节点缓存了旧包字节（大小或 sha256 不符）导致整次安装失败。
         * 用户自定义市场地址时只按用户填的基址下载，不擅自换源。
         */
        internal fun packageBaseCandidates(currentBase: URI, customMarket: Boolean): List<URI> {
            if (customMarket) return listOf(currentBase)
            val scheme = currentBase.scheme?.lowercase()
            if (scheme != "http" && scheme != "https") return listOf(currentBase)
            val currentDir = currentBase.toString().substringBeforeLast('/') + "/"
            val bases = mutableListOf(URI.create(currentDir))
            for (index in listOf(DEFAULT_INDEX_URL) + MIRROR_INDEX_URLS) {
                val base = URI.create(index.substringBeforeLast('/') + "/")
                if (bases.none { it.toString() == base.toString() }) bases += base
            }
            return bases
        }

        /** 从 manifest 得出兼容性结论；[PluginPackageInstaller] 安装时仍会做同样的检查并拒绝 */
        fun compatOf(m: PluginManifest): MarketCompat {
            val platforms = PluginManifest.runtimePlatforms(m)
            if (platforms != null && "android" !in platforms) {
                return MarketCompat.Incompatible("仅支持 ${platforms.joinToString(" / ")}")
            }
            if (!HostVersionRange.matches(m.requiresHost, PluginPackageInstaller.HOST_API)) {
                return MarketCompat.Incompatible("需要宿主 ${m.requiresHost}")
            }
            return MarketCompat.Ok
        }

        /** 市场列表只保留兼容（Ok）或无法判定（Unknown）的条目；不兼容的直接屏蔽 */
        fun filterCompatible(entries: List<MarketEntry>, compat: Map<String, MarketCompat>): List<MarketEntry> =
            entries.filter { compat[it.id] !is MarketCompat.Incompatible }
    }

    /**
     * 从市场安装 / 更新插件。下载中 [installing] 持续报进度；安装校验完全复用 [PluginPackageInstaller.install]。
     * 同一时刻只允许一个安装（Rhine：安装中重复点击会被拒绝）。
     */
    suspend fun install(entry: MarketEntry): PluginPackageInstaller.Installed = withContext(Dispatchers.IO) {
        if (_installing.value is MarketInstallState.Downloading) {
            throw MarketException("已有插件正在安装")
        }
        val base = URI.create(_indexUrl.value)
        // 一进入安装就标记 Downloading：既让 UI 显示进度/禁用重复点击，也挡住并发安装
        _installing.value = MarketInstallState.Downloading(MarketInstallProgress(entry.id, 0, null))
        try {
            val installed = if (entry.pkg?.url != null) {
                installFromPackage(entry, base)
            } else {
                installFromFiles(entry, base)
            }
            _installing.value = MarketInstallState.Done(entry.id, installed.manifest.version, installed.replaced)
            installed
        } catch (e: MarketException) {
            _installing.value = MarketInstallState.Failed(entry.id, e.message ?: "安装失败")
            throw e
        } catch (e: Exception) {
            val msg = e.message ?: e.javaClass.simpleName
            _installing.value = MarketInstallState.Failed(entry.id, msg)
            throw MarketException(msg, e)
        }
    }

    /** 有 `package` 附件：整体下载到缓存文件，校验 sha256 / size，再交给安装器 */
    private suspend fun installFromPackage(entry: MarketEntry, base: URI): PluginPackageInstaller.Installed {
        val pkg = entry.pkg!!
        // 默认市场：某个镜像缓存旧包字节时自动换下一个镜像重试（大小 / sha256 校验失败都算）。
        val urls = packageBaseCandidates(base)
            .map { it.resolve(pkg.url).toURL() }
            .distinctBy { it.toString() }
        val tmp = File.createTempFile("muse-plugin-", ".museplugin")
        var lastError: Exception? = null
        try {
            for (url in urls) {
                var downloaded = false
                try {
                    tmp.delete()
                    downloadToFile(url, tmp, entry.id, expectedSize = pkg.size)
                    if (pkg.sha256 != null && !pkg.sha256.equals(PluginPackageInstaller.sha256(tmp), ignoreCase = true)) {
                        throw MarketException("安装包校验失败（sha256 不匹配）")
                    }
                    downloaded = true
                    return installer.install(tmp.inputStream())
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    lastError = e
                    // 下载 / 校验失败：换下一个镜像；已通过校验但安装器拒绝时不再换源（字节已正确）
                    if (downloaded) throw e
                }
            }
            val err = lastError
            if (err is MarketException) throw err
            throw MarketException(err?.message ?: "安装包下载失败", err)
        } finally {
            tmp.delete()
        }
    }

    private fun packageBaseCandidates(currentBase: URI): List<URI> =
        packageBaseCandidates(currentBase, _customIndexUrl.value != null)

    /** 没有 `package`：按 Rhine 旧约定逐个下载 manifest + files 拼成 ZIP */
    private suspend fun installFromFiles(entry: MarketEntry, base: URI): PluginPackageInstaller.Installed {
        val entryFile = entry.entry?.file ?: "plugin.cjs"
        // 安装器要求 files[] 与 ZIP 内容一致，manifest 里也这么声明
        val files = (entry.files + entryFile).distinct()
        val tmp = File.createTempFile("muse-plugin-", ".museplugin")
        var downloaded = 0L
        try {
            ZipOutputStream(tmp.outputStream().buffered()).use { zip ->
                // 1. manifest.json：市场目录里放一份和包内完全相同的
                zip.putNextEntry(ZipEntry("manifest.json"))
                open(base.resolve("${entry.dir}/manifest.json").toURL(), TIMEOUT_MS).inputStream.use { it.copyTo(zip) }
                zip.closeEntry()
                // 2. 其余文件
                for (f in files) {
                    val name = PluginPackageInstaller.safeRelativePath(f) ?: throw MarketException("市场文件名非法：$f")
                    zip.putNextEntry(ZipEntry(name))
                    open(base.resolve("${entry.dir}/$name").toURL(), TIMEOUT_MS).inputStream.use { it.copyTo(zip) }
                    zip.closeEntry()
                    downloaded++
                    _installing.value = MarketInstallState.Downloading(
                        MarketInstallProgress(entry.id, downloaded, files.size.toLong()),
                    )
                }
            }
            return installer.install(tmp.inputStream())
        } finally {
            tmp.delete()
        }
    }

    private suspend fun downloadToFile(url: java.net.URL, out: File, id: String, expectedSize: Long?) {
        val conn = open(url, TIMEOUT_MS)
        val total = conn.contentLengthLong.takeIf { it > 0 } ?: expectedSize
        var read = 0L
        conn.inputStream.use { ins ->
            out.outputStream().use { os ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val n = ins.read(buf)
                    if (n < 0) break
                    read += n
                    os.write(buf, 0, n)
                    _installing.value = MarketInstallState.Downloading(MarketInstallProgress(id, read, total))
                }
            }
        }
        if (expectedSize != null && read != expectedSize) {
            throw MarketException("安装包大小不符（期望 $expectedSize，实际 $read）")
        }
    }

    private fun downloadText(url: java.net.URL, timeoutMs: Int): String =
        open(url, timeoutMs).getInputStream().bufferedReader().use { it.readText() }

    /** 打开连接；file:// 直接走文件，http(s) 设 UA（GitHub raw 对无 UA 请求偶发 403） */
    private fun open(url: java.net.URL, timeoutMs: Int): URLConnection {
        val conn = url.openConnection()
        conn.connectTimeout = timeoutMs
        conn.readTimeout = timeoutMs
        if (conn is HttpURLConnection) conn.setRequestProperty("User-Agent", "MUSE-Android/plugin-market")
        return conn
    }
}
