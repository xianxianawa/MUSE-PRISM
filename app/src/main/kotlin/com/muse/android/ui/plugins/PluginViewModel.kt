package com.muse.android.ui.plugins

import android.app.Application
import android.net.Uri
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.muse.core.model.EntityKind
import com.muse.core.model.ProviderAccount
import com.muse.core.noderuntime.NodeRuntime
import com.muse.core.noderuntime.NodeProtocol
import com.muse.core.plugin.InstalledPlugin
import com.muse.core.plugin.MarketEntry
import com.muse.core.plugin.MarketCompat
import com.muse.core.plugin.MarketInstallState
import com.muse.core.plugin.PluginMarket
import com.muse.core.plugin.PluginPackageInstaller
import com.muse.core.plugin.PluginRegistry
import com.muse.core.provider.CredentialStore
import com.muse.core.provider.ProviderRegistry
import com.muse.core.provider.ProviderState
import com.muse.android.prefs.SettingsRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.serialization.json.booleanOrNull
import javax.inject.Inject

data class PluginUiMessage(val text: String, val isError: Boolean = false)

@HiltViewModel
class PluginViewModel @Inject constructor(
    private val app: Application,
    private val pluginRegistry: PluginRegistry,
    private val market: PluginMarket,
    private val providerRegistry: ProviderRegistry,
    private val runtime: NodeRuntime,
    private val settings: SettingsRepository,
    private val audit: ProviderAudit,
    private val credentialStore: CredentialStore,
) : ViewModel() {

    val plugins: StateFlow<List<InstalledPlugin>> = pluginRegistry.plugins
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val providerStatus = providerRegistry.status

    /** providerId → 账号（null = 未登录）。登录页返回 / 插件列表变化时刷新 */
    private val _accounts = MutableStateFlow<Map<String, ProviderAccount?>>(emptyMap())
    val accounts: StateFlow<Map<String, ProviderAccount?>> = _accounts.asStateFlow()

    private val _message = MutableStateFlow<PluginUiMessage?>(null)
    val message: StateFlow<PluginUiMessage?> = _message.asStateFlow()

    private val _nodeInfo = MutableStateFlow("Node 启动中…")
    val nodeInfo: StateFlow<String> = _nodeInfo.asStateFlow()

    private val _searchResult = MutableStateFlow<String?>(null)
    val searchResult: StateFlow<String?> = _searchResult.asStateFlow()

    // ---- 阶段二验收（debug 面板，ADR-029）----

    /** providerId → 报告；正在跑的 providerId 在 [auditRunning] 里 */
    private val _auditReports = MutableStateFlow<Map<String, ProviderAudit.Report>>(emptyMap())
    val auditReports: StateFlow<Map<String, ProviderAudit.Report>> = _auditReports.asStateFlow()

    private val _auditRunning = MutableStateFlow<Set<String>>(emptySet())
    val auditRunning: StateFlow<Set<String>> = _auditRunning.asStateFlow()

    private val _auditLog = MutableStateFlow("")
    val auditLog: StateFlow<String> = _auditLog.asStateFlow()

    /** 对单个 provider 跑 12 项验收；结果同时写入 logcat（tag MUSE-AUDIT）便于导出 */
    fun runAudit(providerId: String) {
        if (providerId in _auditRunning.value) return
        viewModelScope.launch {
            _auditRunning.value = _auditRunning.value + providerId
            try {
                val r = audit.run(providerId)
                _auditReports.value = _auditReports.value + (providerId to r)
                val line = audit.summarize(r)
                _auditLog.value = (_auditLog.value + "\n" + line).trim()
                Log.i("MUSE-AUDIT", line)
            } finally {
                _auditRunning.value = _auditRunning.value - providerId
            }
        }
    }

    /** 对所有 READY 的 provider 依次跑（串行，避免并发把上游打限流） */
    fun runAuditAll() {
        val ready = providerRegistry.status.value
            .filter { it.value.state == ProviderState.READY }.keys
            .filter { it !in _auditRunning.value }
        if (ready.isEmpty()) return
        viewModelScope.launch {
            _auditRunning.value = _auditRunning.value + ready
            try {
                val reports = ready.map { audit.run(it) }
                _auditReports.value = _auditReports.value + reports.associateBy { it.providerId }
                val text = reports.joinToString("\n\n") { audit.summarize(it) }
                _auditLog.value = (_auditLog.value + "\n" + text).trim()
                Log.i("MUSE-AUDIT", "\n" + text)
            } finally {
                _auditRunning.value = _auditRunning.value - ready.toSet()
            }
        }
    }

    fun clearAuditLog() { _auditLog.value = "" }

    // ---- 插件市场 ----

    val marketIndex: StateFlow<Result<List<MarketEntry>>?> = market.index
    val marketInstalling: StateFlow<MarketInstallState> = market.installing
    val marketCompat: StateFlow<Map<String, MarketCompat>> = market.compat
    val isCustomMarketUrl: StateFlow<Boolean> = market.customIndexUrl
        .map { it != null }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)
    val marketUrl: StateFlow<String> = market.indexUrl

    private val _marketLoading = MutableStateFlow(false)
    val marketLoading: StateFlow<Boolean> = _marketLoading.asStateFlow()
    /** refresh 请求序号：并发的刷新只有最后一次能落下 loading=false，避免先返回的把状态提前清掉 */
    private val marketLoadingSeq = java.util.concurrent.atomic.AtomicInteger(0)
    /** 启动时回填自定义市场地址的结果；refreshMarket 先等它，避免第一次刷新抢在回填前用了默认地址 */
    private val marketUrlRestored = CompletableDeferred<Unit>()

    private val _editingMarketUrl = MutableStateFlow(false)
    /** 「市场索引地址」对话框是否打开 */
    val editingMarketUrl: StateFlow<Boolean> = _editingMarketUrl.asStateFlow()

    fun setEditingMarketUrl(editing: Boolean) { _editingMarketUrl.value = editing }

    /** 拉市场索引；失败只提示，不影响已安装列表 */
    fun refreshMarket() {
        val seq = marketLoadingSeq.incrementAndGet()
        viewModelScope.launch {
            _marketLoading.value = true
            try {
                marketUrlRestored.await()
                market.refresh()
            } catch (e: Exception) {
                _message.value = PluginUiMessage(e.message ?: "读取市场失败", isError = true)
            } finally {
                if (marketLoadingSeq.get() == seq) _marketLoading.value = false
            }
        }
    }

    /** 市场安装 / 更新：下载进度由 marketInstalling 驱动，完成后刷已安装列表 */
    fun installFromMarket(entry: MarketEntry) {
        viewModelScope.launch {
            try {
                val r = market.install(entry)
                pluginRegistry.refresh()
                _message.value = PluginUiMessage(installMessage(r))
            } catch (e: PluginPackageInstaller.InstallError) {
                _message.value = PluginUiMessage(e.message ?: "安装失败", isError = true)
            } catch (e: Exception) {
                _message.value = PluginUiMessage("安装失败：${e.message}", isError = true)
            }
        }
    }

    /**
     * 安装成功后的提示文案；若装的是一个「与已启用插件同名但 id 不同」的插件（典型：Rhine 市场的 `qq` vs
 * 内置的 `qqmusic`，都叫「QQ 音乐」），自动把旧的同名插件**禁用**（不卸载，用户可在列表里重新启用），
 * 并在提示里说明。否则两个插件会同时加载进 Node，而平台列表按显示名去重只展示版本高的那个，
 * 用户会以为「装了没更新」。
     */
    private suspend fun installMessage(r: PluginPackageInstaller.Installed): String {
        val m = r.manifest
        val name = m.display?.name ?: m.id
        val base = "已安装 $name v${m.version}" + if (r.replaced) "（替换旧版）" else ""
        // 不论是否替换了同 id 的旧版，都要检查「同名不同 id」的插件（典型：已装内置 qqmusic 后重装 Rhine qq）
        val dupes = pluginRegistry.plugins.value.filter { p ->
            p.enabled && p.manifest.id != m.id && (p.manifest.display?.name ?: p.manifest.id) == name
        }
        if (dupes.isEmpty()) return base
        dupes.forEach { p -> pluginRegistry.setEnabled(p.manifest.id, false) }
        val old = dupes.joinToString("、") { p -> "${p.manifest.display?.name ?: p.manifest.id} v${p.manifest.version}（${p.manifest.publisher ?: p.manifest.id}）" }
        return "$base，已自动停用同名的 $old，避免两个插件同时加载"
    }

    /** 市场条目相对本地已安装版本的状态 */
    fun marketState(entry: MarketEntry, installed: List<InstalledPlugin>): MarketEntryState {
        val local = installed.firstOrNull { it.manifest.id == entry.id } ?: return MarketEntryState.NotInstalled
        return if (compareVersions(entry.version, local.manifest.version) > 0) {
            MarketEntryState.Update(entry.version)
        } else {
            MarketEntryState.Installed(local.manifest.version)
        }
    }

    fun setMarketUrl(url: String) {
        val custom = market.setIndexUrl(url)
        viewModelScope.launch { settings.setMarketIndexUrl(custom.ifEmpty { null }) }
        refreshMarket()
    }

    init {
        // 回填用户自定义的市场地址（默认地址 / 镜像回退不持久化，每次启动都重新探测）
        viewModelScope.launch {
            runCatching { settings.marketIndexUrl.first()?.let { market.setIndexUrl(it) } }
            marketUrlRestored.complete(Unit)
        }
        viewModelScope.launch {
            runtime.isReady.collect { ready ->
                _nodeInfo.value = if (ready) {
                    val pong = runtime.request("", NodeProtocol.OP_PING, kotlinx.serialization.json.JsonObject(emptyMap())).getOrNull()
                    val node = ((pong?.data as? kotlinx.serialization.json.JsonObject)?.get("node") as? kotlinx.serialization.json.JsonPrimitive)?.content
                    "Node $node · 运行中"
                } else if (runtime.exitCode.value != null) {
                    "Node 已退出（code=${runtime.exitCode.value}）"
                } else {
                    "Node 启动中…"
                }
            }
        }
        // 注意：不能在这里 collect revision 再调 pluginRegistry.refresh()——refresh 会再递增 revision，
        // 形成自触发循环；PluginRegistry 自己在 install/uninstall/setEnabled 后已经刷新。
        // 插件列表或 Provider 状态变化时重查账号；登录页本身不走这里，由 PluginSection 在可见时调 refreshAccounts()
        viewModelScope.launch {
            combine(plugins, providerStatus) { _, _ -> Unit }.collect { refreshAccounts() }
        }
    }

    /** 对所有声明了 account 能力的 Provider 查一次当前账号（未登录返回 null，不抛） */
    fun refreshAccounts() {
        viewModelScope.launch {
            val result = HashMap<String, ProviderAccount?>()
            plugins.value.forEach { plugin ->
                val id = plugin.manifest.id
                val hasAccount = (plugin.manifest.capabilities?.get("account") as? kotlinx.serialization.json.JsonPrimitive)?.booleanOrNull == true
                if (!hasAccount) return@forEach
                result[id] = runCatching { providerRegistry.get(id)?.currentAccount() }.getOrNull()
            }
            _accounts.value = result
        }
    }

    /** SAF 选中的 .museplugin → 安装 → 提示 */
    fun installFrom(uri: Uri) {
        viewModelScope.launch {
            try {
                val input = app.contentResolver.openInputStream(uri) ?: throw PluginPackageInstaller.InstallError.BadPackage("无法读取文件")
                val r = pluginRegistry.install(input)
                _message.value = PluginUiMessage(installMessage(r))
            } catch (e: PluginPackageInstaller.InstallError) {
                _message.value = PluginUiMessage(e.message ?: "安装失败", isError = true)
            } catch (e: Exception) {
                _message.value = PluginUiMessage("安装失败：${e.message}", isError = true)
            }
        }
    }

    fun setEnabled(id: String, enabled: Boolean) {
        viewModelScope.launch { pluginRegistry.setEnabled(id, enabled) }
    }

    fun uninstall(id: String) {
        viewModelScope.launch {
            pluginRegistry.uninstall(id)
            providerRegistry.unregister(id)
            // 只有用户显式卸载才清凭据；禁用 / 重装 / 升级都必须保留登录（unregister 不再 logout）。
            credentialStore.clearProvider(id)
            _message.value = PluginUiMessage("已卸载 $id")
        }
    }

    fun clearMessage() { _message.value = null }

    /** 对所有已就绪的 Provider 做一次聚合搜索，验证 Node 插件链路 */
    fun testSearch() {
        viewModelScope.launch {
            _searchResult.value = "搜索中…"
            try {
                val r = providerRegistry.searchAll("测试", EntityKind.SONG, 1, 5)
                _searchResult.value = buildString {
                    if (r.itemsByProvider.isEmpty()) append("无结果")
                    r.itemsByProvider.forEach { (id, page) ->
                        appendLine("[$id] ${page.items.size} 首")
                        page.items.take(3).forEach { appendLine("  · $it") }
                    }
                    r.failures.forEach { (id, e) -> appendLine("[$id] 失败：${e.message}") }
                }.trim()
            } catch (e: Exception) {
                _searchResult.value = "搜索失败：${e.message}"
            }
        }
    }

    fun statusLabel(id: String): String = when (providerRegistry.statusOf(id).state) {
        ProviderState.READY -> "就绪"
        ProviderState.ERROR -> "错误：${providerRegistry.statusOf(id).message}"
        ProviderState.PENDING -> "初始化中"
        ProviderState.DISABLED -> "已禁用"
    }

    /** 语义版本比较（只看数字段；非数字段按 0） */
    private fun compareVersions(a: String, b: String): Int {
        val pa = a.split('.').map { it.filter(Char::isDigit).toIntOrNull() ?: 0 }
        val pb = b.split('.').map { it.filter(Char::isDigit).toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(pa.size, pb.size)) {
            val x = pa.getOrNull(i) ?: 0
            val y = pb.getOrNull(i) ?: 0
            if (x != y) return x.compareTo(y)
        }
        return 0
    }
}

sealed class MarketEntryState {
    data object NotInstalled : MarketEntryState()
    data class Installed(val version: String) : MarketEntryState()
    data class Update(val version: String) : MarketEntryState()
}
