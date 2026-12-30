package com.muse.android.update

import android.content.Intent
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import java.io.File
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** 「应用更新」卡片状态 */
data class UpdateUiState(
    val checking: Boolean = false,
    val checked: Boolean = false,
    /** 有新版本时的版本信息；null = 没有可用更新 */
    val info: UpdateInfo? = null,
    val upToDate: Boolean = false,
    val downloading: Boolean = false,
    val downloaded: Long = 0L,
    val total: Long = 0L,
    /** 下载并校验完成的 APK 路径；非 null 时可安装 */
    val apkPath: String? = null,
    val error: String? = null,
    val message: String? = null,
)

/**
 * App 内更新（设置 → 应用更新）：检查 GitHub 最新 Release、下载 APK、拉起系统安装。
 * 下载完成后自动触发安装；缺「安装未知应用」权限时先跳系统授权页，返回后自动继续。
 */
@HiltViewModel
class UpdateViewModel @Inject constructor(
    private val updater: AppUpdater,
) : ViewModel() {

    private val _state = MutableStateFlow(UpdateUiState())
    val state: StateFlow<UpdateUiState> = _state.asStateFlow()

    val currentVersion: String get() = updater.currentVersion()

    fun check() {
        val s = _state.value
        if (s.checking || s.downloading) return
        viewModelScope.launch {
            _state.update {
                it.copy(checking = true, checked = true, error = null, message = null, upToDate = false, info = null, apkPath = null, downloaded = 0L, total = 0L)
            }
            try {
                when (val r = updater.check()) {
                    is UpdateCheckResult.Available -> _state.update { it.copy(checking = false, info = r.info, upToDate = false) }
                    UpdateCheckResult.UpToDate -> _state.update { it.copy(checking = false, info = null, upToDate = true) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update {
                    it.copy(checking = false, error = e.message ?: "检查更新失败，请检查网络后重试")
                }
            }
        }
    }

    fun download() {
        val info = _state.value.info ?: return
        if (_state.value.downloading) return
        viewModelScope.launch {
            _state.update {
                it.copy(
                    downloading = true,
                    downloaded = 0L,
                    total = info.size,
                    apkPath = null,
                    error = null,
                    message = null,
                )
            }
            try {
                val file = updater.download(
                    info,
                    onProgress = { done, total ->
                        _state.update { s -> s.copy(downloaded = done, total = if (total > 0) total else s.total) }
                    },
                    onSourceChanged = { attempt, total ->
                        // 第 1 个源太慢 / 失败：告诉用户在自动换源，而不是让进度条莫名归零
                        _state.update { it.copy(message = "下载源较慢，正在切换第 $attempt / $total 个下载源…") }
                    },
                )
                _state.update {
                    it.copy(downloading = false, downloaded = file.length(), apkPath = file.absolutePath, message = "下载完成，校验通过（SHA-256 一致）")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update {
                    it.copy(downloading = false, error = e.message ?: "下载失败，请重试")
                }
            }
        }
    }

    fun canInstallPackages(): Boolean = updater.canInstallPackages()

    fun installPermissionIntent(): Intent = updater.installPermissionIntent()

    fun installIntent(apkPath: String): Intent = updater.installIntent(File(apkPath))

    fun notePermissionNeeded() {
        _state.update { it.copy(message = "请在系统设置里允许「PRISM」安装未知应用，返回后会自动继续安装") }
    }

    fun noteInstallError(reason: String) {
        _state.update { it.copy(error = "无法拉起安装界面：$reason") }
    }
}
