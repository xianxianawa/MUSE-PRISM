package com.muse.android.ui.collection

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.muse.android.platform.PlatformSession
import com.muse.android.playback.OnlinePlaybackController
import com.muse.core.model.Album
import com.muse.core.model.EntityKind
import com.muse.core.model.EntityRef
import com.muse.core.model.key
import com.muse.core.model.Playlist
import com.muse.core.model.ProviderError
import com.muse.core.model.Song
import com.muse.core.player.PlayerController
import com.muse.core.player.PlayerUiState
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout

/** 头部展示用的合集信息（专辑 / 歌单统一成一个扁平结构，UI 不用判类型） */
data class CollectionHeader(
    val kind: EntityKind,
    val title: String,
    /** 专辑 = 歌手；歌单 = 创建者 */
    val subtitle: String?,
    val coverUrl: String?,
    val trackCount: Int?,
    val releaseDate: String?,
    val description: String?,
)

data class CollectionUiState(
    val ref: EntityRef,
    /** 元数据；加载前用路由里的标题占位（发现页卡片带过来的） */
    val header: CollectionHeader? = null,
    val songs: List<Song> = emptyList(),
    val total: Int? = null,
    val more: Boolean = false,
    val loading: Boolean = false,
    /** 下一页加载中（列表底部小转圈） */
    val loadingMore: Boolean = false,
    val failure: String? = null,
    /** 平台被切走了：这个 ref 所属平台不再是当前平台，页面应关闭（ADR-019） */
    val platformGone: Boolean = false,
)

/**
 * 合集详情页（M9.3）：专辑 / 歌单 / 榜单共用。元数据 + 曲目分页，按 [EntityRef.kind] 分流到
 * `getAlbum / getAlbumSongs` 或 `getPlaylist / getPlaylistSongs`。
 *
 * 只认当前平台（ADR-019）：切平台后 [PlatformSession.generation] 变化 → [CollectionUiState.platformGone]，
 * 页面自行 popBackStack；迟到的响应按 generation 丢弃。
 */
@HiltViewModel
class CollectionDetailViewModel @Inject constructor(
    savedState: SavedStateHandle,
    private val platformSession: PlatformSession,
    onlinePlayback: OnlinePlaybackController,
    playerController: PlayerController,
) : ViewModel() {

    /** 路由参数：providerId / kind / id；title / subtitle 是发现页卡片带过来的占位文案 */
    val ref: EntityRef = EntityRef(
        providerId = savedState.get<String>(ARG_PROVIDER).orEmpty(),
        kind = runCatching { EntityKind.valueOf(savedState.get<String>(ARG_KIND).orEmpty()) }.getOrDefault(EntityKind.PLAYLIST),
        id = savedState.get<String>(ARG_ID).orEmpty(),
    )
    private val placeholderTitle: String = savedState.get<String>(ARG_TITLE).orEmpty()
    private val placeholderSubtitle: String? = savedState.get<String>(ARG_SUBTITLE)

    private val _ui = MutableStateFlow(
        CollectionUiState(
            ref = ref,
            header = CollectionHeader(
                kind = ref.kind,
                title = placeholderTitle.ifEmpty { "…" },
                subtitle = placeholderSubtitle,
                coverUrl = null,
                trackCount = null,
                releaseDate = null,
                description = null,
            ),
        ),
    )
    val ui: StateFlow<CollectionUiState> = _ui.asStateFlow()

    /** 解析状态由共享的 OnlinePlaybackController 持有（和搜索页 / 发现页同一份） */
    val playback: OnlinePlaybackController = onlinePlayback
    /** 当前在播哪首（列表里高亮 / 显示序号还是转圈） */
    val playerState: StateFlow<PlayerUiState> = playerController.state

    private var metaJob: Job? = null
    private var pageJob: Job? = null
    private var seenGeneration: Long = -1

    init {
        viewModelScope.launch {
            platformSession.generation.collect { gen ->
                if (seenGeneration < 0) {
                    // 首次：记住打开时的平台，开始加载
                    seenGeneration = gen
                    load()
                } else if (gen != seenGeneration) {
                    // 切平台了（Rhine switchProvider：所有列表清空）。页面看到 platformGone 自己关掉
                    metaJob?.cancel()
                    pageJob?.cancel()
                    _ui.value = _ui.value.copy(platformGone = true)
                }
            }
        }
    }

    fun load() {
        metaJob?.cancel()
        pageJob?.cancel()
        val gen = platformSession.generation.value
        _ui.value = _ui.value.copy(loading = true, failure = null, songs = emptyList(), more = false, total = null)

        // 元数据和第一页曲目并发
        metaJob = viewModelScope.launch {
            try {
                val meta = withTimeout(TIMEOUT_MS) { platformSession.collectionCurrent(ref) }
                if (gen != platformSession.generation.value) return@launch
                _ui.value = _ui.value.copy(
                    header = when (meta) {
                        is Album -> CollectionHeader(
                            kind = EntityKind.ALBUM,
                            title = meta.title.ifBlank { placeholderTitle },
                            subtitle = meta.artist.ifBlank { placeholderSubtitle },
                            coverUrl = meta.coverUrl,
                            trackCount = meta.trackCount,
                            releaseDate = meta.releaseDate,
                            description = meta.description,
                        )
                        is Playlist -> CollectionHeader(
                            kind = EntityKind.PLAYLIST,
                            title = meta.title.ifBlank { placeholderTitle },
                            subtitle = meta.owner ?: placeholderSubtitle,
                            coverUrl = meta.coverUrl,
                            trackCount = meta.trackCount,
                            releaseDate = meta.extensions["kgPublishDate"],
                            description = meta.description,
                        )
                        else -> null
                    },
                )
            } catch (e: ProviderError) {
                // 元数据失败不致命：曲目还在，头部保留占位文案并把错误挂到 description
                if (gen != platformSession.generation.value) return@launch
                _ui.value = _ui.value.copy(header = _ui.value.header?.copy(description = e.message))
            } catch (e: Exception) {
                if (gen != platformSession.generation.value) return@launch
                _ui.value = _ui.value.copy(header = _ui.value.header?.copy(description = e.message))
            }
        }
        loadPage(1)
    }

    /** 拉第 [page] 页曲目；第 1 页替换，之后追加 */
    fun loadPage(page: Int) {
        pageJob?.cancel()
        val gen = platformSession.generation.value
        if (page > 1) _ui.value = _ui.value.copy(loadingMore = true)
        else _ui.value = _ui.value.copy(loading = true)
        pageJob = viewModelScope.launch {
            try {
                val result = withTimeout(TIMEOUT_MS) { platformSession.collectionSongsCurrent(ref, page, PAGE_SIZE) }
                if (gen != platformSession.generation.value) return@launch
                _ui.value = _ui.value.copy(
                    songs = if (page == 1) result.items else (_ui.value.songs + result.items).distinctBy { it.ref.key },
                    total = result.total,
                    more = result.more,
                    loading = false,
                    loadingMore = false,
                    failure = null,
                )
            } catch (e: ProviderError) {
                if (gen != platformSession.generation.value) return@launch
                _ui.value = _ui.value.copy(loading = false, loadingMore = false, failure = e.message ?: "读取失败")
            } catch (e: Exception) {
                if (gen != platformSession.generation.value) return@launch
                _ui.value = _ui.value.copy(loading = false, loadingMore = false, failure = e.message ?: "读取失败")
            }
        }
    }

    fun loadMore() {
        val s = _ui.value
        if (s.loading || s.loadingMore || !s.more) return
        loadPage((s.songs.size / PAGE_SIZE) + 1)
    }

    fun retry() = load()

    /** 点某一首：先只解析点的那首立即起播，其余已加载曲目由后台逐首补进队列（避免一次发上百个解析请求触发风控） */
    fun play(songs: List<Song>, index: Int) {
        if (songs.isEmpty()) return
        playback.playProgressive(songs, startIndex = index, resolvingKey = songs[index].ref.key)
    }

    private companion object {
        const val TIMEOUT_MS = 15_000L
        const val PAGE_SIZE = 50

        const val ARG_PROVIDER = "providerId"
        const val ARG_KIND = "kind"
        const val ARG_ID = "id"
        const val ARG_TITLE = "title"
        const val ARG_SUBTITLE = "subtitle"
    }
}
