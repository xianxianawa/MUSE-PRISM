package com.muse.core.plugin

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/** 已安装插件 + 启用状态 */
data class InstalledPlugin(
    val manifest: PluginManifest,
    val enabled: Boolean,
    val dir: File,
)

/**
 * 插件注册表（ADR-014）：扫描 `filesDir/plugins/<id>/`、读写 `plugins-state.json` 的启停列表。
 * 安装/卸载/启停后 [revision] 递增，监听方（ProviderRegistry / Node worker）据此重新加载。
 */
@Singleton
class PluginRegistry @Inject constructor(
    @ApplicationContext private val context: Context,
    private val installer: PluginPackageInstaller,
) {
    @Serializable
    private data class StateFile(val disabled: Set<String> = emptySet())

    private val stateFile = File(context.filesDir, "plugins-state.json")
    private val mutex = Mutex()
    private val _plugins = MutableStateFlow<List<InstalledPlugin>>(emptyList())
    val plugins: StateFlow<List<InstalledPlugin>> = _plugins.asStateFlow()

    private val _revision = MutableStateFlow(0)
    val revision: StateFlow<Int> = _revision.asStateFlow()

    private var disabled: Set<String> = emptySet()
    private var loaded = false

    /** 重新扫描磁盘；首次调用会读取 state 文件 */
    suspend fun refresh(): List<InstalledPlugin> = withContext(Dispatchers.IO) {
        mutex.withLock {
            if (!loaded) {
                disabled = runCatching {
                    Json.decodeFromString(StateFile.serializer(), stateFile.readText()).disabled
                }.getOrDefault(emptySet())
                loaded = true
            }
            val list = installer.scan().map { InstalledPlugin(it, it.id !in disabled, File(installer.pluginsDir, it.id)) }
            _plugins.value = list
            _revision.value++
            list
        }
    }

    suspend fun install(input: java.io.InputStream): PluginPackageInstaller.Installed = withContext(Dispatchers.IO) {
        mutex.withLock { installer.install(input) }.also { refresh() }
    }

    suspend fun uninstall(id: String): Boolean = withContext(Dispatchers.IO) {
        mutex.withLock {
            val ok = installer.uninstall(id)
            if (ok && id in disabled) {
                disabled = disabled - id
                persistLocked()
            }
            ok
        }.also { removed ->
            if (removed) refresh()
        }
    }

    suspend fun setEnabled(id: String, enabled: Boolean) = withContext(Dispatchers.IO) {
        mutex.withLock {
            disabled = if (enabled) disabled - id else disabled + id
            persistLocked()
        }.also { refresh() }
    }

    val enabled: List<InstalledPlugin> get() = _plugins.value.filter { it.enabled }

    fun find(id: String): InstalledPlugin? = _plugins.value.firstOrNull { it.manifest.id == id }

    private fun persistLocked() {
        stateFile.writeText(Json.encodeToString(StateFile.serializer(), StateFile(disabled)))
    }
}
