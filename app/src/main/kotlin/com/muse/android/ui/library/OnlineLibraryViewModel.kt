package com.muse.android.ui.library

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.muse.android.platform.Platform
import com.muse.android.platform.PlatformSession
import com.muse.android.playback.OnlinePlaybackController
import com.muse.core.model.Playlist
import com.muse.core.model.ProviderAccount
import com.muse.core.model.ProviderError
import com.muse.core.model.key
import com.muse.core.player.PlayerController
import com.muse.core.player.PlayerUiState
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout

/** 在线平台曲库页状态（ADR-019：按当前平台渲染，切平台清空重来） */
data class OnlineLibraryUiState(
    val platformName: String? = null,
    /** 该平台是否声明了 userPlaylists / likedSongs 能力 */
    val supported: Boolean = true,
    val account: ProviderAccount? = null,
    val loading: Boolean = false,
    val failure: String? = null,
    /** 「我喜欢的音乐」总数 + 预览前几首（点击 → 整个 likedSongs 当歌单播） */
    val likedTotal: Int? = null,
    val likedPreview: List<com.muse.core.model.Song> = emptyList(),
    val playlists: List<Playlist> = emptyList(),
)

/**
 * 在线平台曲库（对齐 Rhine `MusicLibrary`）：登录账号 + 喜欢的音乐 + 我的歌单（自建 / 收藏）。
 * 三个在线平台里只有声明了 capabilities.userPlaylists 的才有内容；未登录显示引导。
 */
@HiltViewModel
class OnlineLibraryViewModel @Inject constructor(
    private val platformSession: PlatformSession,
    onlinePlayback: OnlinePlaybackController,
    playerController: PlayerController,
) : ViewModel() {

    private val _ui = MutableStateFlow(OnlineLibraryUiState())
    val ui: StateFlow<OnlineLibraryUiState> = _ui.asStateFlow()

    /** 解析状态由共享的 OnlinePlaybackController 持有（和搜索 / 发现 / 合集页同一份） */
    val playback: OnlinePlaybackController = onlinePlayback
    val playerState: StateFlow<PlayerUiState> = playerController.state

    init {
        viewModelScope.launch {
            platformSession.current.distinctUntilChangedBy { it?.id }.collect { platform ->
                if (platform == null) return@collect
                _ui.value = OnlineLibraryUiState(platformName = platformName(platform))
                load()
            }
        }
    }

    private fun platformName(platform: Platform): String = when (platform) {
        Platform.Local -> Platform.Local.NAME
        is Platform.Online -> platform.name
    }

    /** 账号 + 喜欢的音乐（第 1 页）+ 我的歌单并发加载；任一失败只影响自己那块 */
    fun load() {
        val gen = platformSession.generation.value
        val provider = platformSession.currentProvider() ?: return
        val caps = provider.capabilities
        if (!caps.userPlaylists && !caps.likedSongs) {
            _ui.update { it.copy(supported = false, loading = false, account = null, playlists = emptyList(), likedTotal = null, likedPreview = emptyList()) }
            return
        }
        _ui.update { it.copy(supported = true, loading = true, failure = null) }
        viewModelScope.launch {
            try {
                val account = withTimeout(TIMEOUT_MS) { platformSession.accountCurrent() }
                if (gen != platformSession.generation.value) return@launch
                _ui.update { it.copy(account = account, loading = false) }
                if (account == null) return@launch // 未登录：UI 显示引导

                if (caps.likedSongs) {
                    launchSafely(gen, "喜欢的音乐") {
                        val page = platformSession.likedSongsCurrent(1, LIKED_PREVIEW)
                        _ui.update { it.copy(likedTotal = page.total, likedPreview = page.items) }
                    }
                }
                if (caps.userPlaylists) {
                    launchSafely(gen, "我的歌单") {
                        val lists = platformSession.userPlaylistsCurrent()
                        _ui.update { it.copy(playlists = lists) }
                    }
                }
            } catch (e: ProviderError) {
                if (gen != platformSession.generation.value) return@launch
                _ui.update { it.copy(loading = false, failure = e.message) }
            } catch (e: Exception) {
                if (gen != platformSession.generation.value) return@launch
                _ui.update { it.copy(loading = false, failure = e.message ?: "读取失败") }
            }
        }
    }

    /** 单块加载：失败只记到 failure，不中断其他块 */
    private fun kotlinx.coroutines.CoroutineScope.launchSafely(gen: Long, what: String, block: suspend () -> Unit) {
        launch {
            try {
                block()
            } catch (e: Exception) {
                if (gen != platformSession.generation.value) return@launch
                _ui.update { it.copy(failure = "$what：${e.message ?: "读取失败"}") }
            }
        }
    }

    /**
     * 点「喜欢的音乐」→ 拉第 1 页（LIKED_PLAY 首）立即当队列播；起播后由后台把剩余页补齐并入播放列表
     * （以前只播前 100 首，超过 100 首的「喜欢的音乐」到第 100 首就没有下一首了）。
     */
    fun playLiked() {
        val gen = platformSession.generation.value
        viewModelScope.launch {
            try {
                val page = platformSession.likedSongsCurrent(1, LIKED_PLAY)
                if (gen != platformSession.generation.value || page.items.isEmpty()) return@launch
                var knownPages = 1
                val loader: suspend (List<com.muse.core.model.Song>) -> List<com.muse.core.model.Song> = { loaded ->
                    val known = loaded.toMutableList()
                    var more = page.more
                    while (more && gen == platformSession.generation.value) {
                        val next = platformSession.likedSongsCurrent(knownPages + 1, LIKED_PLAY)
                        knownPages += 1
                        val fresh = next.items.filter { s -> known.none { it.ref.key == s.ref.key } }
                        known += fresh
                        more = next.more && fresh.isNotEmpty()
                    }
                    known
                }
                playback.playProgressive(page.items, startIndex = 0, loadRemaining = loader)
            } catch (e: ProviderError) {
                _ui.update { it.copy(failure = e.message) }
            }
        }
    }

    private companion object {
        const val TIMEOUT_MS = 15_000L
        /** 头部预览显示几首 */
        const val LIKED_PREVIEW = 3
    /** 「喜欢的音乐」每页拉取的首数（首屏 + 后台补页） */
    const val LIKED_PLAY = 100
    }
}
