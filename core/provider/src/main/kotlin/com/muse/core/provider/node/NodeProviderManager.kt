package com.muse.core.provider.node

import com.muse.core.noderuntime.CredentialSource
import com.muse.core.noderuntime.DefaultNodeBridge
import com.muse.core.noderuntime.NodeRuntime
import com.muse.core.plugin.PluginRegistry
import com.muse.core.provider.CredentialStore
import com.muse.core.provider.ProviderRegistry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 把已启用的 Node 插件同步为 [NodeProvider] 注册到 [ProviderRegistry]。
 *
 * 监听 [PluginRegistry.revision]：安装 → register，禁用/卸载 → unregister。
 * 每个插件一个 [DefaultNodeBridge]，共享同一个 [NodeRuntime]。
 */
@Singleton
class NodeProviderManager @Inject constructor(
    private val runtime: NodeRuntime,
    private val pluginRegistry: PluginRegistry,
    private val providerRegistry: ProviderRegistry,
    credentialStore: CredentialStore,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val mutex = Mutex()
    private val registered = HashMap<String, NodeProvider>()
    /** 已注册插件当时的目录 mtime（重新安装同版本也会变，用来触发 worker 重扫 + 重新注册） */
    private val registeredStamp = HashMap<String, Long>()

    private val credentialSource = object : CredentialSource {
        override fun get(providerId: String, field: String): String? = credentialStore.get(providerId, field)
        override fun put(providerId: String, field: String, value: String) = credentialStore.put(providerId, field, value)
        override fun all(providerId: String): Map<String, String> = credentialStore.all(providerId)
    }

    fun start() {
        scope.launch {
            pluginRegistry.refresh()
            pluginRegistry.revision.collect { sync() }
        }
    }

    /** 立即按当前插件状态同步一次（测试/手动刷新用） */
    suspend fun sync() = mutex.withLock {
        val enabled = pluginRegistry.enabled
        val enabledIds = enabled.map { it.manifest.id }.toSet()
        // 先移除不再启用的
        registered.keys.filter { it !in enabledIds }.forEach { id ->
            registered.remove(id)
            registeredStamp.remove(id)
            providerRegistry.unregister(id)
        }
        // 需要（重新）注册的：新增 / 版本变化 / 重新安装（目录 mtime 变化）
        val pending = enabled.filter { plugin ->
            val id = plugin.manifest.id
            val old = registered[id]
            old == null ||
                old.descriptor.version != plugin.manifest.version ||
                registeredStamp[id] != plugin.dir.lastModified()
        }
        if (pending.isEmpty()) return@withLock
        // 只有 worker 已经在跑时才需要 reload（启动首次加载由 worker 自己扫盘，避免白重扫一遍大插件）
        val wasReady = runtime.isReady.value
        waitForReady()
        if (wasReady && runtime.isReady.value) {
            runtime.reloadPlugins()
            waitForReady()
        }
        pending.forEach { plugin ->
            val id = plugin.manifest.id
            registered.remove(id)?.let { providerRegistry.unregister(id) }
            // Rhine v2 插件自己管理不透明 cookie 罐（可能含 __qqSessions / __kugou 这类复合值），整体透传
            val rhine = com.muse.core.plugin.PluginManifest.isRhineV2(plugin.manifest)
            val fields = if (rhine) {
                null
            } else {
                NodeProvider.extractCredentialFields(plugin.manifest.credentials)
            }
            // Rhine v2 的合集详情会一次拉完整曲目（netease/QQ 可能翻多页），15 s 不够用
            val bridge = DefaultNodeBridge(
                runtime,
                id,
                credentialSource,
                fields,
                timeoutMs = if (rhine) 30_000L else NodeRuntime.DEFAULT_TIMEOUT_MS,
            )
            val provider = NodeProvider.fromManifest(plugin.manifest, bridge)
            registered[id] = provider
            registeredStamp[id] = plugin.dir.lastModified()
            providerRegistry.register(provider)
        }
    }

    private suspend fun waitForReady() {
        repeat(120) { if (runtime.isReady.value) return; kotlinx.coroutines.delay(250) }
    }
}
