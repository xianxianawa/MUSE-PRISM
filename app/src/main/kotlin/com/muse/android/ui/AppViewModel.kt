package com.muse.android.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.MediaItem
import com.muse.android.playback.OnlinePlaybackController
import com.muse.android.platform.Platform
import com.muse.android.platform.PlatformEntry
import com.muse.android.platform.PlatformSession
import com.muse.android.prefs.FavoriteSong
import com.muse.android.prefs.FavoritesRepository
import com.muse.android.prefs.SettingsRepository
import com.muse.core.database.dao.SongDao
import com.muse.core.design.ThemeMode
import com.muse.core.model.EntityKind
import com.muse.core.model.EntityRef
import com.muse.core.model.QualityOption
import com.muse.core.model.Song
import com.muse.core.player.PlayerController
import com.muse.core.player.local.LocalLibraryScanner
import com.muse.core.provider.ProviderRegistry
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

@HiltViewModel
@OptIn(ExperimentalCoroutinesApi::class)
class AppViewModel @Inject constructor(
    private val settings: SettingsRepository,
    private val platformSession: PlatformSession,
    private val providerRegistry: ProviderRegistry,
    private val playerController: PlayerController,
    private val favoritesRepository: FavoritesRepository,
    private val songDao: SongDao,
    private val localScanner: LocalLibraryScanner,
    private val onlinePlayback: OnlinePlaybackController,
) : ViewModel() {

    val themeMode: StateFlow<ThemeMode> = settings.themeMode
        .stateIn(viewModelScope, SharingStarted.Eagerly, ThemeMode.FOLLOW_SYSTEM)

    val reduceMotion: StateFlow<Boolean> = settings.reduceMotion
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    fun setThemeMode(mode: ThemeMode) = viewModelScope.launch { settings.setThemeMode(mode) }
    fun setReduceMotion(enabled: Boolean) = viewModelScope.launch { settings.setReduceMotion(enabled) }

    // ---- 平台切换（ADR-019）----

    val currentPlatform: StateFlow<Platform?> = platformSession.current
    val platforms: StateFlow<List<PlatformEntry>> = platformSession.platforms

    /** 切换平台。「我的」→「音乐来源」页是唯一入口，其他页面不再提供切换 */
    fun switchPlatform(id: String) = viewModelScope.launch { platformSession.switchTo(id) }

    // ---- 播放音质（ADR-026）----

    /** 正在播放（或最近一次播放）的平台所声明的音质档位；本地音乐 / 平台未声明时为空 */
    val qualityOptions: StateFlow<List<QualityOption>> = playerController.state
        .map { it.providerId }
        .distinctUntilChanged()
        .map { pid -> pid?.let { providerRegistry.get(it)?.descriptor?.qualityOptions } ?: emptyList() }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /** 该平台当前选中的档位；null = 默认。切换平台时自动切到对应平台的偏好 */
    val selectedQuality: StateFlow<String?> = playerController.state
        .map { it.providerId }
        .distinctUntilChanged()
        .flatMapLatest { pid ->
            if (pid == null) kotlinx.coroutines.flow.flowOf(null) else settings.playbackQuality(pid)
        }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    fun selectQuality(qualityId: String?) = viewModelScope.launch {
        val pid = playerController.state.value.providerId ?: return@launch
        settings.setPlaybackQuality(pid, qualityId)
    }

    // ---- 红心收藏（本机通用 + 平台同步）----

    val favorites: StateFlow<List<FavoriteSong>> = favoritesRepository.favorites
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private val _favoriteMessage = MutableStateFlow<String?>(null)
    val favoriteMessage: StateFlow<String?> = _favoriteMessage.asStateFlow()

    fun clearFavoriteMessage() {
        _favoriteMessage.value = null
    }

    /** 该平台是否有平台级「我的歌单 / 我喜欢的音乐」（塞壬唱片、本地音乐为 false） */
    fun supportsPersonalPlaylists(platformId: String?): Boolean {
        val caps = platformId?.let { providerRegistry.get(it)?.capabilities } ?: return false
        return caps.userPlaylists || caps.likedSongs
    }

    /**
     * 播放页红心：
     * - 永远写入本机收藏（塞壬唱片 / 本地音乐也能收藏，并在「我的歌单」的「我的收藏」里显示）
     * - 平台声明 favoriteWrite（网易云 / QQ / 酷狗 / 波点 / 哔哩哔哩）时尽力同步平台「我喜欢的音乐」；
     *   未登录或同步失败不影响本机收藏
     */
    fun toggleFavorite() {
        val st = playerController.state.value
        val key = st.currentKey
        if (key == null) {
            _favoriteMessage.value = "还没有播放歌曲"
            return
        }
        val wasFavorite = favorites.value.any { it.key == key }
        val target = !wasFavorite
        val pid = st.providerId ?: key.substringBefore(':')
        val remoteId = key.substringAfterLast(':')
        val favorite = FavoriteSong(
            key = key,
            providerId = pid,
            title = st.title ?: "未知曲目",
            artist = st.artist ?: "未知歌手",
            album = st.album,
            coverUrl = st.coverUrl,
            durationMs = st.durationMs.takeIf { it > 0 },
            addedAt = System.currentTimeMillis(),
        )
        viewModelScope.launch {
            favoritesRepository.setFavorite(favorite, target)
            _favoriteMessage.value = if (target) "已收藏（红心）" else "已取消收藏"
            val provider = providerRegistry.get(pid)
            if (provider != null && provider.capabilities.favoriteWrite) {
                runCatching { provider.likeSong(EntityRef(pid, EntityKind.SONG, remoteId), target) }
            }
        }
    }

    /** 播放「我的收藏」：本地歌走本地文件队列，在线歌逐首解析；抓不到的跳过 */
    fun playFavorites(list: List<FavoriteSong>, index: Int) {
        if (list.isEmpty()) return
        viewModelScope.launch {
            val items = mutableListOf<Pair<Int, MediaItem>>()
            list.forEachIndexed { i, fav ->
                val item = runCatching {
                    if (fav.providerId == LocalLibraryScanner.PROVIDER_ID) {
                        val entity = songDao.getByKey(fav.key)
                        if (entity != null) localScanner.toMediaItem(entity) else null
                    } else {
                        val song = Song(
                            ref = EntityRef(fav.providerId, EntityKind.SONG, fav.key.substringAfterLast(':')),
                            title = fav.title,
                            artist = fav.artist,
                            album = fav.album,
                            coverUrl = fav.coverUrl,
                            durationMs = fav.durationMs,
                        )
                        onlinePlayback.buildMediaItem(song)
                    }
                }.getOrNull()
                if (item != null) items += i to item
            }
            if (items.isEmpty()) {
                _favoriteMessage.value = "收藏里没有可播放的歌曲"
                return@launch
            }
            val start = items.indexOfFirst { it.first == index.coerceIn(0, list.lastIndex) }.coerceAtLeast(0)
            playerController.playQueue(items.map { it.second }, startIndex = start)
        }
    }
}
