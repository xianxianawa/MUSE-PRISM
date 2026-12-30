package com.muse.core.provider

import com.muse.core.model.EntityKind
import com.muse.core.model.Health
import com.muse.core.model.Page
import com.muse.core.model.ProviderError
import com.muse.core.model.Song
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

/** 单个 Provider 的运行状态 */
enum class ProviderState { PENDING, READY, ERROR, DISABLED }

data class ProviderStatus(
    val id: String,
    val state: ProviderState,
    val message: String? = null,
    val health: Health? = null,
)

/**
 * Provider 注册中心（借鉴 Rhine Registry）。
 *
 * 职责：
 * 1. 通过 Hilt Multibinding 收集所有 [MusicProvider]
 * 2. 并行初始化，每个 Provider 在独立 supervisor 子作用域中运行：
 *    一个 Provider 抛异常或挂起不影响其他 Provider
 * 3. 聚合搜索：并发查询所有支持的 Provider，单个失败只记入 notice
 * 4. 所有对外调用统一把原始异常转为 [ProviderError]
 */
@Singleton
class ProviderRegistry @Inject constructor(
    private val providers: Set<@JvmSuppressWildcards MusicProvider>,
) {
    private val registryScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val byId = ConcurrentHashMap<String, MusicProvider>()
    private val _status = MutableStateFlow<Map<String, ProviderStatus>>(emptyMap())
    val status: StateFlow<Map<String, ProviderStatus>> = _status.asStateFlow()

    /** 搜索并发上限，避免一次搜索打满所有音源 */
    private val searchSemaphore = Semaphore(permits = 4)

    val all: Collection<MusicProvider> get() = byId.values
    val ready: List<MusicProvider> get() = byId.values.filter { statusOf(it.id).state == ProviderState.READY }

    fun get(id: String): MusicProvider? = byId[id]
    fun require(id: String): MusicProvider = byId[id] ?: throw ProviderError.InvalidArgument("未知 Provider: $id")
    fun statusOf(id: String): ProviderStatus = _status.value[id] ?: ProviderStatus(id, ProviderState.PENDING)

    /**
     * 初始化所有 Provider。必须在 Application 启动后调用一次。
     * 每个_provider 在独立子作用域中初始化，带超时；一个失败不影响其他。
     */
    suspend fun initialize() {
        val map = providers.associateBy { it.id }
        check(map.size == providers.size) { "Provider id 重复: ${providers.groupBy { it.id }.filterValues { it.size > 1 }.keys}" }
        byId.putAll(map)

        val results = coroutineScope {
            map.values.map { provider ->
                async {
                    // 每个Provider独立：异常被捕获，不会取消兄弟
                    val status = try {
                        withTimeout(INIT_TIMEOUT_MS) { provider.initialize() }
                        ProviderStatus(provider.id, ProviderState.READY)
                    } catch (e: ProviderError) {
                        ProviderStatus(provider.id, ProviderState.ERROR, e.message)
                    } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
                        ProviderStatus(provider.id, ProviderState.ERROR, "初始化超时")
                    } catch (e: Exception) {
                        ProviderStatus(provider.id, ProviderState.ERROR, e.message ?: e.javaClass.simpleName)
                    }
                    provider.id to status
                }
            }.awaitAll()
        }
        _status.value = results.toMap()
    }

    /**
     * 运行时注册一个 Provider（插件安装后）。与 initialize 同样的超时和状态记录。
     * 已存在同 id 的 Provider 时先注销旧的。
     */
    suspend fun register(provider: MusicProvider): ProviderStatus {
        unregister(provider.id)
        byId[provider.id] = provider
        val status = try {
            withTimeout(INIT_TIMEOUT_MS) { provider.initialize() }
            ProviderStatus(provider.id, ProviderState.READY)
        } catch (e: ProviderError) {
            ProviderStatus(provider.id, ProviderState.ERROR, e.message)
        } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
            ProviderStatus(provider.id, ProviderState.ERROR, "初始化超时")
        } catch (e: Exception) {
            ProviderStatus(provider.id, ProviderState.ERROR, e.message ?: e.javaClass.simpleName)
        }
        _status.value = _status.value + (provider.id to status)
        return status
    }

    /** 注销一个 Provider（插件卸载/禁用后）。不存在时静默。 */
    suspend fun unregister(id: String) {
        val removed = byId.remove(id) ?: return
        _status.value = _status.value - id
        try { removed.logout() } catch (_: Exception) { }
    }

    /** 聚合搜索：返回各 Provider 结果；单个 Provider 失败只记入 notice */
    suspend fun searchAll(
        keyword: String,
        kind: EntityKind,
        page: Int,
        pageSize: Int,
        providerIds: Collection<String>? = null,
    ): AggregateResult = withContext(Dispatchers.Default) {
        val targets = (providerIds?.let { ids -> ids.mapNotNull { byId[it] } } ?: ready)
            .filter { p -> supportsSearch(p, kind) }

        val outcomes = coroutineScope {
            targets.map { provider ->
                async {
                    searchSemaphore.withPermit {
                        try {
                            // 单个 Provider 挂起不能拖垮整个聚合搜索
                            val pageResult = withTimeout(SEARCH_TIMEOUT_MS) {
                                provider.search(keyword, kind, page, pageSize)
                            }
                            SearchOutcome.Success(provider.id, pageResult)
                        } catch (e: ProviderError) {
                            SearchOutcome.Failure(provider.id, e)
                        } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
                            SearchOutcome.Failure(provider.id, ProviderError.Timeout())
                        } catch (e: Exception) {
                            SearchOutcome.Failure(provider.id, ProviderError.Network(cause = e))
                        }
                    }
                }
            }.awaitAll()
        }

        AggregateResult(
            itemsByProvider = outcomes.filterIsInstance<SearchOutcome.Success>().associate { it.providerId to it.page },
            failures = outcomes.filterIsInstance<SearchOutcome.Failure>().associate { it.providerId to it.error },
        )
    }

    private fun supportsSearch(p: MusicProvider, kind: EntityKind): Boolean {
        val caps = p.capabilities
        return caps.search || (kind == EntityKind.SONG && caps.playback)
    }

    /** 健康检查：并发 ping 所有 Provider */
    suspend fun healthCheck(): Map<String, Health> = withContext(Dispatchers.Default) {
        coroutineScope {
            byId.values.map { p ->
                async {
                    p.id to try {
                        withTimeout(HEALTH_TIMEOUT_MS) { p.health() }
                    } catch (e: Exception) {
                        Health(ok = false, message = e.message)
                    }
                }
            }.awaitAll().toMap()
        }
    }

    /** 包装调用：统一错误转换 + 超时 */
    suspend fun <T> call(providerId: String, block: suspend MusicProvider.() -> T): T {
        val p = require(providerId)
        return try {
            withTimeout(CALL_TIMEOUT_MS) { p.block() }
        } catch (e: ProviderError) {
            throw e
        } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
            throw ProviderError.Timeout()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            throw ProviderError.Network(cause = e)
        }
    }

    fun shutdown() {
        registryScope.launch {
            byId.values.forEach { p ->
                try { p.logout() } catch (_: Exception) { }
            }
        }
    }

    companion object {
    // 装多个 Rhine 插件后 Node worker 启动/重扫较慢（netease 单包 18MB），初始化要留足等待时间
    private const val INIT_TIMEOUT_MS = 40_000L
        private const val HEALTH_TIMEOUT_MS = 8_000L
        private const val SEARCH_TIMEOUT_MS = 12_000L
        private const val CALL_TIMEOUT_MS = 30_000L
    }
}

private sealed class SearchOutcome {
    data class Success(val providerId: String, val page: Page<out Any>) : SearchOutcome()
    data class Failure(val providerId: String, val error: ProviderError) : SearchOutcome()
}

/** 聚合搜索结果 */
data class AggregateResult(
    val itemsByProvider: Map<String, Page<out Any>>,
    val failures: Map<String, ProviderError>,
) {
    val hasAnyResult: Boolean get() = itemsByProvider.any { it.value.items.isNotEmpty() }
    val totalItems: Int get() = itemsByProvider.values.fold(0) { acc, p -> acc + p.items.size }
    val notices: List<String> get() = failures.map { (id, e) -> "$id: ${e.message}" }
}

/** 便捷：聚合搜索歌曲并打平 */
suspend fun ProviderRegistry.searchSongsAll(
    keyword: String,
    page: Int,
    pageSize: Int,
): Map<String, Page<Song>> =
    searchAll(keyword, EntityKind.SONG, page, pageSize).itemsByProvider
        .mapValues { (_, p) -> p.map { it as Song } }
