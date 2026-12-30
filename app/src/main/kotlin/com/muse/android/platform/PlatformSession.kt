package com.muse.android.platform

import com.muse.android.prefs.SettingsRepository
import com.muse.android.playback.OnlinePlaybackController
import com.muse.core.model.EntityKind
import com.muse.core.model.EntityRef
import com.muse.core.model.NamedId
import com.muse.core.model.Page
import com.muse.core.model.Playlist
import com.muse.core.model.ProviderAccount
import com.muse.core.model.Song
import com.muse.core.player.PlayerController
import com.muse.core.provider.MusicProvider
import com.muse.core.provider.ProviderRegistry
import com.muse.core.provider.ProviderState
import com.muse.core.provider.ProviderStatus
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/** 当前所在的平台。本地音乐不是 Provider，但和其他平台一样是一个可切换的目标。 */
sealed interface Platform {
    val id: String

    data object Local : Platform {
        override val id = PlatformSession.LOCAL_ID
        const val NAME = "本地音乐"
    }

    data class Online(val provider: MusicProvider) : Platform {
        override val id get() = provider.id
        val name get() = provider.descriptor.displayName
    }
}

/** 平台切换器里的一项 */
data class PlatformEntry(
    val id: String,
    val name: String,
    val isLocal: Boolean,
    val order: Int,
    /** 一句话能力描述（「音乐来源」页卡片用）；本地音乐没有 */
    val detail: String? = null,
    /** 插件 publisher（「音乐来源」页卡片右上角的小字，如 MONSTER SIREN） */
    val publisher: String? = null,
    /** Provider 是否已就绪；false = 已启用但未登录 / 初始化中 / 出错，切换器里不可选 */
    val ready: Boolean = true,
    /** 已启用插件的 manifest id 对应的 provider 状态文案（初始化中 / 错误） */
    val statusLabel: String? = null,
)

/**
 * 平台会话（ADR-019，对齐 Rhine `MusicLibrary.switchProvider`）。
 *
 * 一次只有一个当前平台。切换顺序和 Rhine 一致：
 * 1. `playerController.stopAndClearQueue()` —— 先停播放、清队列
 * 2. [generation] +1 —— 各 ViewModel 据此丢弃切换前发出的在途请求
 * 3. 持久化到 DataStore，下次启动直接恢复
 * 4. 在线平台：调一次 `currentAccount()` 刷新登录态（凭据按 providerId 隔离，互不影响）
 *
 * UI 层不比较 provider 字符串，只读 [current] 和 [platforms]。
 */
@Singleton
class PlatformSession @Inject constructor(
    private val providerRegistry: ProviderRegistry,
    private val pluginRegistry: com.muse.core.plugin.PluginRegistry,
    private val playerController: PlayerController,
    private val settings: SettingsRepository,
    private val onlinePlayback: OnlinePlaybackController,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val switchMutex = Mutex()

    private val _generation = MutableStateFlow(0L)
    /** 每次切换 +1。ViewModel 发请求时记下当时的值，回来时不等就丢弃 */
    val generation: StateFlow<Long> = _generation.asStateFlow()

    private val _current = MutableStateFlow<Platform?>(null)
    /** 当前平台；null = 启动中还没决定（Registry 未就绪） */
    val current: StateFlow<Platform?> = _current.asStateFlow()

    /**
     * 平台列表（对齐 Rhine「音乐平台」网格）：所有已启用的插件——不管 Provider 是否就绪——
     * 按 display.order + 本地音乐。就绪的能切；未就绪的（未登录 / 初始化中 / 出错）只展示，[PlatformEntry.ready] = false。
     */
    val platforms: StateFlow<List<PlatformEntry>> = combine(providerRegistry.status, pluginRegistry.plugins) { status, plugins ->
        toEntries(status, plugins.filter { it.enabled })
    }
        .stateIn(scope, SharingStarted.Eagerly, emptyList())

    init {
        scope.launch {
            val saved = settings.currentPlatform.first()
            var statusNow = providerRegistry.status.first { it.isNotEmpty() }
            // 启动竞态：保存的在线平台可能还在初始化（PENDING / 尚未注册）。以前这里立刻 resolve，
            // 还没 READY 就回退成「本地音乐」并把保存值覆盖掉。现在等它进入 READY / ERROR（最多 25 s）再决定。
            if (saved != null && saved != LOCAL_ID) {
                val state = statusNow[saved]?.state
                if (state == null || state == ProviderState.PENDING) {
                    val settled = withTimeoutOrNull(25_000) {
                        providerRegistry.status.first { st ->
                            val s = st[saved]?.state
                            s == ProviderState.READY || s == ProviderState.ERROR
                        }
                    }
                    if (settled != null) statusNow = settled
                }
            }
            val resolved = resolve(saved, statusNow)
            _current.value = resolved
            if (resolved != null && resolved.id != saved) {
                settings.setCurrentPlatform(resolved.id)
            }
        }
    }

    private fun toEntries(status: Map<String, ProviderStatus>, enabledPlugins: List<com.muse.core.plugin.InstalledPlugin>): List<PlatformEntry> {
        val readyIds = status.filter { (_, s) -> s.state == ProviderState.READY }.keys
        val mapped = enabledPlugins
            .map { plugin ->
                val m = plugin.manifest
                val provider = providerRegistry.get(m.id)
                val st = status[m.id]
                Pair(PlatformEntry(
                    id = m.id,
                    // Provider 已注册时用它的 descriptor（经过 loginMethods 等解析），否则退回 manifest
                    name = provider?.descriptor?.displayName ?: m.display?.name ?: m.id,
                    isLocal = false,
                    order = provider?.descriptor?.order ?: (m.display?.order ?: 100),
                    detail = provider?.descriptor?.detail ?: m.display?.detail,
                    publisher = provider?.descriptor?.publisher ?: m.publisher,
                    ready = m.id in readyIds,
                    statusLabel = when (st?.state) {
                        ProviderState.PENDING -> "初始化中"
                        ProviderState.ERROR -> st.message?.let { "错误：$it" } ?: "错误"
                        null -> if (m.id in readyIds) null else "初始化中"
                        else -> null
                    },
                ), m.version)
            }
        // 按显示名去重：Rhine 市场的 `qq`（2.x）与旧内置 `qqmusic`（1.x）同名「QQ 音乐」，
        // 同时启用时只展示版本更高的那个。正常情况下不会走到这里——安装同名插件时
        // PluginViewModel.installMessage() 会自动停用旧的（ADR-028）；此处只是兜底。
        val online = mapped
            .groupBy { it.first.name }
            .values
            .map { group -> group.maxByOrNull { versionRank(it.second) }!!.first }
            .sortedBy { it.order }
        return online + PlatformEntry(LOCAL_ID, Platform.Local.NAME, isLocal = true, order = 1_000, detail = "扫描本机音频文件")
    }

    private fun versionRank(v: String): Long {
        val p = v.split('.').map { it.filter(Char::isDigit).toIntOrNull() ?: 0 }
        return (p.getOrNull(0) ?: 0) * 1_000_000L + (p.getOrNull(1) ?: 0) * 1_000L + (p.getOrNull(2) ?: 0)
    }

    private fun resolve(saved: String?, status: Map<String, ProviderStatus>): Platform? {
        if (saved == LOCAL_ID) return Platform.Local
        // 只从「音乐来源」页可见的平台里选（去重后），避免默认落到被隐藏的同名旧插件上
        val visible = toEntries(status, pluginRegistry.enabled).filter { !it.isLocal }
        val visibleIds = visible.map { it.id }.toSet()
        if (saved != null && saved in visibleIds) {
            val p = providerRegistry.get(saved)
            if (p != null && status[saved]?.state == ProviderState.READY) return Platform.Online(p)
        }
        // 默认：第一个就绪且支持搜索的可见在线平台（显示顺序最小）
        visible.filter { it.ready }
            .mapNotNull { e -> providerRegistry.get(e.id)?.takeIf { it.capabilities.search } }
            .minByOrNull { it.descriptor.order }
            ?.let { return Platform.Online(it) }
        return if (status.isNotEmpty()) Platform.Local else null
    }

    /**
     * 切换平台。重复切到当前平台直接返回 true。
     * 在线平台必须是 READY 状态；本地永远可以切。
     */
    suspend fun switchTo(id: String): Boolean = switchMutex.withLock {
        val target: Platform = when {
            id == LOCAL_ID -> Platform.Local
            else -> {
                val p = providerRegistry.get(id) ?: return false
                if (providerRegistry.statusOf(id).state != ProviderState.READY) return false
                Platform.Online(p)
            }
        }
        if (_current.value?.id == target.id) return true

        // 1. 先停播放、清队列（Rhine: player.stop()）
        playerController.stopAndClearQueue()
        // 取消还在后台逐首补队列的懒解析任务，避免往清空后的队列里塞旧平台的歌
        onlinePlayback.cancelPending()
        // 2. 隔离旧请求
        _generation.update { it + 1 }
        // 3. 切换 + 持久化
        _current.value = target
        settings.setCurrentPlatform(target.id)
        // 4. 在线平台：刷一次账号态（失败静默，不影响切换）
        if (target is Platform.Online && target.provider.capabilities.account) {
            runCatching { target.provider.currentAccount() }
        }
        true
    }

    /** 当前平台对应的 Provider；本地或未就绪时 null */
    fun currentProvider(): MusicProvider? = (_current.value as? Platform.Online)?.provider

    /** 在当前平台上搜索；本地平台返回空页 */
    suspend fun searchCurrent(keyword: String, kind: EntityKind, page: Int, pageSize: Int): Page<out Any> {
        val p = currentProvider() ?: return Page.empty()
        return p.search(keyword, kind, page, pageSize)
    }

    /** 当前平台是否支持发现页（capabilities.discover 且在线） */
    val supportsDiscover: Boolean get() = currentProvider()?.capabilities?.discover == true

    /** 当前平台的发现分区列表；不支持时返回空 */
    suspend fun discoverCurrent(): List<NamedId> {
        val p = currentProvider() ?: return emptyList()
        if (!p.capabilities.discover) return emptyList()
        return p.discover()
    }

    /** 当前平台某分区的分页内容（元素按 ref.kind 多态：Song / Album / Playlist） */
    suspend fun discoverPageCurrent(sectionId: String, page: Int, pageSize: Int): Page<Any> {
        val p = currentProvider() ?: return Page.empty()
        return p.discoverPage(sectionId, page, pageSize)
    }

    // ---- 合集详情（M9.3）：按 ref.kind 分流，本地平台返回 null / 空页 ----

    /** 当前平台读专辑 / 歌单元数据；本地或不支持时 null */
    suspend fun collectionCurrent(ref: EntityRef): Any? {
        val p = currentProvider() ?: return null
        return when (ref.kind) {
            EntityKind.ALBUM -> p.getAlbum(ref)
            EntityKind.PLAYLIST -> p.getPlaylist(ref)
            else -> null
        }
    }

    /** 当前平台读专辑 / 歌单曲目；本地或 kind 不对时空页 */
    suspend fun collectionSongsCurrent(ref: EntityRef, page: Int, pageSize: Int): Page<Song> {
        val p = currentProvider() ?: return Page.empty()
        return when (ref.kind) {
            EntityKind.ALBUM -> p.getAlbumSongs(ref, page, pageSize)
            EntityKind.PLAYLIST -> p.getPlaylistSongs(ref, page, pageSize)
            else -> Page.empty()
        }
    }

    // ---- 用户曲库（M9.1）----

    /** 当前平台登录账号；本地 / 未登录 null */
    suspend fun accountCurrent(): ProviderAccount? = runCatching { currentProvider()?.currentAccount() }.getOrNull()

    /** 当前平台的「我的歌单」；本地或不支持时空表 */
    suspend fun userPlaylistsCurrent(): List<Playlist> {
        val p = currentProvider() ?: return emptyList()
        if (!p.capabilities.userPlaylists) return emptyList()
        return p.userPlaylists().items
    }

    /** 当前平台「喜欢的音乐」第 1 页（取总数 + 预览）；本地或不支持时空页 */
    suspend fun likedSongsCurrent(page: Int, pageSize: Int): Page<Song> {
        val p = currentProvider() ?: return Page.empty()
        if (!p.capabilities.likedSongs) return Page.empty()
        return p.likedSongs(page, pageSize)
    }

    companion object {
        /** 本地音乐的平台 id（不是 Provider，不进 Registry） */
        const val LOCAL_ID = "local"
    }
}
