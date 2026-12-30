package com.muse.android.ui.search

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.muse.android.platform.Platform
import com.muse.android.platform.PlatformSession
import com.muse.android.playback.OnlinePlaybackController
import com.muse.core.model.EntityKind
import com.muse.core.model.ProviderError
import com.muse.core.model.key as refKey
import com.muse.core.model.Song
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout

data class SearchUiState(
    val query: String = "",
    /** 已提交搜索的关键词；与 [query] 不同 = 用户改了词还没按搜索 */
    val submittedQuery: String = "",
    val loading: Boolean = false,
    /** 当前平台的搜索结果（ADR-019：只搜当前平台，不再聚合） */
    val results: List<Song> = emptyList(),
    val more: Boolean = false,
    /** 正在加载下一页 */
    val loadingMore: Boolean = false,
    val failure: String? = null,
)

@HiltViewModel
class SearchViewModel @Inject constructor(
    private val platformSession: PlatformSession,
    private val onlinePlayback: OnlinePlaybackController,
) : ViewModel() {

    private val _ui = MutableStateFlow(SearchUiState())
    val ui: StateFlow<SearchUiState> = _ui.asStateFlow()

    /** 解析状态由共享的 OnlinePlaybackController 持有 */
    val playback = onlinePlayback.state

    /** 当前平台；null = Registry 还没就绪 */
    val platform: StateFlow<Platform?> = platformSession.current

    private var searchJob: Job? = null
    private var loadMoreJob: Job? = null
    /** 已加载到第几页 */
    private var page = 1

    init {
        // 平台切换：清掉上一个平台的结果和关键词（Rhine: keyword.clear()）
        viewModelScope.launch {
            platformSession.current.collect { p ->
                if (p != null) {
                    _ui.value = SearchUiState()
                }
            }
        }
    }

    fun onQueryChange(q: String) {
        // 只更新关键词，不自动搜索：用户按回车 / 点「搜索」/ 点历史词才触发（searchNow）。
        // 词变了 → 旧结果不再对应，收起；submittedQuery 留着供 UI 判断「待搜索」。
        searchJob?.cancel()
        _ui.value = _ui.value.copy(
            query = q,
            loading = false,
            loadingMore = false,
            failure = null,
            results = emptyList(),
            more = false,
        )
    }

    fun searchNow() {
        val q = _ui.value.query
        if (q.isNotBlank()) {
            searchJob?.cancel()
            searchJob = viewModelScope.launch { search(q) }
        }
    }

    fun clearPlayError() = onlinePlayback.clearError()
    fun clearPlayNotice() = onlinePlayback.clearNotice()

    /** 滚到底部加载下一页；没有更多 / 正在加载 / 正在发起新搜索时忽略 */
    fun loadMore() {
        val s = _ui.value
        if (!s.more || s.loadingMore || s.loading || s.query.isBlank()) return
        loadMoreJob?.cancel()
        loadMoreJob = viewModelScope.launch {
            val q = s.query
            val generation = platformSession.generation.value
            _ui.value = _ui.value.copy(loadingMore = true)
            try {
                val next = withTimeout(SEARCH_TIMEOUT_MS) {
                    platformSession.searchCurrent(q, EntityKind.SONG, page + 1, PAGE_SIZE)
                }
                if (platformSession.generation.value != generation || _ui.value.query != q) return@launch
                page += 1
                // 按 key 去重：个别平台分页边界会重复返回同一首
                val seen = _ui.value.results.map { it.ref.refKey }.toHashSet()
                val fresh = next.items.filterIsInstance<Song>().filter { seen.add(it.ref.refKey) }
                _ui.value = _ui.value.copy(
                    loadingMore = false,
                    results = _ui.value.results + fresh,
                    more = next.more && fresh.isNotEmpty(),
                )
            } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
                if (platformSession.generation.value == generation) _ui.value = _ui.value.copy(loadingMore = false)
            } catch (e: Exception) {
                if (platformSession.generation.value == generation) _ui.value = _ui.value.copy(loadingMore = false)
            }
        }
    }

    private suspend fun search(q: String) {
        val platform = platformSession.current.value ?: return
        if (platform is Platform.Local) {
            _ui.value = SearchUiState(query = q, failure = "本地音乐请在「曲库」里浏览")
            return
        }
        // 记下发起时的平台代数；切换平台后回来的结果直接丢弃
        val generation = platformSession.generation.value
        _ui.value = _ui.value.copy(loading = true, failure = null, submittedQuery = q)
        try {
            val first = withTimeout(SEARCH_TIMEOUT_MS) {
                platformSession.searchCurrent(q, EntityKind.SONG, 1, PAGE_SIZE)
            }
            if (platformSession.generation.value != generation) return
            page = 1
            _ui.value = _ui.value.copy(
                loading = false,
                results = first.items.filterIsInstance<Song>(),
                more = first.more,
                loadingMore = false,
            )
        } catch (e: ProviderError) {
            if (platformSession.generation.value != generation) return
            _ui.value = _ui.value.copy(loading = false, failure = e.message)
        } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
            if (platformSession.generation.value != generation) return
            _ui.value = _ui.value.copy(loading = false, failure = "搜索超时")
        } catch (e: Exception) {
            if (platformSession.generation.value != generation) return
            _ui.value = _ui.value.copy(loading = false, failure = e.message ?: "搜索失败")
        }
    }

    /** 点击歌曲：解析播放 URL → 加入队列 → 播放 */
    fun play(song: Song) = onlinePlayback.play(song)

    private companion object {
        const val SEARCH_TIMEOUT_MS = 12_000L
        const val PAGE_SIZE = 50
    }
}
