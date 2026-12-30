package com.muse.android.ui.lyrics

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.muse.core.lyrics.LyricsRepository
import com.muse.core.lyrics.LyricsUiState
import com.muse.core.player.PlayerController
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** 歌词页 ViewModel：跟随当前播放曲目切换歌词 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class LyricsViewModel @Inject constructor(
    private val repository: LyricsRepository,
    playerController: PlayerController,
) : ViewModel() {

    private val currentSongKey: StateFlow<String?> = playerController.state
        .map { it.currentKey }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val state: StateFlow<LyricsUiState> = currentSongKey
        .flatMapLatest { key ->
            if (key == null) {
                flowOf(LyricsUiState())
            } else {
                // 切歌时先触发一次 load（缓存命中或查 Provider），之后由 Room Flow 驱动
                repository.observe(key).onStart { repository.load(key) }
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), LyricsUiState(loading = true))

    fun adjustOffset(deltaMs: Long) {
        currentSongKey.value?.let { key -> viewModelScope.launch { repository.adjustOffset(key, deltaMs) } }
    }

    fun resetOffset() {
        currentSongKey.value?.let { key -> viewModelScope.launch { repository.resetOffset(key) } }
    }

    fun importFromFile(uri: android.net.Uri, onResult: (LyricsUiState) -> Unit) {
        currentSongKey.value?.let { key ->
            viewModelScope.launch { onResult(repository.importFromFile(key, uri)) }
        }
    }
}
