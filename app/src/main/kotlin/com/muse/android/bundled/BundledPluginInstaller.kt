package com.muse.android.bundled

import android.content.Context
import android.util.Log
import com.muse.core.plugin.PluginManifest
import com.muse.core.plugin.PluginRegistry
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.zip.ZipInputStream
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 随 APK 打包的 MUSE 官方音源插件（塞壬唱片 / 网易云 / QQ 音乐 / 酷狗音乐）。
 *
 * 首次启动时把 `assets/bundled-plugins/` 下的 `.museplugin` 自动安装到 `filesDir/plugins/`，
 * 这样用户直接安装 APK 即可使用四大在线音源，不需要再手动导入插件包。
 *
 * 规则：
 * - 仅当未安装，或内置版本高于已安装版本时才安装（不覆盖用户从市场/本地更新的版本）
 * - 用户曾禁用的插件：安装后仍保持禁用（disabled 状态由 PluginRegistry 持久化）
 * - 安装走与市场/本地导入完全相同的 [PluginRegistry.install] 校验流程
 */
@Singleton
class BundledPluginInstaller @Inject constructor(
    @ApplicationContext private val context: Context,
    private val pluginRegistry: PluginRegistry,
) {
    /** @return 本次新装/升级的插件 id 列表 */
    suspend fun ensureInstalled(): List<String> = withContext(Dispatchers.IO) {
        val names = runCatching { context.assets.list(DIR)?.toList().orEmpty() }.getOrDefault(emptyList())
        if (names.isEmpty()) return@withContext emptyList()

        val installed = runCatching { pluginRegistry.refresh() }.getOrDefault(emptyList())
            .associateBy { it.manifest.id }
        val installedNow = mutableListOf<String>()

        for (name in names.filter { it.endsWith(".museplugin") }.sorted()) {
            val header = readManifest(name)
            if (header == null) {
                Log.w(TAG, "skip invalid bundled plugin: $name")
                continue
            }
            val current = installed[header.id]
            if (current != null && compareVersions(header.version, current.manifest.version) <= 0) continue

            runCatching {
                context.assets.open("$DIR/$name").use { input ->
                    val result = pluginRegistry.install(input)
                    installedNow += result.manifest.id
                    Log.i(TAG, "installed bundled plugin: ${result.manifest.id} ${result.manifest.version}")
                }
            }.onFailure { e ->
                Log.w(TAG, "failed to install bundled plugin $name: ${e.message}")
            }
        }
        installedNow
    }

    /** 从 .museplugin（ZIP）只读 manifest.json，用于比较版本 */
    private fun readManifest(name: String): PluginManifest? = runCatching {
        var found: PluginManifest? = null
        context.assets.open("$DIR/$name").use { raw ->
            ZipInputStream(raw).use { zip ->
                var entry = zip.nextEntry
                while (entry != null) {
                    if (entry.name == "manifest.json") {
                        val text = zip.readBytes().toString(Charsets.UTF_8)
                        found = PluginManifest.json.decodeFromString(PluginManifest.serializer(), text)
                        break
                    }
                    entry = zip.nextEntry
                }
            }
        }
        found
    }.getOrNull()

    private fun compareVersions(a: String, b: String): Int {
        val pa = a.substringBefore('-').substringBefore('+').split('.').map { it.toIntOrNull() ?: 0 }
        val pb = b.substringBefore('-').substringBefore('+').split('.').map { it.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(pa.size, pb.size)) {
            val d = pa.getOrElse(i) { 0 }.compareTo(pb.getOrElse(i) { 0 })
            if (d != 0) return d
        }
        return 0
    }

    private companion object {
        const val DIR = "bundled-plugins"
        const val TAG = "MUSE-BUNDLED"
    }
}
