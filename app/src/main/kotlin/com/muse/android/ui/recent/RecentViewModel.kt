package com.muse.android.ui.recent

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.muse.android.platform.Platform
import com.muse.android.platform.PlatformEntry
import com.muse.android.platform.PlatformSession
import com.muse.android.playback.OnlinePlaybackController
import com.muse.core.database.dao.SongDao
import com.muse.core.database.dao.UserDataDao
import com.muse.core.database.entity.SongEntity
import com.muse.core.model.EntityKind
import com.muse.core.model.EntityRef
import com.muse.core.model.Song
import com.muse.core.player.PlayerController
import com.muse.core.player.PlayerUiState
import com.muse.core.player.local.LocalLibraryScanner
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** 最近播放页状态 */
data class RecentUiState(
    val recent: List<SongEntity> = emptyList(),
    /** 正在解析 / 准备播放的曲目 key（SongEntity.key） */
    val busyKey: String? = null,
    val error: String? = null,
    val notice: String? = null,
)

/**
 * 最近播放（ADR-031：从原首页区块移到菜单 → 二级页面）。
 * 数据来自 play_history → songs 表（按播放时间倒序）；点本地歌曲直接播，点在线歌曲先切到其平台再走
 * 共享的 [OnlinePlaybackController] 解析播放。
 */
@HiltViewModel
class RecentViewModel @Inject constructor(
    private val userDataDao: UserDataDao,
    private val songDao: SongDao,
    private val scanner: LocalLibraryScanner,
    private val playerController: PlayerController,
    private val platformSession: PlatformSession,
    private val onlinePlayback: OnlinePlaybackController,
) : ViewModel() {

    val playerState: StateFlow<PlayerUiState> = playerController.state
    val currentPlatform: StateFlow<Platform?> = platformSession.current
    val platforms: StateFlow<List<PlatformEntry>> = platformSession.platforms

    private val _ui = MutableStateFlow(RecentUiState())
    val ui: StateFlow<RecentUiState> = _ui.asStateFlow()

    init {
        // 最近播放：只显示「当前平台」的播放记录。key 形如 `provider:kind:id`（本地导入曲是 `local:imported:…`），
        // 取全平台最近若干条后按 provider 前缀过滤，切换平台时列表立刻跟着换
        viewModelScope.launch {
            combine(
                userDataDao.observeRecentSongKeys(RECENT_FETCH_LIMIT),
                platformSession.current,
            ) { keys, platform -> keys to platform }
                .collectLatest { (keys, platform) ->
                    val pid = platform?.id
                    val filtered = if (pid == null) {
                        emptyList()
                    } else {
                        // play_history 每次暂停 / 播完 / 切歌都会写一条，同一首歌可能重复出现；
                        // 最近播放按歌去重（保留最近一次），否则 LazyColumn 的 key 冲突会直接闪退
                        keys.filter { it.substringBefore(':') == pid }.distinct().take(RECENT_LIMIT)
                    }
                    val items = if (filtered.isEmpty()) {
                        emptyList()
                    } else {
                        val byKey = songDao.getByKeys(filtered).associateBy { it.key }
                        filtered.mapNotNull { byKey[it] }.distinctBy { it.key }
                    }
                    _ui.update { it.copy(recent = items) }
                }
        }
        // 在线解析状态（resolving / error / notice）映射到首页
        viewModelScope.launch {
            onlinePlayback.state.collect { s ->
                _ui.update { it.copy(busyKey = s.resolving, error = s.error, notice = s.notice) }
            }
        }
    }

    /** 播放最近播放里的一首：本地直接入队；在线先切平台再解析 */
    fun playRecent(song: SongEntity) {
        if (song.isLocal) {
            viewModelScope.launch {
                _ui.update { it.copy(busyKey = song.key, error = null) }
                try {
                    val item = scanner.toMediaItem(song)
                    playerController.playQueue(listOf(item), startIndex = 0)
                } catch (e: Exception) {
                    _ui.update { it.copy(error = e.message ?: "播放失败") }
                } finally {
                    _ui.update { if (it.busyKey == song.key) it.copy(busyKey = null) else it }
                }
            }
            return
        }
        viewModelScope.launch {
            _ui.update { it.copy(busyKey = song.key, error = null, notice = null) }
            try {
                onlinePlayback.clearError()
                onlinePlayback.clearNotice()
                val switched = platformSession.switchTo(song.providerId)
                if (!switched) {
                    _ui.update { it.copy(busyKey = null, error = "无法切换到 ${platformName(song.providerId)}，请检查该平台插件是否已启用") }
                    return@launch
                }
                onlinePlayback.play(song.toSong())
            } catch (e: Exception) {
                _ui.update { it.copy(busyKey = null, error = e.message ?: "播放失败") }
            }
        }
    }

    fun togglePlayPause() = playerController.togglePlayPause()
    fun next() = playerController.next()

    fun clearMessages() {
        onlinePlayback.clearError()
        onlinePlayback.clearNotice()
        _ui.update { it.copy(error = null, notice = null) }
    }

    fun platformName(id: String): String =
        platforms.value.firstOrNull { it.id == id }?.name ?: id

    private fun SongEntity.toSong(): Song = Song(
        ref = EntityRef(providerId, EntityKind.SONG, remoteId),
        title = title,
        translatedTitle = translatedTitle,
        artist = artist,
        album = album,
        coverUrl = coverUrl,
        durationMs = durationMs,
        releaseDate = releaseDate,
        wiki = wiki,
        isPreview = isPreview,
    )

    private companion object {
        const val RECENT_LIMIT = 200
        /** 一次取全平台最近 500 条再过滤，避免当前平台播放少时被其他平台挤出前 200 */
        const val RECENT_FETCH_LIMIT = 500
    }
}
