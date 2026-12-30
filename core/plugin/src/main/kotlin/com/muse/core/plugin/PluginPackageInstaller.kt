package com.muse.core.plugin

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import java.util.zip.ZipInputStream
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * `.museplugin` 安装器（ADR-014）。
 *
 * 校验顺序（任一失败即拒绝，不留残留）：
 * 1. ZIP 条目数 ≤ [MAX_ENTRIES]、总解压体积 ≤ [MAX_TOTAL_BYTES]、无路径穿越
 * 2. manifest.json 可解析、id/version 合法、requiresHost 与宿主兼容
 * 3. entry.file 与 files[] 的 SHA-256 / size 与 ZIP 内容一致
 * 4. 解压到 `plugins/.tmp-<id>/` → rename 到 `plugins/<id>/`（原子替换）
 */
@Singleton
class PluginPackageInstaller @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    sealed class InstallError(message: String) : Exception(message) {
        class BadPackage(message: String) : InstallError(message)
        class Incompatible(message: String) : InstallError(message)
        class Integrity(message: String) : InstallError(message)
    }

    data class Installed(val manifest: PluginManifest, val replaced: Boolean)

    val pluginsDir: File get() = File(context.filesDir, "plugins").apply { mkdirs() }

    /** 从任意输入流（SAF / 文件）安装。流会被关闭。 */
    suspend fun install(input: InputStream): Installed = withContext(Dispatchers.IO) {
        input.use { installFrom(it) }
    }

    fun uninstall(id: String): Boolean {
        val dir = File(pluginsDir, id)
        return dir.exists() && dir.deleteRecursively()
    }

    /** 扫描已安装且 manifest 完好的插件目录 */
    fun scan(): List<PluginManifest> = pluginsDir.listFiles()
        ?.filter { it.isDirectory && !it.name.startsWith(".") }
        ?.mapNotNull { dir ->
            val f = File(dir, "manifest.json")
            if (!f.exists()) return@mapNotNull null
            runCatching { PluginManifest.json.decodeFromString(PluginManifest.serializer(), f.readText()) }
                .getOrNull()
                ?.takeIf { it.id == dir.name }
        }
        ?.sortedBy { it.display?.order ?: Int.MAX_VALUE }
        ?: emptyList()

    private fun installFrom(input: InputStream): Installed {
        // 第一遍：读目录 + manifest + 校验，内容先落到 tmp
        val stagingRoot = File(pluginsDir, ".staging").apply { mkdirs() }
        val tmp = File(stagingRoot, "tmp-${System.nanoTime()}").apply { mkdirs() }
        try {
            var manifest: PluginManifest? = null
            var entries = 0
            var total = 0L
            val seen = HashMap<String, Long>()

            ZipInputStream(input).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    val name = entry.name
                    if (entry.isDirectory) { zip.closeEntry(); continue }
                    entries++
                    if (entries > MAX_ENTRIES) throw InstallError.BadPackage("文件数超过 $MAX_ENTRIES")
                    val safe = safeRelativePath(name) ?: throw InstallError.BadPackage("非法路径: $name")
                    if (seen.containsKey(safe)) throw InstallError.BadPackage("重复条目: $safe")

                    val target = File(tmp, safe)
                    target.parentFile?.mkdirs()
                    // 边写边计数，超限立即中止
                    val copied = copyLimited(zip, target, MAX_TOTAL_BYTES - total)
                    if (copied < 0) throw InstallError.BadPackage("解压体积超过 ${MAX_TOTAL_BYTES / 1024 / 1024} MB")
                    total += copied
                    seen[safe] = copied
                    zip.closeEntry()

                    if (safe == "manifest.json") {
                        manifest = parseManifest(target)
                    }
                }
            }

            val m = manifest ?: throw InstallError.BadPackage("缺少 manifest.json")
            if (!PluginManifest.ID_PATTERN.matches(m.id)) throw InstallError.BadPackage("非法插件 id: ${m.id}")
            if (!PluginManifest.VERSION_PATTERN.matches(m.version)) throw InstallError.BadPackage("非法版本号: ${m.version}")
            if (!HostVersionRange.matches(m.requiresHost, HOST_API)) {
                throw InstallError.Incompatible("插件要求宿主 ${m.requiresHost}，当前 $HOST_API")
            }
            // Rhine v2：runtime.platforms 明确不含 android 的插件（如 rymusic 只声明桌面平台）在 Android 上装不了
            val platforms = PluginManifest.runtimePlatforms(m)
            if (platforms != null && "android" !in platforms) {
                throw InstallError.Incompatible("插件不支持 Android（仅支持：${platforms.joinToString(" / ")}）")
            }

            // 第二遍：完整性
            val entryFile = File(tmp, safeRelativePath(m.entry.file) ?: throw InstallError.BadPackage("entry.file 非法"))
            if (!entryFile.isFile) throw InstallError.Integrity("入口文件不存在: ${m.entry.file}")
            verifyHash(entryFile, m.entry.sha256, m.entry.size, m.entry.file)
            for (f in m.files) {
                val path = safeRelativePath(f.path) ?: throw InstallError.BadPackage("files[].path 非法: ${f.path}")
                val file = File(tmp, path)
                if (!file.isFile) throw InstallError.Integrity("声明文件不存在: ${f.path}")
                verifyHash(file, f.sha256, f.size, f.path)
            }
            // ZIP 里不应有 manifest 未声明的可执行文件（防止夹带）
            val declared = (m.files.map { it.path } + m.entry.file + "manifest.json").toSet()
            seen.keys.forEach { p ->
                if (p !in declared && (p.endsWith(".js") || p.endsWith(".cjs") || p.endsWith(".mjs") || p.endsWith(".so"))) {
                    throw InstallError.BadPackage("包含未声明的可执行文件: $p")
                }
            }

            // 原子替换
            val final = File(pluginsDir, m.id)
            val replaced = final.exists()
            if (replaced) {
                val old = File(stagingRoot, "old-${m.id}")
                old.deleteRecursively()
                if (!final.renameTo(old)) throw InstallError.BadPackage("无法替换已安装的 ${m.id}（请先禁用后重试）")
            }
            if (!tmp.renameTo(final)) {
                throw InstallError.BadPackage("移动到插件目录失败")
            }
            return Installed(m, replaced)
        } finally {
            tmp.deleteRecursively()
            // 清理过期的 staging 残留
            stagingRoot.listFiles()?.filter { it.name.startsWith("old-") }?.forEach { it.deleteRecursively() }
        }
    }

    private fun parseManifest(file: File): PluginManifest = try {
        PluginManifest.json.decodeFromString(PluginManifest.serializer(), file.readText())
    } catch (e: Exception) {
        throw InstallError.BadPackage("manifest.json 无法解析: ${e.message}")
    }

    private fun verifyHash(file: File, expected: String, expectedSize: Long, label: String) {
        if (file.length() != expectedSize) throw InstallError.Integrity("$label 大小不符")
        val actual = sha256(file)
        if (!actual.equals(expected, ignoreCase = true)) throw InstallError.Integrity("$label SHA-256 不符")
    }

    companion object {
        /**
         * 宿主 API 版本。2.0 起兼容 Rhine v2 插件（manifest apiVersion 2.0 / requiresHost >=2.0 <3.0）；
         * 老插件写的 `requiresHost >=1.0` 按范围比较仍然通过。
         */
        const val HOST_API = "2.0"
        const val MAX_ENTRIES = 200
        const val MAX_TOTAL_BYTES = 64L * 1024 * 1024

        /** 只接受相对路径、无 `..`、无绝对路径、无反斜杠 */
        fun safeRelativePath(name: String): String? {
            if (name.isEmpty() || name.startsWith("/") || name.startsWith("\\") || name.contains("\\")) return null
            if (name.contains(':')) return null
            val parts = name.split('/')
            if (parts.any { it.isEmpty() || it == ".." || it == "." }) return null
            return parts.joinToString("/")
        }

        fun sha256(file: File): String {
            val md = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { ins ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val n = ins.read(buf)
                    if (n < 0) break
                    md.update(buf, 0, n)
                }
            }
            return md.digest().joinToString("") { "%02x".format(it) }
        }

        /** 最多复制 limit 字节；超限返回 -1 */
        fun copyLimited(ins: InputStream, out: File, limit: Long): Long {
            var total = 0L
            out.outputStream().use { os ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val n = ins.read(buf)
                    if (n < 0) break
                    total += n
                    if (total > limit) return -1
                    os.write(buf, 0, n)
                }
            }
            return total
        }
    }
}
