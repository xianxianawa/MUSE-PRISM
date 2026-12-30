package com.muse.android.ui.collect

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.muse.core.model.EntityKind
import com.muse.core.model.EntityRef
import com.muse.core.model.Playlist
import com.muse.core.model.ProviderError
import com.muse.core.model.Song
import com.muse.core.player.PlayerController
import com.muse.core.provider.ProviderRegistry
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** 「收藏到收藏夹」弹层状态 */
data class CollectUiState(
      val loading: Boolean = true,
      val songTitle: String? = null,
      val platformName: String? = null,
      val platformId: String? = null,
      val playlists: List<Playlist> = emptyList(),
    val busy: Boolean = false,
    val creating: Boolean = false,
    val error: String? = null,
    val createError: String? = null,
    val message: String? = null,
    val done: Boolean = false,
)

/**
 * 收藏到平台收藏夹（B 站收藏夹 / 网易云、QQ、酷狗、波点自建歌单）：
 * 读取当前音源的用户歌单列表 → 把当前曲目加入所选收藏夹，或新建收藏夹并收藏。
 * 写操作走 Provider.addToPlaylist / Provider.createPlaylist（Rhine mutate `/playlist/tracks`、`/playlist/create`）。
 */
@HiltViewModel
class CollectViewModel @Inject constructor(
    private val providerRegistry: ProviderRegistry,
    private val playerController: PlayerController,
) : ViewModel() {

    private val _ui = MutableStateFlow(CollectUiState())
    val ui: StateFlow<CollectUiState> = _ui.asStateFlow()

    private var target: Song? = null
    private var providerId: String? = null

    /** 每次打开弹层时调用：取当前播放歌曲 + 当前音源的支持情况 + 用户收藏夹列表 */
    fun open() {
        val st = playerController.state.value
        val key = st.currentKey
        if (key == null) {
            _ui.value = CollectUiState(loading = false, error = "还没有播放歌曲")
            return
        }
        val pid = st.providerId ?: key.substringBefore(':')
        providerId = pid
        target = Song(
            ref = EntityRef(pid, EntityKind.SONG, key.substringAfterLast(':')),
            title = st.title ?: "未知曲目",
            artist = st.artist ?: "",
            album = st.album,
            coverUrl = st.coverUrl,
            durationMs = st.durationMs,
        )
        val provider = providerRegistry.get(pid)
          _ui.value = CollectUiState(
              loading = true,
              songTitle = st.title ?: "未知曲目",
              platformName = provider?.descriptor?.displayName ?: pid,
              platformId = pid,
          )
        viewModelScope.launch {
            if (provider == null || !provider.capabilities.userPlaylists || !provider.capabilities.playlistWrite) {
                _ui.update { it.copy(loading = false, error = "当前音源不支持收藏夹；登录支持收藏夹的音源（B 站 / 网易云 / QQ / 酷狗 / 波点）后再试") }
                return@launch
            }
              try {
                  val page = provider.userPlaylists()
                  val folders = page.items.filter { it.ref.kind == EntityKind.PLAYLIST }
                  var notice: String? = if (folders.isEmpty() && !page.notice.isNullOrBlank()) page.notice else null
                  if (folders.isEmpty() && notice == null) {
                      // 部分音源（波点 / QQ 等）未登录时返回空列表而不是抛错，这里补一次登录态判断，
                      // 避免把「未登录」误显示成「还没有收藏夹」。
                      val loggedIn = runCatching { provider.isLoggedIn() }.getOrDefault(true)
                      if (!loggedIn) notice = "请先登录「${provider.descriptor.displayName}」后再收藏"
                  }
                  _ui.update {
                      it.copy(
                          loading = false,
                          playlists = folders,
                          error = notice,
                      )
                  }
              } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _ui.update { it.copy(loading = false, error = describe(e)) }
            }
        }
    }

    /** 收藏当前歌曲到指定收藏夹 */
    fun collectTo(playlist: Playlist) {
        val song = target ?: return
        val provider = providerId?.let { providerRegistry.get(it) } ?: return
        val s = _ui.value
        if (s.busy || s.creating) return
        viewModelScope.launch {
            _ui.update { it.copy(busy = true, error = null, createError = null, message = null) }
            try {
                provider.addToPlaylist(playlist.ref, listOf(song.ref))
                _ui.update { it.copy(busy = false, done = true, message = "已收藏到「${playlist.title}」") }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _ui.update { it.copy(busy = false, error = describe(e)) }
            }
        }
    }

    /** 新建收藏夹并把当前歌曲收藏进去 */
    fun createFolderAndCollect(name: String) {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) {
            _ui.update { it.copy(createError = "收藏夹名称不能为空") }
            return
        }
        val song = target ?: return
        val provider = providerId?.let { providerRegistry.get(it) } ?: return
        val s = _ui.value
        if (s.busy || s.creating) return
        viewModelScope.launch {
            _ui.update { it.copy(creating = true, error = null, createError = null, message = null) }
            try {
                val created = provider.createPlaylist(trimmed)
                provider.addToPlaylist(created.ref, listOf(song.ref))
                _ui.update {
                    it.copy(
                        creating = false,
                        playlists = listOf(created) + it.playlists,
                        done = true,
                        message = "已新建收藏夹「${created.title.ifBlank { trimmed }}」并收藏",
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _ui.update { it.copy(creating = false, createError = describe(e)) }
            }
        }
    }

    fun clearCreateError() {
        if (_ui.value.createError != null) _ui.update { it.copy(createError = null) }
    }

    private fun describe(e: Exception): String {
        val msg = e.message?.takeIf { it.isNotBlank() }
        return when (e) {
            is ProviderError.AuthExpired -> "请先登录「${_ui.value.platformName ?: "音源账号"}」后再收藏"
            is ProviderError.RateLimited -> "音源限流，请稍后再试"
            is ProviderError.Network, is ProviderError.Timeout -> "网络不稳定，请稍后重试"
            is ProviderError.InvalidArgument -> msg ?: "参数无效"
            else -> msg ?: "操作失败，请重试"
        }
    }
}
