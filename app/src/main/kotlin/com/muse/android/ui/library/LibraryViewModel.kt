package com.muse.android.ui.library

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.muse.core.database.dao.SongDao
import com.muse.core.database.entity.SongEntity
import com.muse.core.player.PlayerController
import com.muse.core.player.local.LocalLibraryScanner
import com.muse.core.player.local.LocalMusicImporter
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class LibraryUiState(
    val scanning: Boolean = false,
    val scanResult: LocalLibraryScanner.ScanResult? = null,
    val error: String? = null,
    /** SAF 导入进行中（按钮转圈） */
    val importing: Boolean = false,
    /** 导入结果提示，几秒后由界面清掉 */
    val importNotice: String? = null,
)

@HiltViewModel
class LibraryViewModel @Inject constructor(
    private val songDao: SongDao,
    private val scanner: LocalLibraryScanner,
    private val importer: LocalMusicImporter,
    private val playerController: PlayerController,
) : ViewModel() {

    val songs: StateFlow<List<SongEntity>> = songDao.observeLocal()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _ui = MutableStateFlow(LibraryUiState())
    val ui: StateFlow<LibraryUiState> = _ui.asStateFlow()

    init {
        scan()
    }

    fun scan() {
        _ui.update { it.copy(scanning = true, error = null) }
        viewModelScope.launch {
            try {
                val result = scanner.scan()
                _ui.update { it.copy(scanning = false, scanResult = result, error = null) }
            } catch (e: SecurityException) {
                _ui.update { it.copy(scanning = false, error = "缺少音频读取权限") }
            } catch (e: Exception) {
                _ui.update { it.copy(scanning = false, error = e.message ?: "扫描失败") }
            }
        }
    }

    /** 导入系统文件选择器选中的音频：复制进 app 自有目录后重扫，曲库立刻出现 */
    fun importSongs(uris: List<Uri>) {
        if (uris.isEmpty() || _ui.value.importing) return
        _ui.update { it.copy(importing = true, error = null, importNotice = null) }
        viewModelScope.launch {
            try {
                val result = importer.import(uris)
                _ui.update { it.copy(importing = false, importNotice = result.summary) }
                if (result.imported > 0) scan()
            } catch (e: Exception) {
                _ui.update { it.copy(importing = false, error = e.message ?: "导入失败") }
            }
        }
    }

    fun clearImportNotice() {
        _ui.update { it.copy(importNotice = null) }
    }

    /** 播放整个本地曲库，从指定位置开始 */
    fun play(songs: List<SongEntity>, index: Int) {
        val items = songs.map { scanner.toMediaItem(it) }
        playerController.playQueue(items, startIndex = index)
    }
}
