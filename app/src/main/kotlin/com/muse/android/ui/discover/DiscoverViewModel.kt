package com.muse.android.ui.discover
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.muse.android.platform.Platform
import com.muse.android.platform.PlatformSession
import com.muse.android.playback.OnlinePlaybackController
import com.muse.core.model.Album
import com.muse.core.model.NamedId
import com.muse.core.model.Page
import com.muse.core.model.Playlist
import com.muse.core.model.ProviderError
import com.muse.core.model.Song
import com.muse.core.model.key
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout

/** 发现页的一个分区（网易云"推荐歌单"、塞壬"最新专辑"…）。元素按 ref.kind 多态：Song / Album / Playlist */
data class DiscoverSection(
    val id: String,
    val name: String,
    val items: List<Any> = emptyList(),
    val loading: Boolean = false,
    val failed: Boolean = false,
    /** 状态文案："正在读取…" / "登录后查看每日推荐" / 错误消息 / "暂无内容" */
    val status: String? = null,
    val more: Boolean = false,
    /** 正在加载下一页（「加载更多」） */
    val loadingMore: Boolean = false,
    /** 加载下一页失败的原因；保留已加载内容，可点「重试」 */
    val loadMoreError: String? = null,
    /** 已加载到第几页（用于下一页页码，避免插件过滤导致条目数不是整页时算错页） */
    val pagesLoaded: Int = 0,
)

data class DiscoverUiState(
    /** 当前平台名；null = 还没决定 */
    val platformName: String? = null,
    /** 当前平台是否支持发现（capabilities.discover） */
    val supported: Boolean = true,
    /** 分区列表，按插件 discover() 返回的顺序 */
    val sections: List<DiscoverSection> = emptyList(),
    /** 正在拉分区列表 */
    val loadingSections: Boolean = false,
    val failure: String? = null,
)

/**
 * 发现页（对齐 Rhine `MusicDiscover.loadSections`）：
 * 竖屏单页一次加载当前平台所有发现栏目，每个栏目独立状态，迟到响应按 generation 丢弃。
 * 切换平台时 [PlatformSession.generation] 变化 → 清空重来。
 */
@HiltViewModel
class DiscoverViewModel @Inject constructor(
    private val platformSession: PlatformSession,
    onlinePlayback: OnlinePlaybackController,
) : ViewModel() {

    private val _ui = MutableStateFlow(DiscoverUiState())
    val ui: StateFlow<DiscoverUiState> = _ui.asStateFlow()

    /** 解析状态由共享的 OnlinePlaybackController 持有（和搜索页同一份） */
    val playback: OnlinePlaybackController = onlinePlayback

    private val sectionJobs = mutableMapOf<String, Job>()
    private var sectionsJob: Job? = null

    init {
        viewModelScope.launch {
            platformSession.current.distinctUntilChangedBy { it?.id }.collect { platform ->
                if (platform == null) return@collect
                _ui.value = DiscoverUiState(platformName = platformName(platform))
                loadSections()
            }
        }
    }

    private fun platformName(platform: Platform): String = when (platform) {
        Platform.Local -> Platform.Local.NAME
        is Platform.Online -> platform.name
    }

    /** 拉分区列表，然后并发加载每个分区的首页（Rhine: loadSections + ensureSection） */
    private fun loadSections() {
        val gen = platformSession.generation.value
        sectionsJob?.cancel()
        sectionJobs.values.forEach { it.cancel() }
        sectionJobs.clear()

        val provider = platformSession.currentProvider()
        if (provider == null || !provider.capabilities.discover) {
            _ui.update { it.copy(supported = false, loadingSections = false, sections = emptyList()) }
            return
        }
        _ui.update { it.copy(supported = true, loadingSections = true, failure = null) }
        sectionsJob = viewModelScope.launch {
            try {
                val tabs: List<NamedId> = withTimeout(SECTION_TIMEOUT_MS) { platformSession.discoverCurrent() }
                if (gen != platformSession.generation.value) return@launch
                _ui.update {
                    it.copy(
                        loadingSections = false,
                        sections = tabs.map { t -> DiscoverSection(id = t.id, name = t.name) },
                    )
                }
                tabs.forEach { loadSection(it.id) }
            } catch (e: ProviderError) {
                if (gen != platformSession.generation.value) return@launch
                _ui.update { it.copy(loadingSections = false, failure = e.message) }
            } catch (e: Exception) {
                if (gen != platformSession.generation.value) return@launch
                _ui.update { it.copy(loadingSections = false, failure = e.message ?: "读取失败") }
            }
        }
    }

    /** 加载某个分区的第一页（或刷新） */
    fun loadSection(sectionId: String) {
        sectionJobs.remove(sectionId)?.cancel()
        val gen = platformSession.generation.value
        updateSection(sectionId) {
            it.copy(loading = true, failed = false, status = "正在读取…", loadingMore = false, loadMoreError = null, pagesLoaded = 0)
        }
        sectionJobs[sectionId] = viewModelScope.launch {
            try {
                val page: Page<Any> = withTimeout(SECTION_TIMEOUT_MS) {
                    platformSession.discoverPageCurrent(sectionId, page = 1, pageSize = SECTION_PAGE_SIZE)
                }
                if (gen != platformSession.generation.value) return@launch
                updateSection(sectionId) {
                    it.copy(
                        items = page.items,
                        loading = false,
                        failed = false,
                        more = page.more,
                        loadingMore = false,
                        loadMoreError = null,
                        pagesLoaded = 1,
                        status = if (page.items.isEmpty()) "暂无内容" else null,
                    )
                }
            } catch (e: ProviderError) {
                if (gen != platformSession.generation.value) return@launch
                updateSection(sectionId) {
                    it.copy(loading = false, failed = true, status = humanMessage(e))
                }
            } catch (e: Exception) {
                if (gen != platformSession.generation.value) return@launch
                updateSection(sectionId) { it.copy(loading = false, failed = true, status = e.message ?: "读取失败") }
            }
        }
    }

    /** 下拉/点"更多"重新拉当前平台全部分区 */
    fun refresh() = loadSections()

    /** 加载某个分区的下一页（发现页每个栏目 20 首，底部「加载更多」） */
    fun loadMore(sectionId: String) {
        val section = _ui.value.sections.firstOrNull { it.id == sectionId } ?: return
        if (section.loading || section.loadingMore || !section.more) return
        val gen = platformSession.generation.value
        val nextPage = section.pagesLoaded.coerceAtLeast(1) + 1
        updateSection(sectionId) { it.copy(loadingMore = true, loadMoreError = null) }
        sectionJobs[sectionId] = viewModelScope.launch {
            try {
                val page: Page<Any> = withTimeout(SECTION_TIMEOUT_MS) {
                    platformSession.discoverPageCurrent(sectionId, page = nextPage, pageSize = SECTION_PAGE_SIZE)
                }
                if (gen != platformSession.generation.value) return@launch
                updateSection(sectionId) {
                    val merged = (it.items + page.items).distinctBy { item -> itemKey(item) }
                    it.copy(
                        items = merged,
                        loadingMore = false,
                        loadMoreError = null,
                        failed = false,
                        more = page.more,
                        pagesLoaded = nextPage,
                    )
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                if (gen != platformSession.generation.value) return@launch
                updateSection(sectionId) {
                    it.copy(
                        loadingMore = false,
                        loadMoreError = (e as? ProviderError)?.message ?: e.message ?: "加载更多失败",
                    )
                }
            }
        }
    }

    private fun itemKey(item: Any): String = when (item) {
        is Song -> item.ref.key
        is Album -> item.ref.key
        is Playlist -> item.ref.key
        else -> item.hashCode().toString()
    }

    private fun updateSection(id: String, transform: (DiscoverSection) -> DiscoverSection) {
        _ui.update { state ->
            state.copy(sections = state.sections.map { if (it.id == id) transform(it) else it })
        }
    }

    /** 插件的错误消息已经是一句话（"这首歌需要登录 QQ 音乐后播放"），直接用 */
    private fun humanMessage(e: ProviderError): String = e.message ?: "读取失败"

    private companion object {
        const val SECTION_TIMEOUT_MS = 15_000L
        const val SECTION_PAGE_SIZE = 20
    }
}
